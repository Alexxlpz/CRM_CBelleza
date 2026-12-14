package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * «Confirmo» y «No puedo ir» del recordatorio de las 24 h ({@code /cita/{token}}). El enlace secreto del correo dice de
 * qué cita se trata, así que no hace falta iniciar sesión: sirve también a las clientas sin cuenta. En la base de datos
 * solo está su huella ({@link SecureTokens}). Si la cita cambia de hora el enlace sigue valiendo y la página enseña la
 * hora nueva; deja de valer cuando sale el recordatorio siguiente, que trae otro. Pasada la hora de la cita ya no se
 * puede contestar y la página no enseña ni el tratamiento ni la hora: solo qué fue de la cita y cómo llamar al centro.
 * Anular va por {@link BookingService#cancelFromReminder(String)}.
 */
@Service
public class AttendanceService {

    private static final Locale ES = Locale.forLanguageTag("es");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'a las' HH:mm", ES);

    private final AppointmentRepository appointments;
    private final BookingService booking;
    private final Clock clock;

    public AttendanceService(AppointmentRepository appointments, BookingService booking, Clock clock) {
        this.appointments = appointments;
        this.booking = booking;
        this.clock = clock;
    }

    /** Qué puede hacer la clienta con su cita desde el enlace. */
    public enum State {
        /** Confirmada, por venir y sin contestar: «Confirmo» o «No puedo ir». */
        OPEN,
        /** Ya ha confirmado; aún puede decir que no puede ir. */
        CONFIRMED,
        /** Anulada (por ella o por el centro) o rechazada. */
        CANCELLED,
        /** Ya ha empezado o ha pasado. */
        PAST
    }

    /**
     * Lo que enseña la página del enlace. Tratamiento, hora y profesional solo mientras la cita está por venir (nulos
     * después: un correo reenviado o un registro de accesos no los descubre). {@code when}: «martes 10 de diciembre a
     * las 11:00» (hora del centro); {@code previousWhen}: la hora de antes si el centro o ella la han movido;
     * {@code hasAccount}: puede entrar en «Mis citas»; {@code callToCancelHours}: el plazo del centro para anular desde
     * la web si ya ha pasado (entonces solo puede llamar), 0 si aún puede anularla desde el enlace.
     */
    public record AttendanceView(State state, String clientName, String treatmentName, String when, String previousWhen,
                                 String workerName, String centerName, String centerAddress, String centerPhone,
                                 String directionsUrl, boolean hasAccount, int callToCancelHours) {

        public boolean isAnswerable() {
            return state == State.OPEN || state == State.CONFIRMED;
        }

        /** «No puedo ir» anula la cita; si no, la página enseña «Llamar al centro». */
        public boolean canCancel() {
            return callToCancelHours == 0;
        }
    }

    @Transactional(readOnly = true)
    public AttendanceView view(String token) {
        Appointment appointment = appointments.findByAttendanceTokenHash(SecureTokens.hash(token))
                .orElseThrow(() -> new ResourceNotFoundException("Este enlace no es válido."));
        Center center = appointment.getCenter();
        User client = appointment.getClient();
        LocalDateTime now = CenterClock.now(clock, center);
        State state = state(appointment, now);
        boolean upcoming = appointment.getDateTime().isAfter(now);
        String firstName = client != null && client.getName() != null ? client.getName().trim().split("\\s+")[0] : null;
        // La hora de antes solo mientras puede contestar: en una cita anulada no aporta nada
        boolean moved = appointment.getPreviousDateTime() != null && (state == State.OPEN || state == State.CONFIRMED);
        // Pasado el plazo del centro para anular desde la web, «No puedo ir» ya no anula: tiene que llamar
        boolean callToCancel = (state == State.OPEN || state == State.CONFIRMED)
                && booking.clientCancelProblem(appointment).isPresent();
        return new AttendanceView(
                state,
                firstName,
                upcoming ? appointment.getTreatment().getName() : null,
                upcoming ? appointment.getDateTime().format(WHEN) : null,
                upcoming && moved ? appointment.getPreviousDateTime().format(WHEN) : null,
                upcoming && appointment.getWorker() != null ? appointment.getWorker().getName() : null,
                center.getName(),
                blankToNull(center.getAddress()),
                blankToNull(center.getPhone()),
                center.getDirectionsUrl(),
                client != null && client.hasAccount() && !client.isDeleted(),
                callToCancel ? center.getClientCancelHours() : 0);
    }

    /** «Confirmo»: la agenda y «Hoy» lo marcan. Pulsarlo otra vez no cambia nada. */
    @Transactional
    public void confirm(String token) {
        Appointment appointment = booking.lockByAttendanceToken(token);
        State state = state(appointment, CenterClock.now(clock, appointment.getCenter()));
        if (state == State.CONFIRMED) {
            return;
        }
        if (state != State.OPEN) {
            throw new BusinessRuleException(state == State.CANCELLED
                    ? "Esta cita está anulada: ya no hace falta confirmarla."
                    : "Esta cita ya ha pasado.");
        }
        // Con el reloj del servidor, como lastChangeAt
        appointment.setAttendanceConfirmedAt(LocalDateTime.now(clock));
    }

    static State state(Appointment appointment, LocalDateTime now) {
        AppointmentStatus status = appointment.statusAt(now);
        if (status == AppointmentStatus.CANCELLED || status == AppointmentStatus.REJECTED) {
            return State.CANCELLED;
        }
        if (status != AppointmentStatus.CONFIRMED || !appointment.getDateTime().isAfter(now)) {
            return State.PAST;
        }
        return appointment.isAttendanceConfirmed(now) ? State.CONFIRMED : State.OPEN;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
