package com.alexxlpz.crm_cbelleza.scheduler;

import com.alexxlpz.crm_cbelleza.mail.AppointmentMailService;
import com.alexxlpz.crm_cbelleza.services.AppointmentLifecycleService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tareas de cada minuto: marca como completadas las citas confirmadas que ya han terminado, anula las propuestas que
 * han caducado sin respuesta, avisa al centro de las solicitudes que vencen pronto, rechaza las que nadie ha contestado
 * a tiempo y envía los recordatorios de 24 h.
 */
@Component
public class AppointmentStatusScheduler {

    private static final Logger log = LoggerFactory.getLogger(AppointmentStatusScheduler.class);
    private final AppointmentLifecycleService lifecycleService;
    private final BookingService bookingService;
    private final AppointmentMailService mailService;

    public AppointmentStatusScheduler(AppointmentLifecycleService lifecycleService,
                                      BookingService bookingService,
                                      AppointmentMailService mailService) {
        this.lifecycleService = lifecycleService;
        this.bookingService = bookingService;
        this.mailService = mailService;
    }

    @Scheduled(fixedRate = 60_000)
    public void autoUpdateCompletedAppointments() {
        run("actualizar el estado de las citas finalizadas", () -> {
            int updated = lifecycleService.completePastAppointments();
            if (updated > 0) {
                log.info("Marcadas como completadas {} cita(s) finalizadas", updated);
            }
        });
        run("anular las propuestas caducadas", () -> {
            int expired = bookingService.expireProposals();
            if (expired > 0) {
                log.info("Anuladas {} propuesta(s) caducadas sin respuesta", expired);
            }
        });
        run("avisar al centro de las solicitudes que vencen pronto", () -> {
            int sent = mailService.sendRequestReminders();
            if (sent > 0) {
                log.info("Avisados {} centro(s) de solicitudes que vencen pronto", sent);
            }
        });
        run("avisar de las solicitudes que han pasado su plazo", () -> {
            int sent = mailService.sendOverdueNotices();
            if (sent > 0) {
                log.info("Avisados {} centro(s) de solicitudes que han pasado su plazo", sent);
            }
        });
        run("rechazar las solicitudes que ya no se pueden aceptar", this::expireRequests);
        run("enviar los recordatorios de cita", () -> {
            int sent = mailService.sendReminders();
            if (sent > 0) {
                log.info("Enviados {} recordatorio(s) de cita", sent);
            }
        });
    }

    /**
     * Rechaza las solicitudes que nadie ha contestado y ya no se pueden aceptar (2 h antes de la cita), centro a centro: cada uno en su transacción y con su
     * bloqueo, y un fallo en uno no frena a los demás.
     */
    private void expireRequests() {
        int expired = 0;
        for (Long centerId : bookingService.centersWithExpiredRequests()) {
            try {
                expired += bookingService.expireRequests(centerId);
            } catch (RuntimeException e) {
                log.error("Error al rechazar las solicitudes vencidas del centro {}", centerId, e);
            }
        }
        if (expired > 0) {
            log.info("Rechazadas {} solicitud(es) sin contestar a tiempo", expired);
        }
    }

    /** Un fallo en una tarea no impide las demás. */
    private static void run(String task, Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.error("Error al {}", task, e);
        }
    }
}
