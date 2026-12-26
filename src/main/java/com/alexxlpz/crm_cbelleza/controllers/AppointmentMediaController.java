package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.dto.AppointmentCalendarDTO;
import com.alexxlpz.crm_cbelleza.exceptions.ApiEndpoint;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AppointmentMediaService;
import com.alexxlpz.crm_cbelleza.services.AppointmentService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.List;

/**
 * Fotos y vídeos del resumen del tratamiento (modal del resumen en la agenda y en la ficha del cliente). Subir y quitar
 * devuelven la cita en el formato de la agenda, como el resto de acciones de la cita.
 */
@RestController
@ApiEndpoint
public class AppointmentMediaController {

    private final AppointmentMediaService mediaService;
    private final AppointmentService appointmentService;

    public AppointmentMediaController(AppointmentMediaService mediaService, AppointmentService appointmentService) {
        this.mediaService = mediaService;
        this.appointmentService = appointmentService;
    }

    @PostMapping("/worker/appointments/{id}/media")
    public AppointmentCalendarDTO upload(@AuthenticationPrincipal AppUserDetails worker,
                                         @PathVariable Long id,
                                         @RequestParam(required = false) MultipartFile file,
                                         @RequestParam(defaultValue = "false") boolean healthConsent) {
        mediaService.add(worker.getCenterId(), id, worker.getId(), file, healthConsent);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    @PostMapping("/worker/appointments/{id}/media/{mediaId}/delete")
    public AppointmentCalendarDTO remove(@AuthenticationPrincipal AppUserDetails worker,
                                         @PathVariable Long id,
                                         @PathVariable Long mediaId) {
        mediaService.remove(worker.getCenterId(), id, mediaId);
        return appointmentService.getCalendarAppointment(worker.getCenterId(), id);
    }

    /** Lo más que se manda de una vez cuando el navegador pide un vídeo por partes («desde aquí hasta el final»). */
    static final int MAX_RANGE_BYTES = 2 * 1024 * 1024;

    /**
     * El fichero, solo para el equipo del centro. Un vídeo se pide por partes (Range, Safari lo necesita para
     * reproducirlo): cada parte se lee de la base de datos con SUBSTRING, sin cargar el vídeo entero (hasta 30 MB) en
     * cada petición. Sin Range (las fotos) va entero. Cada id es un fichero que no cambia: caché privada larga.
     */
    @GetMapping("/worker/media/{mediaId}")
    public ResponseEntity<byte[]> file(@AuthenticationPrincipal AppUserDetails worker, @PathVariable Long mediaId,
                                       @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        AppointmentMediaService.MediaInfo info = mediaService.info(worker.getCenterId(), mediaId);
        if (rangeHeader == null || info.size() == 0) {
            return headers(ResponseEntity.ok(), info).body(mediaService.bytes(info, 0, Math.toIntExact(info.size())));
        }
        long start;
        long end;
        try {
            List<HttpRange> ranges = HttpRange.parseRanges(rangeHeader);
            if (ranges.size() != 1) {
                throw new IllegalArgumentException("Solo se atiende un trozo por petición");
            }
            start = ranges.getFirst().getRangeStart(info.size());
            end = Math.min(ranges.getFirst().getRangeEnd(info.size()), start + MAX_RANGE_BYTES - 1);
            if (start >= info.size() || end < start) {
                // Un trozo que empieza después del final («bytes=5000-» de un fichero de 4.096 bytes)
                throw new IllegalArgumentException("Trozo fuera del fichero");
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + info.size()).build();
        }
        return headers(ResponseEntity.status(HttpStatus.PARTIAL_CONTENT), info)
                .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + info.size())
                .body(mediaService.bytes(info, start, Math.toIntExact(end - start + 1)));
    }

    private static ResponseEntity.BodyBuilder headers(ResponseEntity.BodyBuilder response, AppointmentMediaService.MediaInfo info) {
        return response.contentType(MediaType.parseMediaType(info.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.ACCEPT_RANGES, "bytes");
    }
}
