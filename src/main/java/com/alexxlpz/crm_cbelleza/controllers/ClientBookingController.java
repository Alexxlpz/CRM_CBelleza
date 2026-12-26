package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.booking.BookingSourceTracker;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AppointmentService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.CalendarInvites;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.ClientCardService;
import com.alexxlpz.crm_cbelleza.services.FriendlyDates;
import com.alexxlpz.crm_cbelleza.services.LoyaltyService;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import com.alexxlpz.crm_cbelleza.services.ReviewService;
import com.alexxlpz.crm_cbelleza.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Zona del cliente: ficha del centro, solicitud de cita e historial de citas. Solo rol CLIENT. */
@Controller
public class ClientBookingController {

    private static final DateTimeFormatter CHANGED_AT =
            DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'a las' HH:mm", Locale.forLanguageTag("es"));

    private final CenterService centerService;
    private final UserService userService;
    private final AppointmentService appointmentService;
    private final BookingService bookingService;
    private final OpeningHoursService openingHours;
    private final LoyaltyService loyaltyService;
    private final ReviewService reviewService;
    private final CenterPageModel centerPage;
    private final ClientCardService clientCards;
    private final GoogleCalendarService googleCalendar;
    private final BookingSourceTracker bookingSources;

    public ClientBookingController(CenterService centerService,
                                   UserService userService,
                                   AppointmentService appointmentService,
                                   BookingService bookingService,
                                   OpeningHoursService openingHours,
                                   LoyaltyService loyaltyService,
                                   ReviewService reviewService,
                                   CenterPageModel centerPage,
                                   ClientCardService clientCards,
                                   GoogleCalendarService googleCalendar,
                                   BookingSourceTracker bookingSources) {
        this.googleCalendar = googleCalendar;
        this.bookingSources = bookingSources;
        this.centerPage = centerPage;
        this.clientCards = clientCards;
        this.reviewService = reviewService;
        this.loyaltyService = loyaltyService;
        this.centerService = centerService;
        this.userService = userService;
        this.appointmentService = appointmentService;
        this.bookingService = bookingService;
        this.openingHours = openingHours;
    }

    /** Ruta antigua: el listado de centros es ahora público en /centers. */
    @GetMapping("/client/centers")
    public String listCenters() {
        return "redirect:/centers";
    }

    /**
     * Ficha del centro con la reserva, por su nombre en la dirección ({@code /client/centers/centro-historico}: nunca
     * el id). {@code tratamiento}: «Volver a reservar» lo deja ya elegido (si sigue en la carta). {@code desde}: por
     * dónde llegó la clienta (Instagram, el cartel QR…), que se apunta en la cita que pida (BookingSourceTracker).
     */
    @GetMapping("/client/centers/{slug}")
    public String centerDetails(@AuthenticationPrincipal AppUserDetails user,
                                @PathVariable String slug,
                                @RequestParam(name = "tratamiento", required = false) Long treatmentId,
                                @RequestParam(name = "desde", required = false) String source,
                                HttpServletRequest request,
                                Model model) {
        Center center = centerService.getPublishedBySlug(slug);
        bookingSources.remember(request, center.getId(), source);
        List<Treatment> treatments = centerPage.addCenter(model, center, false);
        model.addAttribute("selectedTreatmentId", treatments.stream()
                .map(Treatment::getId)
                .filter(candidate -> candidate.equals(treatmentId))
                .findFirst()
                .orElse(null));
        model.addAttribute("workers", userService.getWorkersByCenter(center.getId()));
        model.addAttribute("selectedWorkerId", null);
        // Casilla del consentimiento para la ficha técnica: solo la primera vez en cada centro
        model.addAttribute("askHealthConsent", user != null && !clientCards.hasHealthConsent(center.getId(), user.getId()));
        // Sin confirmar el correo no se pide cita: el aviso con «Reenviar el correo», que vuelve a esta reserva
        addEmailToConfirm(model, user);
        model.addAttribute("bookingPath", "/client/centers/" + centerService.shortSlug(center));
        addBookingClock(model, center);
        return "client/center_details";
    }

