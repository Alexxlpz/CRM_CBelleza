package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.dto.AgendaBlockDTO;
import com.alexxlpz.crm_cbelleza.dto.AppointmentCalendarDTO;
import com.alexxlpz.crm_cbelleza.exceptions.ApiEndpoint;
import com.alexxlpz.crm_cbelleza.forms.WorkerAppointmentForm;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AgendaBlockService;
import com.alexxlpz.crm_cbelleza.services.AppointmentService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.ClientCardService;
import com.alexxlpz.crm_cbelleza.services.TreatmentSummaryService;
import com.alexxlpz.crm_cbelleza.services.AppointmentService.CalendarRange;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Acciones de la agenda (llamadas fetch): responder solicitudes, crear, mover y anular citas, proponer
 * otras horas y bloquear la agenda. Todo usa el centro de la sesión: un recurso de otro centro responde 404.
 * Si el hueco no está libre responde 409 con el motivo (y {@code code: OUTSIDE_HOURS} si solo falla el horario).
 */
@RestController
@ApiEndpoint
public class WorkerAppointmentApiController {

    private final BookingService bookingService;
    private final AppointmentService appointmentService;
    private final AgendaBlockService blockService;
    private final ClientCardService clientCardService;
    private final TreatmentSummaryService summaryService;
    private final ObjectMapper json;

    public WorkerAppointmentApiController(BookingService bookingService,
                                          AppointmentService appointmentService,
                                          AgendaBlockService blockService,
                                          ClientCardService clientCardService,
                                          TreatmentSummaryService summaryService,
                                          ObjectMapper json) {
        this.json = json;
        this.bookingService = bookingService;
        this.appointmentService = appointmentService;
        this.blockService = blockService;
        this.clientCardService = clientCardService;
        this.summaryService = summaryService;
    }

