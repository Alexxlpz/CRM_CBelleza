package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Lo que lee el equipo sobre el plazo de una solicitud en «Por aprobar» y en la agenda. */
class RequestDeadlineTextTest {

    private static final LocalDateTime MONDAY_8 = LocalDateTime.of(2027, 3, 1, 8, 0);

    private static Appointment request(LocalDateTime start, LocalDateTime due) {
        return Appointment.builder().status(AppointmentStatus.PENDING).dateTime(start).responseDueAt(due).build();
    }

    @Test
    void beforeTheDeadlineItSaysWhenToAnswerAndWhenItIsRejected() {
        Appointment app = request(MONDAY_8.plusDays(1).withHour(10), MONDAY_8.withHour(20));
        assertEquals("Contestadla antes de hoy a las 20:00. Si no, avisamos a la clienta y se rechaza sola mañana a las 08:00.",
                RequestDeadlineText.forTeam(app, MONDAY_8));
    }

    @Test
    void afterTheDeadlineItCanStillBeAccepted() {
        Appointment app = request(MONDAY_8.plusDays(1).withHour(10), MONDAY_8.withHour(20));
        assertEquals("Ha pasado el plazo y la clienta ya sabe que aún no la habéis contestado. Podéis aceptarla hasta"
                        + " mañana a las 08:00; después se rechaza sola.",
                RequestDeadlineText.forTeam(app, MONDAY_8.withHour(21)));
    }

    @Test
    void withoutRoomAfterTheDeadlineItIsRejectedThen() {
        Appointment app = request(MONDAY_8.withHour(9).withMinute(30), MONDAY_8.withHour(9).withMinute(30));
        assertEquals("Si nadie la contesta, se rechaza sola hoy a las 09:30.", RequestDeadlineText.forTeam(app, MONDAY_8));
    }

    @Test
    void confirmedAppointmentsHaveNoDeadline() {
        Appointment app = request(MONDAY_8.plusDays(1), null);
        app.setStatus(AppointmentStatus.CONFIRMED);
        assertNull(RequestDeadlineText.forTeam(app, MONDAY_8));
    }
}