    /** «Ver las N opiniones»: todas las reseñas del centro, con orden y filtros por estrellas, comentario y tratamiento. */
    @GetMapping("/client/centers/{slug}/opiniones")
    public String centerReviews(@PathVariable String slug,
                                @RequestParam(name = "orden", required = false) String order,
                                @RequestParam(name = "estrellas", required = false) Integer stars,
                                @RequestParam(name = "comentario", defaultValue = "false") boolean withComment,
                                @RequestParam(name = "tratamiento", required = false) Long treatmentId,
                                Model model) {
        centerPage.addReviews(model, centerService.getPublishedBySlug(slug), false, order, stars, withComment, treatmentId);
        return "client/center_reviews";
    }

    @PostMapping("/client/booking")
    public String book(@AuthenticationPrincipal AppUserDetails client,
                       @RequestParam Long centerId,
                       @RequestParam Long treatmentId,
                       @RequestParam(required = false) Long workerId,
                       @RequestParam("dateTime") String dateTime,
                       @RequestParam(defaultValue = "false") boolean healthConsent,
                       HttpServletRequest request,
                       RedirectAttributes redirect) {
        try {
            Appointment appointment = bookingService.requestBooking(client.getId(), centerId, treatmentId, workerId,
                    parse(dateTime), bookingSources.sourceFor(request, centerId));
            if (healthConsent) {
                clientCards.recordConsentFromClient(centerId, client.getId());
            }
            boolean confirmed = appointment.getStatus() == AppointmentStatus.CONFIRMED;
            String center = appointment.getCenter().getName();
            // «Mis citas» la enseña la primera y resaltada (solo en esta visita: es un atributo flash)
            redirect.addFlashAttribute("justBookedId", appointment.getId());
            redirect.addFlashAttribute("successTitle", confirmed ? "Cita confirmada" : "Solicitud enviada");
            redirect.addFlashAttribute("successMessage", confirmed
                    ? center + " te espera. La tienes aquí abajo, con «Cómo llegar»."
                    : center + " la revisará y te contestará"
                            + (appointment.getResponseDueAt() != null
                            ? " antes del " + FriendlyDates.longDateTime(appointment.getResponseDueAt()) : " en cuanto pueda")
                            + ". Mientras, puedes cambiar la hora o retirarla.");
            return "redirect:/client/appointments";
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("bookingError", e.getMessage());
            return "redirect:/client/centers/" + centerService.shortSlug(centerService.getCenterById(centerId));
        }
    }

    @GetMapping("/client/appointments")
    public String appointments(@AuthenticationPrincipal AppUserDetails client, Model model) {
        // Recién reservada (atributo flash de book): va la primera y resaltada; «Tu próxima cita» pasa a la siguiente
        Long justBooked = model.getAttribute("justBookedId") instanceof Long id ? id : null;
        AppointmentService.ClientAppointments appointments = appointmentService.getClientAppointmentsSplit(client.getId())
                .withFirst(justBooked);
        model.addAttribute("appointments", appointments);
        model.addAttribute("nextAppointmentId", appointments.upcoming().stream()
                .map(Appointment::getId)
                .filter(id -> !id.equals(justBooked))
                .findFirst().orElse(null));
        model.addAttribute("dateLabels", appointmentService.friendlyDates(appointments.upcoming()));
        // Las que el cliente puede cambiar de hora él mismo (plazo de cada centro)
        Set<Long> changeable = appointments.upcoming().stream()
                .filter(app -> bookingService.clientRescheduleProblem(app).isEmpty())
                .map(Appointment::getId)
                .collect(Collectors.toSet());
        model.addAttribute("changeableIds", changeable);
        // Las que puede anular ella misma: una confirmada, solo dentro del plazo del centro
        Set<Long> cancellable = appointments.upcoming().stream()
                .filter(app -> bookingService.clientCancelProblem(app).isEmpty())
                .map(Appointment::getId)
                .collect(Collectors.toSet());
        model.addAttribute("cancellableIds", cancellable);
        // «Añadir al calendario»: solo las confirmadas, y no las que ya están en su Google Calendar conectado
        GoogleCalendarService.CalendarSyncStatus calendarSync = googleCalendar.status(client.getId());
        model.addAttribute("calendarSync", calendarSync);
        String siteUrl = (String) model.getAttribute("siteUrl"); // lo pone SiteModelAdvice antes de llegar aquí
        model.addAttribute("googleCalendarUrls",
                CalendarInvites.googleCalendarUrls(appointments.upcoming(), calendarSync.connected(), siteUrl));
        // Valoraciones: la nota de las que ya valoró y las completadas que aún puede valorar
        Map<Long, Integer> ratings = reviewService.ratingsOfClient(client.getId());
        model.addAttribute("reviewRatings", ratings);
        model.addAttribute("reviewableIds", reviewService.reviewableAmong(appointments.history(), ratings.keySet()));
        model.addAttribute("loyaltyCards", loyaltyService.cardsOfClient(client.getId()));
        model.addAttribute("centerSlugs", centerService.shortSlugs());
        model.addAttribute("activePage", "appointments");
        addEmailToConfirm(model, client);
        return "client/appointments";
    }