    /**
     * Citas de los días que enseña la agenda ({@code desde} y {@code hasta}, incluidos; sin ellos, el mes actual con
     * una semana de margen) y los bloqueos por venir. La agenda se recarga con esto tras cada cambio y, en pantalla
     * completa, cada minuto. Lleva una huella (ETag): si la agenda la manda en {@code If-None-Match} y nada ha
     * cambiado, la respuesta es un 304 vacío y no hay que repintar.
     */
    @GetMapping("/worker/calendar/data")
    public ResponseEntity<byte[]> data(@AuthenticationPrincipal AppUserDetails worker,
                                       @RequestParam(name = "desde", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(name = "hasta", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        Long centerId = worker.getCenterId();
        CalendarRange range = from != null && to != null ? new CalendarRange(from, to)
                : appointmentService.calendarRangeAround(centerId, null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("range", Map.of("from", range.from().toString(), "to", range.to().toString()));
        data.put("appointments", appointmentService.getCalendarAppointments(centerId, range));
        data.put("blocks", blockService.upcoming(centerId).stream().map(AgendaBlockDTO::of).toList());
        byte[] body = toJson(data);
        String etag = "\"" + fingerprint(body) + "\"";
        if (ifNoneMatch != null && ifNoneMatch.contains(etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        return ResponseEntity.ok().eTag(etag).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private byte[] toJson(Object data) {
        try {
            return json.writeValueAsBytes(data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se han podido preparar los datos de la agenda.", e);
        }
    }

    /** Huella corta del contenido: cambia con cualquier cambio de citas o bloqueos. */
    private static String fingerprint(byte[] body) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Buscador de clientes de la cartera del centro (modal «Nueva cita»). */
    @GetMapping("/worker/clients/search")
    public List<Map<String, Object>> searchClients(@AuthenticationPrincipal AppUserDetails worker,
                                                   @RequestParam(defaultValue = "") String q) {
        return clientCardService.getClientsForCenter(worker.getCenterId(), q).stream()
                .limit(12)
                .map(c -> Map.<String, Object>of("id", c.getId(), "name", c.getName(), "phone", c.getPhone()))
                .toList();
    }

    @PostMapping("/worker/appointments")
    public AppointmentCalendarDTO create(@AuthenticationPrincipal AppUserDetails worker,
                                         @ModelAttribute WorkerAppointmentForm form) {
        Long id = bookingService.createByWorker(worker.getCenterId(), worker.getId(), form).getId();
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/approve")
    public AppointmentCalendarDTO approve(@AuthenticationPrincipal AppUserDetails worker,
                                          @PathVariable Long id,
                                          @RequestParam(required = false) Long workerId,
                                          @RequestParam(required = false) String message) {
        bookingService.approve(worker.getCenterId(), id, worker.getId(), workerId, message);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/reject")
    public AppointmentCalendarDTO reject(@AuthenticationPrincipal AppUserDetails worker,
                                         @PathVariable Long id,
                                         @RequestParam(required = false) String message) {
        bookingService.reject(worker.getCenterId(), id, message);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/propose")
    public AppointmentCalendarDTO propose(@AuthenticationPrincipal AppUserDetails worker,
                                          @PathVariable Long id,
                                          @RequestParam(name = "dateTime", required = false) List<String> dateTimes,
                                          @RequestParam(required = false) String message) {
        bookingService.propose(worker.getCenterId(), id, worker.getId(), dateTimes, message);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/withdraw-proposal")
    public AppointmentCalendarDTO withdrawProposal(@AuthenticationPrincipal AppUserDetails worker, @PathVariable Long id) {
        bookingService.withdrawProposal(worker.getCenterId(), id);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/reschedule")
    public AppointmentCalendarDTO reschedule(@AuthenticationPrincipal AppUserDetails worker,
                                             @PathVariable Long id,
                                             @RequestParam String dateTime,
                                             @RequestParam(required = false) Long workerId,
                                             @RequestParam(defaultValue = "false") boolean allowOutsideHours) {
        bookingService.reschedule(worker.getCenterId(), id, dateTime, workerId, allowOutsideHours);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/cancel")
    public AppointmentCalendarDTO cancel(@AuthenticationPrincipal AppUserDetails worker,
                                         @PathVariable Long id,
                                         @RequestParam(required = false) String message) {
        bookingService.cancelByCenter(worker.getCenterId(), id, message);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    /** El cliente no vino a una cita que ya ha empezado (o se deshace si se marcó por error). */
    @PostMapping("/worker/appointments/{id}/no-show")
    public AppointmentCalendarDTO noShow(@AuthenticationPrincipal AppUserDetails worker,
                                         @PathVariable Long id,
                                         @RequestParam(defaultValue = "false") boolean undo) {
        if (undo) {
            bookingService.undoNoShow(worker.getCenterId(), id);
        } else {
            bookingService.markNoShow(worker.getCenterId(), id);
        }
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    /**
     * Resumen del tratamiento realizado y precio cobrado (agenda y ficha del cliente). Texto vacío = se borra.
     * {@code healthConsent}: la casilla «La clienta ha dado su consentimiento» del modal.
     */
    @PostMapping("/worker/appointments/{id}/summary")
    public AppointmentCalendarDTO saveSummary(@AuthenticationPrincipal AppUserDetails worker,
                                              @PathVariable Long id,
                                              @RequestParam(required = false) String summary,
                                              @RequestParam(defaultValue = "false") boolean alert,
                                              @RequestParam(required = false) Double price,
                                              @RequestParam(defaultValue = "false") boolean healthConsent) {
        summaryService.save(worker.getCenterId(), id, worker.getId(), summary, alert, price, healthConsent);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/agenda-blocks")
    public AgendaBlockDTO createBlock(@AuthenticationPrincipal AppUserDetails worker,
                                      @RequestParam(required = false) Long workerId,
                                      @RequestParam(defaultValue = "false") boolean wholeCenter,
                                      @RequestParam String startsAt,
                                      @RequestParam String endsAt,
                                      @RequestParam(required = false) String reason,
                                      @RequestParam(defaultValue = "false") boolean releaseRequests) {
        return AgendaBlockDTO.of(blockService.create(worker.getCenterId(), worker.getId(), workerId, wholeCenter, startsAt, endsAt, reason, releaseRequests));
    }

    @PostMapping("/worker/agenda-blocks/{id}/delete")
    public Map<String, String> deleteBlock(@AuthenticationPrincipal AppUserDetails worker, @PathVariable Long id) {
        blockService.delete(worker.getCenterId(), worker.getId(), id);
        return Map.of("status", "DELETED");
    }
}
