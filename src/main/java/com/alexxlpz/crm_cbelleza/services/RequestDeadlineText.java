package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Lo que ve el equipo sobre el plazo de una solicitud, igual en «Por aprobar» del panel y en la agenda. Al pasar el plazo
 * ({@code responseDueAt}) se avisa a la clienta, pero aún se puede aceptar hasta {@link Appointment#getResponseFinalAt()}.
 */
public final class RequestDeadlineText {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private RequestDeadlineText() {
    }

    /** Nulo si no es una solicitud pendiente con plazo. {@code now}: hora del centro. */
    public static String forTeam(Appointment app, LocalDateTime now) {
        if (app.getStatus() != AppointmentStatus.PENDING || app.getResponseDueAt() == null) {
            return null;
        }
        LocalDateTime due = app.getResponseDueAt();
        LocalDateTime last = app.getResponseFinalAt();
        LocalDate today = now.toLocalDate();
        if (!due.isAfter(now)) {
            return "Ha pasado el plazo y la clienta ya sabe que aún no la habéis contestado. Podéis aceptarla hasta "
                    + when(last, today) + "; después se rechaza sola.";
        }
        if (!last.isAfter(due)) {
            return "Si nadie la contesta, se rechaza sola " + when(due, today) + ".";
        }
        return "Contestadla antes de " + when(due, today) + ". Si no, avisamos a la clienta y se rechaza sola "
                + when(last, today) + ".";
    }

    /** «hoy a las 14:30», «mañana a las 09:00» o «el vie 26 dic a las 10:00». */
    static String when(LocalDateTime moment, LocalDate today) {
        String day = moment.toLocalDate().isEqual(today) ? "hoy"
                : moment.toLocalDate().isEqual(today.plusDays(1)) ? "mañana" : "el " + FriendlyDates.shortDate(moment.toLocalDate());
        return day + " a las " + moment.format(TIME);
    }
}