    /**
     * «Añadir al calendario» de una cita confirmada: el archivo .ics para Apple, Outlook y los demás calendarios
     * (Google Calendar se abre con su propio enlace). De otro cliente o sin confirmar: 404.
     */
    @GetMapping("/client/appointments/{id}/calendario.ics")
    public ResponseEntity<byte[]> calendarFile(@AuthenticationPrincipal AppUserDetails client, @PathVariable Long id, Model model) {
        CalendarInvites.CalendarFile file = appointmentService.clientCalendarFile(client.getId(), id,
                (String) model.getAttribute("siteUrl"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(CalendarInvites.CONTENT_TYPE))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(file.content().getBytes(StandardCharsets.UTF_8));
    }

    /** Cambiar la hora (y el profesional) de una solicitud o cita confirmada, con el mismo selector que al reservar. */
    @GetMapping("/client/appointments/{id}/cambiar")
    public String changeForm(@AuthenticationPrincipal AppUserDetails client,
                             @PathVariable Long id,
                             Model model,
                             RedirectAttributes redirect) {
        Appointment appointment = appointmentService.getClientAppointment(client.getId(), id);
        String problem = bookingService.clientRescheduleProblem(appointment).orElse(null);
        if (problem != null) {
            redirect.addFlashAttribute("errorMessage", problem);
            return "redirect:/client/appointments";
        }
        Long centerId = appointment.getCenter().getId();
        model.addAttribute("appointment", appointment);
        model.addAttribute("center", appointment.getCenter());
        model.addAttribute("treatment", appointment.getTreatment());
        model.addAttribute("workers", appointment.getTreatment().doneBy(userService.getWorkersByCenter(centerId)));
        model.addAttribute("selectedWorkerId", appointment.getWorker() != null ? appointment.getWorker().getId() : null);
        model.addAttribute("openingHoursLines", openingHours.forCenter(centerId).describe());
        model.addAttribute("activePage", "appointments");
        addBookingClock(model, appointment.getCenter());
        return "client/change_appointment";
    }

    @PostMapping("/client/appointments/{id}/cambiar")
    public String change(@AuthenticationPrincipal AppUserDetails client,
                         @PathVariable Long id,
                         @RequestParam(required = false) Long workerId,
                         @RequestParam("dateTime") String dateTime,
                         RedirectAttributes redirect) {
        try {
            Appointment appointment = bookingService.rescheduleByClient(client.getId(), id, workerId, parse(dateTime));
            // AppointmentMailService le manda la cita con la hora nueva (.ics) si sigue confirmada y no usa Google Calendar
            redirect.addFlashAttribute("successMessage", "Listo: tu cita es ahora el "
                    + appointment.getDateTime().format(CHANGED_AT) + ". Hemos avisado a " + appointment.getCenter().getName() + "."
                    + (keptInOwnCalendar(client, appointment) ? " Si la tenías en tu calendario, te hemos enviado la hora nueva por correo." : ""));
            return "redirect:/client/appointments";
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("bookingError", e.getMessage());
            return "redirect:/client/appointments/" + id + "/cambiar";
        }
    }

    /** Reseña verificada de una cita completada: de 1 a 5 estrellas y un comentario opcional. */
    @PostMapping("/client/appointments/{id}/review")
    public String review(@AuthenticationPrincipal AppUserDetails client,
                         @PathVariable Long id,
                         @RequestParam(required = false) Integer rating,
                         @RequestParam(required = false) String comment,
                         RedirectAttributes redirect) {
        return clientAction(redirect, "Gracias por tu valoración. Ya aparece en la ficha del centro.",
                () -> reviewService.create(client.getId(), id, rating, comment));
    }

    /** El cliente elige una de las horas que le propuso el centro. */
    @PostMapping("/client/appointments/{id}/accept-proposal")
    public String acceptProposal(@AuthenticationPrincipal AppUserDetails client,
                                 @PathVariable Long id,
                                 @RequestParam Long proposalId,
                                 RedirectAttributes redirect) {
        return clientAction(redirect, "Cita confirmada. Te esperamos a la hora que has elegido.",
                () -> bookingService.acceptProposal(client.getId(), id, proposalId));
    }

    @PostMapping("/client/appointments/{id}/decline-proposal")
    public String declineProposal(@AuthenticationPrincipal AppUserDetails client,
                                  @PathVariable Long id,
                                  RedirectAttributes redirect) {
        return clientAction(redirect, "Hemos avisado al centro de que ninguna hora te viene bien. Puedes pedir otra cita cuando quieras.",
                () -> bookingService.declineProposal(client.getId(), id));
    }

    @PostMapping("/client/appointments/{id}/cancel")
    public String cancel(@AuthenticationPrincipal AppUserDetails client,
                         @PathVariable Long id,
                         RedirectAttributes redirect) {
        // Una cita confirmada pudo guardarla en su calendario, y desde aquí no se puede borrar
        boolean inCalendar = keptInOwnCalendar(client, appointmentService.getClientAppointment(client.getId(), id));
        return clientAction(redirect, "Cita anulada. Hemos avisado al centro."
                        + (inCalendar ? " Si la guardaste en tu calendario, bórrala de allí." : ""),
                () -> bookingService.cancelByClient(client.getId(), id));
    }

    /** Cita confirmada que pudo guardar a mano en su calendario (con Google Calendar conectado se mueve y se borra sola). */
    private boolean keptInOwnCalendar(AppUserDetails client, Appointment appointment) {
        return appointment.getStatus() == AppointmentStatus.CONFIRMED && !googleCalendar.status(client.getId()).connected();
    }

    private static String clientAction(RedirectAttributes redirect, String success, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("successMessage", success);
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/client/appointments";
    }

    private static LocalDateTime parse(String value) {
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessRuleException("Selecciona un día y una hora válidos.");
        }
    }

