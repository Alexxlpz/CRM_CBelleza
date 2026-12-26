package com.alexxlpz.crm_cbelleza.dto;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;

import java.time.LocalDateTime;

/**
 * Una cita leída en unas pocas columnas, sin cargar la entidad ni sus relaciones: para las cuentas que solo necesitan
 * su estado a una hora (el resumen del mes del panel del dueño, el historial de «Análisis» y la campana del equipo).
 * {@code clientId} es nulo en las citas sin cuenta de cliente; {@code treatmentMinutes}: la duración del tratamiento,
 * por si la cita no tiene la suya guardada.
 */
public record AppointmentRow(Long clientId, LocalDateTime dateTime, Double price, AppointmentStatus status,
                             Integer durationMinutes, Integer treatmentMinutes) {

    /** El estado a la hora {@code now} del centro, con la misma regla que {@link Appointment#statusAt(LocalDateTime)}. */
    public AppointmentStatus statusAt(LocalDateTime now) {
        return Appointment.statusAt(status, dateTime, Appointment.durationOf(durationMinutes, treatmentMinutes), now);
    }

    /** Es una visita a la hora {@code now}: una cita con cliente que ya está completada. */
    public boolean isVisitAt(LocalDateTime now) {
        return clientId != null && statusAt(now) == AppointmentStatus.COMPLETED;
    }

    public double amount() {
        return price != null ? price : 0;
    }
}
