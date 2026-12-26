package com.alexxlpz.crm_cbelleza.entities;

import com.alexxlpz.crm_cbelleza.booking.BookingSource;
import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Entity
@Table(name = "appointments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class Appointment {
    public static final int TREATMENT_SUMMARY_MAX_LENGTH = 2000;
    /** Duración de una cita sin duración guardada ni tratamiento con duración. */
    public static final int DEFAULT_DURATION_MINUTES = 60;

    /** Margen con la cita que deja el último momento para aceptar una solicitud (ver getResponseFinalAt). */
    public static final int FINAL_ANSWER_MARGIN_HOURS = 2;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "date_time", nullable = false)
    private LocalDateTime dateTime;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "treatment_id", nullable = false)
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler", "center"})
    private Treatment treatment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "center_id", nullable = false)
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
    private Center center;

    // For registered clients (nullable)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler", "password"})
    private User client;

    // For unregistered guest clients (nullable)
    @Column(name = "guest_name")
    private String guestName;

    @Column(name = "guest_phone")
    private String guestPhone;

    // Assigned worker (nullable for new appointments)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "worker_id")
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler", "password"})
    private User worker;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AppointmentStatus status;

    /** Lo que se cobra: el precio del tratamiento al reservar, que el trabajador corrige si hubo descuento o suplemento. */
    @Column(nullable = false)
    private Double price;

    /** Minutos que dura: los del tratamiento al crearla. Cambiar la duración del tratamiento no mueve las citas ya hechas. */
    @Column(name = "duration_minutes")
    private Integer durationMinutes;

    @Column(name = "worker_message", length = 500)
    private String workerMessage;

    /** Evento en el Google Calendar del trabajador asignado; nulo si no tiene la sincronización activada. */
    @Column(name = "google_event_id")
    private String googleEventId;

    /** Trabajador en cuyo Google Calendar está el evento (puede no ser el asignado si se cambió de profesional). */
    @Column(name = "google_event_owner_id")
    private Long googleEventOwnerId;

    /** Evento en el Google Calendar del cliente; nulo si no tiene la sincronización activada. */
    @Column(name = "client_google_event_id")
    private String clientGoogleEventId;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    /** Por dónde llegó la clienta que la pidió desde la web; nulo en las que crea el centro y en las anteriores a V43. */
    @Enumerated(EnumType.STRING)
    @Column(name = "booking_source", length = 20)
    private BookingSource bookingSource;

    /** Último cambio y cuándo: alimenta las campanas de avisos y los correos. */
    @Enumerated(EnumType.STRING)
    @Column(name = "last_change", length = 30)
    private AppointmentChange lastChange;

    @Column(name = "last_change_at")
    private LocalDateTime lastChangeAt;

    /** Hora anterior cuando el centro mueve una cita (se muestra al cliente: «antes: …»). */
    @Column(name = "previous_date_time")
    private LocalDateTime previousDateTime;

    /** Una propuesta (PROPOSED) sin respuesta se anula sola a esta hora. */
    @Column(name = "proposal_expires_at")
    private LocalDateTime proposalExpiresAt;

    /**
     * Una solicitud (PENDING) que nadie contesta se rechaza sola a esta hora (hora local del centro) y se avisa a la
     * clienta. Nula en lo que no es una solicitud y en las solicitudes anteriores a V48 que ya habían pasado.
     */
    @Column(name = "response_due_at")
    private LocalDateTime responseDueAt;

    /** Cuándo se avisó al centro de que la solicitud vence pronto (un solo correo por solicitud y plazo). */
    @Column(name = "response_reminder_sent_at")
    private LocalDateTime responseReminderSentAt;

    /** Cuándo se avisó a la clienta y al centro de que había pasado {@link #responseDueAt} sin respuesta. */
    @Column(name = "overdue_notice_sent_at")
    private LocalDateTime overdueNoticeSentAt;

    /** Desde cuándo espera esta solicitud respuesta del centro (hora del servidor); nulo si no espera. */
    @Column(name = "awaiting_since")
    private LocalDateTime awaitingSince;

    /** Minutos que tardó el centro en contestar la solicitud (o todo el plazo, si venció sin respuesta). */
    @Column(name = "response_minutes")
    private Integer responseMinutes;

    @Column(name = "reminder_sent_at")
    private LocalDateTime reminderSentAt;

    /**
     * Huella del enlace «Confirmo / No puedo ir» del último recordatorio que salió (el enlace solo va en el correo). Se
     * apunta cuando el correo ha salido y la cambia el recordatorio siguiente; mover la cita no la borra: la página
     * enseña siempre la hora de ahora.
     */
    @Column(name = "attendance_token_hash", length = 64)
    private String attendanceTokenHash;

    /** Cuándo confirmó la clienta que viene, desde el recordatorio; nulo si no ha contestado. */
    @Column(name = "attendance_confirmed_at")
    private LocalDateTime attendanceConfirmedAt;

    /** Cuándo se enseñó al cliente el aviso para valorar la cita (sale una sola vez); nulo si aún no. */
    @Column(name = "review_prompted_at")
    private LocalDateTime reviewPromptedAt;

    /** Resumen del tratamiento realizado (interno del centro: el cliente no lo ve). */
    @Column(name = "treatment_summary", length = TREATMENT_SUMMARY_MAX_LENGTH)
    private String treatmentSummary;

    /** El resumen es un aviso (reacción, alergia, producto que no le sentó bien): sale en sus próximas citas. */
    @Column(name = "treatment_alert", nullable = false)
    private boolean treatmentAlert;

    @Column(name = "summary_updated_at")
    private LocalDateTime summaryUpdatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "summary_updated_by_id")
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler", "password"})
    private User summaryUpdatedBy;

    @OneToMany(mappedBy = "appointment", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("dateTime ASC")
    @JsonIgnoreProperties({"appointment"})
    @Builder.Default
    private List<AppointmentProposal> proposals = new ArrayList<>();

    @Transient
    private Boolean isNewClient;

    public static final double MAX_PRICE = 10_000;

    /** Si nadie ha puesto precio, el de la carta en ese momento. */
    @PrePersist
    void defaultPrice() {
        if (price == null && treatment != null) {
            price = treatment.getPrice();
        }
        if (durationMinutes == null && treatment != null) {
            durationMinutes = treatment.getDuration();
        }
    }

    /** Duración de esta cita en minutos: la guardada al crearla o, en citas sin ella, la del tratamiento (60 si no hay). */
    public int getDurationMinutes() {
        if (durationMinutes != null && durationMinutes > 0) {
            return durationMinutes;
        }
        try {
            if (treatment != null) {
                return durationOf(null, treatment.getDuration());
            }
        } catch (Exception ignored) {
            // Sin sesión para leer el tratamiento: se usa la duración por defecto
        }
        return DEFAULT_DURATION_MINUTES;
    }

    /**
     * La misma regla que {@link #getDurationMinutes()} para las consultas que leen solo unas columnas de la cita (sin
     * cargarla): la guardada en la cita, si no la del tratamiento y si no {@value #DEFAULT_DURATION_MINUTES} minutos.
     */
    public static int durationOf(Integer ownMinutes, Integer treatmentMinutes) {
        if (ownMinutes != null && ownMinutes > 0) {
            return ownMinutes;
        }
        return treatmentMinutes != null && treatmentMinutes > 0 ? treatmentMinutes : DEFAULT_DURATION_MINUTES;
    }

    /**
     * {@link #statusAt} para quien solo tiene el estado guardado, la hora y la duración: una confirmada que ya ha
     * terminado a la hora {@code now} (del centro) se lee como completada.
     */
    public static AppointmentStatus statusAt(AppointmentStatus stored, LocalDateTime dateTime, int durationMinutes,
                                             LocalDateTime now) {
        if (stored == AppointmentStatus.CONFIRMED && dateTime != null && !now.isBefore(dateTime.plusMinutes(durationMinutes))) {
            return AppointmentStatus.COMPLETED;
        }
        return stored;
    }

    public void recordChange(AppointmentChange change, LocalDateTime at) {
        this.lastChange = change;
        this.lastChangeAt = at;
    }

    /**
     * La cita cambia de hora: el recordatorio y la respuesta eran de la hora de antes, así que la hora nueva tendrá su
     * recordatorio. El enlace del correo ya enviado sigue valiendo: lleva a la página con la hora nueva (y la de antes),
     * donde puede confirmar o anular; no se queda en un «enlace no válido» sin explicación.
     */
    public void forgetReminder() {
        this.reminderSentAt = null;
        this.attendanceConfirmedAt = null;
    }

    /** Ha confirmado desde el recordatorio que viene y la cita sigue confirmada ({@code now}: hora del centro). */
    public boolean isAttendanceConfirmed(LocalDateTime now) {
        return attendanceConfirmedAt != null && statusAt(now) == AppointmentStatus.CONFIRMED;
    }

    /**
     * Le ha llegado el recordatorio de esta hora con «Confirmo / No puedo ir» y aún no ha contestado; la cita está por
     * venir ({@code now}: hora del centro). Tras mover la cita no, hasta que salga el recordatorio de la hora nueva.
     */
    public boolean isAttendanceAwaited(LocalDateTime now) {
        return attendanceConfirmedAt == null && attendanceTokenHash != null && reminderSentAt != null
                && statusAt(now) == AppointmentStatus.CONFIRMED && dateTime != null && dateTime.isAfter(now);
    }

    /** Aún no ha empezado (hora local del centro): el cliente todavía puede anularla. */
    public boolean isUpcoming() {
        return dateTime != null && dateTime.isAfter(centerNow());
    }

    /**
     * «Ahora» en la hora local del centro, que es en la que se guarda {@link #dateTime}. Si el centro no se puede
     * leer (cita sin centro o fuera de la sesión de Hibernate), la hora del servidor (TZ=Europe/Madrid en Docker).
     */
    /**
     * Hasta cuándo puede el centro aceptar esta solicitud (hora del centro): {@value #FINAL_ANSWER_MARGIN_HOURS} h antes
     * de la cita, aunque haya pasado {@link #responseDueAt}; si se pidió con menos margen, su plazo (la hora de la cita).
     * Entonces se rechaza sola. Nulo si no es una solicitud con plazo.
     */
    public LocalDateTime getResponseFinalAt() {
        if (responseDueAt == null || dateTime == null) {
            return null;
        }
        LocalDateTime latest = dateTime.minusHours(FINAL_ANSWER_MARGIN_HOURS);
        return latest.isAfter(responseDueAt) ? latest : responseDueAt;
    }

    /** Solicitud que ha pasado su plazo sin respuesta pero aún se puede aceptar (la clienta ya lo sabe). */
    public boolean isResponseOverdue() {
        if (status != AppointmentStatus.PENDING || responseDueAt == null) {
            return false;
        }
        LocalDateTime now = centerNow();
        return !responseDueAt.isAfter(now) && getResponseFinalAt().isAfter(now);
    }

    private LocalDateTime centerNow() {
        try {
            if (center != null) {
                return LocalDateTime.now(ZoneId.of(center.getTimeZone() != null ? center.getTimeZone() : CenterTimeZones.DEFAULT));
            }
        } catch (RuntimeException ignored) {
            // Centro sin cargar y sin sesión: la hora del servidor, como antes
        }
        return LocalDateTime.now();
    }

    /**
     * Solicitud que nadie contestó y cuya hora ya ha pasado (hora local del centro): ya no se puede aceptar ni proponer
     * otra hora, no cuenta como pendiente y en los historiales sale como «Sin respuesta».
     */
    public boolean isUnanswered() {
        return status == AppointmentStatus.PENDING && dateTime != null && !dateTime.isAfter(centerNow());
    }

    /** Lo que dice la etiqueta de estado en los historiales (cliente y ficha del cliente). */
    public String getStatusLabel() {
        return isUnanswered() ? "Sin respuesta" : getStatus().label();
    }

    /** Clase CSS de esa etiqueta ({@code badge-...}): una solicitud sin respuesta se pinta como anulada. */
    public String getStatusBadge() {
        return "badge-" + (isUnanswered() ? "cancelled" : getStatus().name().toLowerCase(Locale.ROOT));
    }

    /** El resumen del tratamiento se escribe cuando la cita confirmada ya ha empezado ({@code now}: hora del centro). */
    public boolean isSummaryEditableAt(LocalDateTime now) {
        AppointmentStatus current = getStatus();
        return current == AppointmentStatus.COMPLETED
                || (current == AppointmentStatus.CONFIRMED && dateTime != null && !dateTime.isAfter(now));
    }

    /** true si [start, end) se solapa con esta cita. */
    public boolean overlaps(LocalDateTime start, LocalDateTime end) {
        return start.isBefore(getEndDateTime()) && end.isAfter(dateTime);
    }

    public LocalDateTime getEndDateTime() {
        if (this.dateTime == null) {
            return null;
        }
        return this.dateTime.plusMinutes(getDurationMinutes());
    }

    /**
     * Una cita confirmada cuya hora de fin (hora del centro) ya ha pasado se lee como COMPLETED. En la base de datos
     * la guarda así el {@code AppointmentStatusScheduler} cada minuto; aquí no se cambia el campo al cargarla.
     */
    public AppointmentStatus getStatus() {
        return statusAt(centerNow());
    }

    /**
     * El estado tal como se lee en el instante {@code now} (hora local del centro): una cita confirmada que ya ha
     * terminado a esa hora es COMPLETED. Para cálculos que reciben «ahora» de fuera ({@code CenterClock}) y así no
     * dependen del reloj del sistema.
     */
    public AppointmentStatus statusAt(LocalDateTime now) {
        if (this.status == AppointmentStatus.CONFIRMED && this.dateTime != null) {
            LocalDateTime end = getEndDateTime();
            if (end != null && !now.isBefore(end)) {
                return AppointmentStatus.COMPLETED;
            }
        }
        return this.status;
    }

    public void setStatus(AppointmentStatus status) {
        if (status == AppointmentStatus.CONFIRMED && this.dateTime != null) {
            LocalDateTime end = getEndDateTime();
            if (end != null && !centerNow().isBefore(end)) {
                this.status = AppointmentStatus.COMPLETED;
                return;
            }
        }
        this.status = status;
    }
}