    /**
     * {@code centerNow}: «ahora» en la hora del centro, para que el selector (booking-picker.js) no dependa de la hora del
     * navegador. {@code responseDeadline}: hasta cuándo tiene el centro para contestar una solicitud pedida ahora («jueves
     * 26 de diciembre a las 22:30»); al elegir hora, el selector lo acerca si la cita es antes (BookingService.responseDeadline).
     */
    private void addBookingClock(Model model, Center center) {
        LocalDateTime now = bookingService.centerNow(center);
        model.addAttribute("centerNow", now.toString());
        int responseHours = bookingService.responseHours(center);
        model.addAttribute("responseHours", responseHours);
        model.addAttribute("responseDeadline", FriendlyDates.longDateTime(now.plusHours(responseHours)));
    }

    /**
     * {@code emailToConfirm}: el correo de la clienta si aún no lo ha confirmado (client/fragments/confirm-email.html).
     * Se lee de la base de datos y no de la sesión: lo puede haber confirmado en otra pestaña o en el móvil.
     */
    private void addEmailToConfirm(Model model, AppUserDetails user) {
        User account = user == null ? null : userService.getUser(user.getId());
        model.addAttribute("emailToConfirm", account != null && !account.isEmailVerified() ? account.getEmail() : null);
    }
}
