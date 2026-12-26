package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.AgendaSnapshot;
import com.alexxlpz.crm_cbelleza.booking.BookingSource;
import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentProposal;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.EmailNotConfirmedException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.forms.FormText;
import com.alexxlpz.crm_cbelleza.forms.NewClientForm;
import com.alexxlpz.crm_cbelleza.forms.WorkerAppointmentForm;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serial;
import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Todo lo que cambia una cita: solicitud del cliente, respuesta del centro, citas creadas y movidas por el
 * trabajador, propuestas de otras horas y anulaciones.
 * <p>
 * Las operaciones que ocupan agenda bloquean la fila del centro para que dos peticiones simultáneas no
 * puedan llenar el mismo hueco. Si cabe una cita lo decide {@link AgendaSnapshot}: cabinas del centro,
 * profesionales libres, bloqueos de agenda y horas propuestas a otros clientes.
 * Cada cambio queda anotado en la cita ({@code lastChange}) y publica un {@link AppointmentChangedEvent}.
 */
@Service
public class BookingService {

    /** Máximo de horas que se pueden proponer a la vez. */
    public static final int MAX_PROPOSALS = 3;
    /** Solicitudes sin responder que un cliente puede tener a la vez en un centro (evita llenar la agenda de peticiones). */
    public static final int MAX_PENDING_REQUESTS = 3;
    /**
     * Citas por venir (pendientes, propuestas o confirmadas) que un cliente puede tener a la vez en un centro. Con
     * «aceptar automáticamente» las citas nacen confirmadas y no cuentan como solicitudes: sin este tope una cuenta
     * podría llenar la agenda entera del centro.
     */
    public static final int MAX_UPCOMING_BOOKINGS = 10;
    /** Largo máximo de la nota del centro al cliente (columna {@code worker_message}). */
    public static final int MAX_MESSAGE = 500;
    /**
     * Una solicitud vence como muy tarde estas horas antes de la cita ({@link #responseDeadline}): así la clienta aún
     * tiene tiempo de buscar otra hora.
     */
    public static final int RESPONSE_MARGIN_HOURS = Appointment.FINAL_ANSWER_MARGIN_HOURS;
    /** Nota que queda en una solicitud que nadie contestó a tiempo: la ve el equipo en el historial de la clienta. */
    public static final String REQUEST_EXPIRED_NOTE = "Nadie la contestó a tiempo: se rechazó sola y se avisó a la clienta.";

    private final AppointmentRepository appointmentRepository;
    private final CenterRepository centerRepository;
    private final TreatmentRepository treatmentRepository;
    private final UserRepository userRepository;
    private final ClientCardService clientCardService;
    private final LoyaltyService loyaltyService;
    private final AgendaAvailabilityService availability;
    private final OpeningHoursService openingHours;
    private final ResponseTimeService responseTimes;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final int proposalHours;
    private final int maxMonthsAhead;

    public BookingService(AppointmentRepository appointmentRepository,
                          CenterRepository centerRepository,
                          TreatmentRepository treatmentRepository,
                          UserRepository userRepository,
                          ClientCardService clientCardService,
                          LoyaltyService loyaltyService,
                          AgendaAvailabilityService availability,
                          OpeningHoursService openingHours,
                          ResponseTimeService responseTimes,
                          ApplicationEventPublisher events,
                          Clock clock,
                          @Value("${crm.booking.proposal-hours:48}") int proposalHours,
                          @Value("${crm.booking.max-months-ahead:6}") int maxMonthsAhead) {
        this.maxMonthsAhead = maxMonthsAhead;
        this.appointmentRepository = appointmentRepository;
        this.centerRepository = centerRepository;
        this.treatmentRepository = treatmentRepository;
        this.userRepository = userRepository;
        this.clientCardService = clientCardService;
        this.loyaltyService = loyaltyService;
        this.availability = availability;
        this.openingHours = openingHours;
        this.responseTimes = responseTimes;
        this.events = events;
        this.clock = clock;
        this.proposalHours = proposalHours;
    }

    /* =====================================================================
       Cliente
       ===================================================================== */

    /**
     * El cliente solicita una cita; queda PENDING hasta que el centro la apruebe. Si el centro acepta las citas
     * automáticamente, nace CONFIRMED con el profesional libre que menos citas tiene ese día (si por lo que sea no
     * queda ninguno libre, se queda pendiente como cualquier solicitud).
     */
    @Transactional
    public Appointment requestBooking(Long clientId, Long centerId, Long treatmentId, LocalDateTime start) {
        return requestBooking(clientId, centerId, treatmentId, null, start);
    }

    /**
     * Igual, con el profesional que ha elegido el cliente ({@code workerId}; nulo = «Cualquiera»). La cita queda a su
     * nombre aunque esté pendiente, y el centro la aprueba con él salvo que la cambie.
     */
    @Transactional
    public Appointment requestBooking(Long clientId, Long centerId, Long treatmentId, Long workerId, LocalDateTime start) {
        return requestBooking(clientId, centerId, treatmentId, workerId, start, null);
    }

    /** Igual, apuntando por dónde llegó la clienta ({@code source}: Instagram, el cartel QR…; para «Análisis»). */
    @Transactional
    public Appointment requestBooking(Long clientId, Long centerId, Long treatmentId, Long workerId, LocalDateTime start,
                                      BookingSource source) {
        Center center = lockCenter(centerId);
        if (!center.isPublished()) {
            throw new ResourceNotFoundException("Centro no encontrado.");
        }
        LocalDateTime now = CenterClock.now(clock, center);
        if (start.isBefore(now)) {
            throw new BusinessRuleException("No se puede reservar una fecha pasada.");
        }
        ensureMinNotice(center, start, now);
        ensureWithinBookingWindow(start, now);
        Treatment treatment = treatmentRepository.findByIdAndCenterId(treatmentId, centerId)
                .orElseThrow(() -> new BusinessRuleException("El tratamiento seleccionado no pertenece a este centro."));
        if (treatment.isHidden()) {
            throw new BusinessRuleException("Ese tratamiento ya no está en la carta del centro. Elige otro.");
        }
        if (!openingHours.forCenter(centerId).fits(start, treatment.getDuration())) {
            throw new BusinessRuleException("El servicio no cabe completo dentro del horario del centro.");
        }
        AgendaSnapshot.Request slot = new AgendaSnapshot.Request(start, treatment.getDuration(), null, null, true);
        AgendaSnapshot agenda = availability.snapshot(center, start.toLocalDate().atStartOfDay(), start.plusDays(1));
        ensureFits(agenda, slot);
        User free = freeCandidate(agenda, slot, treatment, workerId);

        User client = userRepository.findById(clientId)
                .orElseThrow(() -> new BusinessRuleException("Cliente no encontrado en el sistema."));
        // Quien se registró con correo y contraseña confirma antes que el correo es suyo (EmailConfirmationService)
        if (!client.isEmailVerified()) {
            throw new EmailNotConfirmedException(client.getEmail());
        }
        ensureClientIsFree(clientId, center, start, treatment.getDuration(), null);
        boolean confirmed = center.isAutoAcceptBookings() && free != null;
        if (appointmentRepository.countByCenterIdAndClientIdAndStatusInAndDateTimeAfter(centerId, clientId,
                List.of(AppointmentStatus.PENDING, AppointmentStatus.PROPOSED, AppointmentStatus.CONFIRMED), now)
                >= MAX_UPCOMING_BOOKINGS) {
            throw new BusinessRuleException("Ya tienes " + MAX_UPCOMING_BOOKINGS + " citas por venir en este centro. "
                    + "Si necesitas más, llama al centro o anula alguna desde «Mis citas».");
        }
        if (!confirmed && appointmentRepository.countByCenterIdAndClientIdAndStatusInAndDateTimeAfter(centerId, clientId,
                List.of(AppointmentStatus.PENDING, AppointmentStatus.PROPOSED), now) >= MAX_PENDING_REQUESTS) {
            throw new BusinessRuleException("Ya tienes " + MAX_PENDING_REQUESTS + " solicitudes sin responder en este centro. "
                    + "Espera a que te contesten o anula alguna desde «Mis citas».");
        }
        User worker = confirmed || workerId != null ? free : null;
        AppointmentChange change = confirmed ? AppointmentChange.BOOKED : AppointmentChange.REQUESTED;

        Appointment appointment = Appointment.builder()
                .dateTime(start)
                .treatment(treatment)
                .center(center)
                .client(client)
                .worker(worker)
                .price(treatment.priceOn(now.toLocalDate()))
                .status(confirmed ? AppointmentStatus.CONFIRMED : AppointmentStatus.PENDING)
                .workerMessage("")
                .createdAt(LocalDateTime.now(clock))
                .bookingSource(source)
                // Una solicitud tiene plazo para que el centro la conteste; si nadie lo hace, se rechaza sola
                .responseDueAt(confirmed ? null : responseDeadline(now, start, responseTimes.hoursFor(center)))
                .awaitingSince(confirmed ? null : LocalDateTime.now(clock))
                .build();
        appointment.recordChange(change, LocalDateTime.now(clock));
        Appointment saved = save(appointment, change);
        if (confirmed) {
            releaseTakenProposals(center, saved);
        }
        // «Haz una reserva de prueba» de los primeros pasos: cuenta la primera cita pedida desde la web
        if (center.getFirstClientBookingAt() == null) {
            center.setFirstClientBookingAt(LocalDateTime.now(clock));
        }
        return saved;
    }

    /** El cliente elige una de las horas que le propuso el centro: la cita queda confirmada a esa hora. */
    @Transactional
    public void acceptProposal(Long clientId, Long appointmentId, Long proposalId) {
        Center center = lockCenterOfClientAppointment(clientId, appointmentId);
        Appointment appointment = findForClient(clientId, appointmentId);
        LocalDateTime now = CenterClock.now(clock, center);
        if (appointment.getStatus() != AppointmentStatus.PROPOSED || isExpired(appointment, now)) {
            throw new BusinessRuleException("Esta propuesta ya no está disponible.");
        }
        AppointmentProposal chosen = appointment.getProposals().stream()
                .filter(p -> p.getId().equals(proposalId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Esa hora no forma parte de la propuesta."));
        if (chosen.getDateTime().isBefore(now)) {
            throw new BusinessRuleException("Esa hora ya ha pasado. Elige otra o pide una cita nueva.");
        }
        Long workerId = appointment.getWorker() != null ? appointment.getWorker().getId() : null;
        String problem = availability.snapshot(center, chosen.getDateTime(), chosen.getDateTime().plusDays(1))
                .problem(new AgendaSnapshot.Request(chosen.getDateTime(), duration(appointment), workerId, appointment.getId(), true))
                .orElse(null);
        if (problem != null) {
            throw new BusinessRuleException("Esa hora ya no está disponible. Elige otra de la propuesta.");
        }
        // Igual que al reservar: la clienta no puede quedarse con dos citas a la vez (en este centro o en otro)
        ensureClientIsFree(clientId, center, chosen.getDateTime(), duration(appointment), appointment.getId());
        appointment.setDateTime(chosen.getDateTime());
        appointment.setStatus(AppointmentStatus.CONFIRMED);
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.PROPOSAL_ACCEPTED, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.PROPOSAL_ACCEPTED);
    }

    /** Ninguna de las horas propuestas le viene bien al cliente: la cita queda anulada. */
    @Transactional
    public void declineProposal(Long clientId, Long appointmentId) {
        lockCenterOfClientAppointment(clientId, appointmentId);
        Appointment appointment = findForClient(clientId, appointmentId);
        if (appointment.getStatus() != AppointmentStatus.PROPOSED) {
            throw new BusinessRuleException("Esta propuesta ya no está disponible.");
        }
        appointment.setStatus(AppointmentStatus.CANCELLED);
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.PROPOSAL_DECLINED, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.PROPOSAL_DECLINED);
    }

    /**
     * El cliente anula una solicitud, una propuesta o una cita confirmada que aún no ha empezado; una confirmada, solo
     * dentro del plazo del centro ({@link Center#getClientCancelHours()}).
     */
    @Transactional
    public void cancelByClient(Long clientId, Long appointmentId) {
        Center center = lockCenterOfClientAppointment(clientId, appointmentId);
        cancelForClient(findForClient(clientId, appointmentId), center);
    }

    /**
     * El cliente borra su cuenta: sus citas por venir se anulan aunque estén dentro del plazo del centro para anular
     * desde la web (la cuenta deja de existir, no puede llamar desde ella). El centro recibe el aviso de siempre.
     */
    @Transactional
    public void cancelForDeletedAccount(Long clientId, Long appointmentId) {
        Center center = lockCenterOfClientAppointment(clientId, appointmentId);
        Appointment appointment = findForClient(clientId, appointmentId);
        ensureStillCancellable(appointment, CenterClock.now(clock, center));
        cancelAsClient(appointment);
    }

    /**
     * «No puedo ir» del recordatorio: lo mismo que anular desde «Mis citas», sin iniciar sesión (el enlace secreto del
     * correo dice de qué cita se trata). El centro recibe el aviso de siempre y el hueco queda libre.
     */
    @Transactional
    public void cancelFromReminder(String token) {
        Appointment appointment = lockByAttendanceToken(token);
        cancelForClient(appointment, appointment.getCenter());
    }

    /**
     * La cita del enlace «Confirmo / No puedo ir» con su centro bloqueado, como en todo cambio de cita: así no se cruza
     * con un cambio de hora o una anulación. Solo dentro de la transacción del llamante, que es la que guarda el bloqueo.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Appointment lockByAttendanceToken(String token) {
        String hash = SecureTokens.hash(token);
        Long centerId = appointmentRepository.findCenterIdByAttendanceTokenHash(hash)
                .orElseThrow(BookingService::invalidAttendanceLink);
        lockCenter(centerId);
        return appointmentRepository.findByAttendanceTokenHash(hash).orElseThrow(BookingService::invalidAttendanceLink);
    }

    private static ResourceNotFoundException invalidAttendanceLink() {
        return new ResourceNotFoundException("Este enlace no es válido.");
    }

    private void cancelForClient(Appointment appointment, Center center) {
        ensureClientCanCancel(appointment, center, CenterClock.now(clock, center));
        cancelAsClient(appointment);
    }

    private void cancelAsClient(Appointment appointment) {
        appointment.setStatus(AppointmentStatus.CANCELLED);
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.CANCELLED_BY_CLIENT, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.CANCELLED_BY_CLIENT);
    }

    /** Por qué el cliente no puede anular él mismo esta cita (estado o plazo del centro); vacío si puede. */
    public Optional<String> clientCancelProblem(Appointment appointment) {
        try {
            ensureClientCanCancel(appointment, appointment.getCenter(), CenterClock.now(clock, appointment.getCenter()));
            return Optional.empty();
        } catch (BusinessRuleException e) {
            return Optional.of(e.getMessage());
        }
    }

    /**
     * Una solicitud o una propuesta se puede retirar mientras no haya empezado; una cita confirmada, hasta
     * {@link Center#getClientCancelHours()} horas antes (0 = hasta que empieza). Después hay que llamar al centro.
     */
    private static void ensureClientCanCancel(Appointment appointment, Center center, LocalDateTime now) {
        ensureStillCancellable(appointment, now);
        int hours = center.getClientCancelHours();
        if (hours > 0 && appointment.statusAt(now) == AppointmentStatus.CONFIRMED
                && appointment.getDateTime().isBefore(now.plusHours(hours))) {
            throw new BusinessRuleException("Solo se puede anular desde la web hasta " + hours + " h antes de la cita. Llama a "
                    + center.getName() + " para anularla.");
        }
    }

    /** Solicitud, propuesta o cita confirmada que aún no ha empezado. */
    private static void ensureStillCancellable(Appointment appointment, LocalDateTime now) {
        AppointmentStatus status = appointment.statusAt(now);
        if (!(status.isOpen() || status == AppointmentStatus.CONFIRMED) || !appointment.getDateTime().isAfter(now)) {
            throw new BusinessRuleException("Esta cita ya no se puede anular.");
        }
    }

    /**
     * El cliente cambia la hora (y, si quiere, el profesional) de su solicitud o cita confirmada desde «Mis citas»,
     * hasta {@link Center#getClientRescheduleHours()} horas antes. Una cita confirmada sigue confirmada si a la nueva
     * hora queda libre el profesional elegido o, con «Cualquiera», alguien que haga el tratamiento; una solicitud
     * sigue pendiente. El centro recibe un aviso.
     */
    @Transactional
    public Appointment rescheduleByClient(Long clientId, Long appointmentId, Long workerId, LocalDateTime start) {
        Center center = lockCenterOfClientAppointment(clientId, appointmentId);
        Appointment appointment = findForClient(clientId, appointmentId);
        LocalDateTime now = CenterClock.now(clock, center);
        ensureClientCanReschedule(appointment, center, now);
        if (!start.isAfter(now)) {
            throw new BusinessRuleException("Elige una hora que no haya pasado.");
        }
        // Si solo cambia el profesional, la hora no es nueva: la antelación mínima no cuenta
        if (!start.equals(appointment.getDateTime())) {
            ensureMinNotice(center, start, now);
        }
        ensureWithinBookingWindow(start, now);
        Treatment treatment = appointment.getTreatment();
        if (!openingHours.forCenter(center.getId()).fits(start, appointment.getDurationMinutes())) {
            throw new BusinessRuleException("El servicio no cabe completo dentro del horario del centro.");
        }
        ensureClientIsFree(clientId, center, start, appointment.getDurationMinutes(), appointment.getId());
        AgendaSnapshot.Request slot = new AgendaSnapshot.Request(start, appointment.getDurationMinutes(), null, appointment.getId(), true);
        AgendaSnapshot agenda = availability.snapshot(center, start.toLocalDate().atStartOfDay(), start.plusDays(1));
        ensureFits(agenda, slot);
        boolean confirmed = appointment.getStatus() == AppointmentStatus.CONFIRMED;
        User free = confirmed && workerId == null ? keepWorkerIfFree(agenda, slot, appointment)
                : freeCandidate(agenda, slot, treatment, workerId);
        if (confirmed && free == null) {
            throw new SlotUnavailableException("No hay ningún profesional libre a esa hora para este servicio.");
        }
        User worker = confirmed || workerId != null ? free : null;

        boolean timeChanged = !start.equals(appointment.getDateTime());
        boolean workerChanged = !Objects.equals(worker != null ? worker.getId() : null,
                appointment.getWorker() != null ? appointment.getWorker().getId() : null);
        if (!timeChanged && !workerChanged) {
            return appointment;
        }
        if (timeChanged) {
            appointment.setPreviousDateTime(appointment.getDateTime());
            appointment.setDateTime(start);
            appointment.forgetReminder();
            if (!confirmed) {
                // Es otra solicitud para el centro: plazo nuevo para contestarla, contado desde ahora
                awaitResponse(appointment, center, now);
            }
        }
        appointment.setWorker(worker);
        appointment.recordChange(AppointmentChange.RESCHEDULED_BY_CLIENT, LocalDateTime.now(clock));
        Appointment saved = save(appointment, AppointmentChange.RESCHEDULED_BY_CLIENT);
        if (confirmed) {
            releaseTakenProposals(center, saved);
        }
        return saved;
    }

    /** Estados en los que una cita ocupa al cliente (aún no ha pasado ni se ha anulado). */
    private static final List<AppointmentStatus> CLIENT_BUSY = List.of(
            AppointmentStatus.PENDING, AppointmentStatus.PROPOSED, AppointmentStatus.CONFIRMED);
    private static final DateTimeFormatter CLASH_FORMAT = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");

    /**
     * Una persona no puede estar en dos sitios: falla si el cliente ya tiene otra cita (en este centro o en otro) que
     * se solapa con la nueva. Se compara en instantes porque cada centro guarda sus citas en su hora local.
     * {@code ignoreId} es la cita que se está moviendo (al cambiar la hora no choca consigo misma).
     */
    private void ensureClientIsFree(Long clientId, Center center, LocalDateTime start, int duration, Long ignoreId) {
        Instant from = toInstant(start, center);
        Instant to = toInstant(start.plusMinutes(duration), center);
        // Margen de un día a cada lado: cubre centros en otra zona horaria y citas largas que empiezan antes
        appointmentRepository.findByClientIdAndStatusInAndDateTimeBetween(clientId, CLIENT_BUSY,
                        start.minusDays(1), start.plusMinutes(duration).plusDays(1)).stream()
                .filter(other -> !other.getId().equals(ignoreId))
                .filter(other -> toInstant(other.getDateTime(), other.getCenter()).isBefore(to)
                        && toInstant(other.getEndDateTime(), other.getCenter()).isAfter(from))
                .findFirst()
                .ifPresent(other -> {
                    throw new BusinessRuleException("Ya tienes una cita a esa hora: " + other.getTreatment().getName()
                            + " el " + other.getDateTime().format(CLASH_FORMAT) + " en " + other.getCenter().getName()
                            + ". Elige otra hora o anula esa desde «Mis citas».");
                });
    }

    private static Instant toInstant(LocalDateTime local, Center center) {
        String zone = center != null && center.getTimeZone() != null ? center.getTimeZone() : CenterTimeZones.DEFAULT;
        return local.atZone(ZoneId.of(zone)).toInstant();
    }

    /** Con «Cualquiera» en una cita confirmada se queda quien la tenía si sigue libre a la nueva hora. */
    private User keepWorkerIfFree(AgendaSnapshot agenda, AgendaSnapshot.Request slot, Appointment appointment) {
        User current = appointment.getWorker();
        if (current != null && appointment.getTreatment().isDoneBy(current.getId())) {
            try {
                return freeCandidate(agenda, slot, appointment.getTreatment(), current.getId());
            } catch (BusinessRuleException ignored) {
                // Ya no está libre (o no está en el centro): cualquiera que haga el tratamiento
            }
        }
        return freeCandidate(agenda, slot, appointment.getTreatment(), null);
    }

    /** Por qué el cliente no puede cambiar él mismo la hora de esta cita (estado o plazo del centro); vacío si puede. */
    public Optional<String> clientRescheduleProblem(Appointment appointment) {
        try {
            ensureClientCanReschedule(appointment, appointment.getCenter(), CenterClock.now(clock, appointment.getCenter()));
            return Optional.empty();
        } catch (BusinessRuleException e) {
            return Optional.of(e.getMessage());
        }
    }

    private static void ensureClientCanReschedule(Appointment appointment, Center center, LocalDateTime now) {
        AppointmentStatus status = appointment.getStatus();
        if ((status != AppointmentStatus.PENDING && status != AppointmentStatus.CONFIRMED) || !appointment.getDateTime().isAfter(now)) {
            throw new BusinessRuleException("Esta cita ya no se puede cambiar.");
        }
        int hours = center.getClientRescheduleHours();
        if (hours <= 0) {
            throw new BusinessRuleException(center.getName() + " no deja cambiar la hora desde la web. Llama al centro para cambiarla.");
        }
        if (appointment.getDateTime().isBefore(now.plusHours(hours))) {
            throw new BusinessRuleException("Solo se puede cambiar hasta " + hours + " h antes de la cita. Llama al centro si necesitas cambiarla.");
        }
    }

    /* =====================================================================
       Centro: responder solicitudes
       ===================================================================== */

    /**
     * El centro confirma una solicitud (o una propuesta, a la hora que pidió el cliente). La atiende
     * {@code workerId} o, si no se indica, quien la aprueba. Falla si no queda cabina o el profesional está ocupado.
     */
    @Transactional
    public void approve(Long centerId, Long appointmentId, Long approverId, Long workerId, String message) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        if (!appointment.getStatus().isOpen()) {
            throw new BusinessRuleException("Esta cita ya no está pendiente.");
        }
        ensureNotPast(appointment, center);
        AgendaSnapshot agenda = availability.snapshot(center, appointment.getDateTime(), appointment.getDateTime().plusDays(1));
        AgendaSnapshot.Request slot = new AgendaSnapshot.Request(appointment.getDateTime(), duration(appointment), null,
                appointment.getId(), false);
        User worker = workerOfCenter(centerId, workerId != null ? workerId
                : appointment.getWorker() != null ? appointment.getWorker().getId()
                : defaultWorker(centerId, appointment, agenda, List.of(slot), approverId));
        ensureFits(agenda, new AgendaSnapshot.Request(appointment.getDateTime(), duration(appointment), worker.getId(), appointment.getId(), false));

        recordResponseTime(appointment);
        appointment.setStatus(AppointmentStatus.CONFIRMED);
        appointment.setWorker(worker);
        appointment.setWorkerMessage(note(message));
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.CONFIRMED, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.CONFIRMED);
        releaseTakenProposals(center, appointment);
    }

    /** El centro rechaza una solicitud o retira por completo una propuesta. */
    @Transactional
    public void reject(Long centerId, Long appointmentId, String message) {
        lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        if (!appointment.getStatus().isOpen()) {
            throw new BusinessRuleException("Esta cita ya no está pendiente.");
        }
        String note = note(message);
        recordResponseTime(appointment);
        appointment.setStatus(AppointmentStatus.REJECTED);
        appointment.setWorkerMessage(note);
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.REJECTED, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.REJECTED);
    }

    /**
     * Propone al cliente de 1 a {@value #MAX_PROPOSALS} horas alternativas. Esas horas quedan reservadas
     * para él (no las puede coger otro cliente) hasta que responda o caduque la propuesta.
     */
    @Transactional
    public void propose(Long centerId, Long appointmentId, Long proposerId, List<String> dateTimes, String message) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        if (!appointment.getStatus().isOpen()) {
            throw new BusinessRuleException("Solo se pueden proponer horas para solicitudes pendientes.");
        }
        if (appointment.getStatus() == AppointmentStatus.PENDING) {
            // Una propuesta abierta sí se puede cambiar aunque ya haya pasado la hora que pidió el cliente
            ensureNotPast(appointment, center);
        }
        List<LocalDateTime> times = (dateTimes == null ? List.<String>of() : dateTimes).stream()
                .filter(value -> !FormText.isBlank(value))
                .map(BookingService::parse)
                .distinct()
                .sorted()
                .toList();
        if (times.isEmpty() || times.size() > MAX_PROPOSALS) {
            throw new BusinessRuleException("Propón entre 1 y " + MAX_PROPOSALS + " horas.");
        }
        String note = note(message);
        LocalDateTime now = CenterClock.now(clock, center);
        int duration = duration(appointment);
        AgendaSnapshot agenda = availability.snapshot(center, times.getFirst(), times.getLast().plusDays(1));
        User worker = workerOfCenter(centerId, appointment.getWorker() != null ? appointment.getWorker().getId()
                : defaultWorker(centerId, appointment, agenda,
                times.stream().map(time -> new AgendaSnapshot.Request(time, duration, null, appointment.getId(), true)).toList(),
                proposerId));
        OpeningHours hours = openingHours.forCenter(centerId);
        for (LocalDateTime time : times) {
            if (!time.isAfter(now)) {
                throw new BusinessRuleException("Las horas propuestas tienen que ser futuras.");
            }
            if (!hours.fits(time, duration)) {
                throw new BusinessRuleException("La hora " + label(time) + " queda fuera del horario de reservas.");
            }
            String problem = agenda.problem(new AgendaSnapshot.Request(time, duration, worker.getId(), appointment.getId(), true)).orElse(null);
            if (problem != null) {
                throw new BusinessRuleException(label(time) + ": " + problem);
            }
        }
        LocalDateTime expires = earliest(now.plusHours(proposalHours), times.getFirst().minusHours(2));
        if (!expires.isAfter(now)) {
            throw new BusinessRuleException("Propón horas con más margen: el cliente necesita tiempo para responder.");
        }

        appointment.getProposals().clear();
        times.forEach(time -> appointment.getProposals().add(
                AppointmentProposal.builder().appointment(appointment).dateTime(time).build()));
        recordResponseTime(appointment);
        appointment.setWorker(worker);
        appointment.setStatus(AppointmentStatus.PROPOSED);
        appointment.setProposalExpiresAt(expires);
        appointment.setWorkerMessage(note);
        appointment.recordChange(AppointmentChange.PROPOSED, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.PROPOSED);
    }

    /** El centro retira su propuesta: la solicitud vuelve a estar pendiente a la hora que pidió el cliente. */
    @Transactional
    public void withdrawProposal(Long centerId, Long appointmentId) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        if (appointment.getStatus() != AppointmentStatus.PROPOSED) {
            throw new BusinessRuleException("Esta cita no tiene ninguna propuesta abierta.");
        }
        appointment.setStatus(AppointmentStatus.PENDING);
        awaitResponse(appointment, center, CenterClock.now(clock, center));
        clearProposal(appointment);
        appointment.recordChange(AppointmentChange.PROPOSAL_WITHDRAWN, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.PROPOSAL_WITHDRAWN);
    }

    /* =====================================================================
       Centro: organizar la agenda
       ===================================================================== */

    /** El trabajador apunta una cita (acordada por teléfono, en el mostrador...): nace confirmada. */
    @Transactional
    public Appointment createByWorker(Long centerId, Long creatorId, WorkerAppointmentForm form) {
        Center center = lockCenter(centerId);
        LocalDateTime now = CenterClock.now(clock, center);
        if (form.treatmentId() == null) {
            throw new BusinessRuleException("Elige un tratamiento.");
        }
        Treatment treatment = treatmentRepository.findByIdAndCenterId(form.treatmentId(), centerId)
                .orElseThrow(() -> new ResourceNotFoundException("Ese tratamiento no es de tu centro."));
        if (treatment.isHidden()) {
            throw new BusinessRuleException("Ese tratamiento está oculto en la carta. Vuelve a mostrarlo para darle cita.");
        }
        LocalDateTime start = parse(form.dateTime());
        String note = note(form.message());
        User worker = workerOfCenter(centerId, form.workerId() != null ? form.workerId() : creatorId);
        checkSchedule(center, now, start, treatment.getDuration(), worker.getId(), null, form.outsideHoursAllowed());
        User client = clientFor(centerId, creatorId, form);

        Appointment appointment = Appointment.builder()
                .dateTime(start)
                .treatment(treatment)
                .center(center)
                .client(client)
                .worker(worker)
                .price(treatment.priceOn(now.toLocalDate()))
                .status(AppointmentStatus.CONFIRMED)
                .workerMessage(note)
                .createdAt(LocalDateTime.now(clock))
                .build();
        appointment.recordChange(AppointmentChange.CREATED_BY_CENTER, LocalDateTime.now(clock));
        Appointment saved = save(appointment, AppointmentChange.CREATED_BY_CENTER);
        releaseTakenProposals(center, saved);
        return saved;
    }

    /**
     * Cambia la hora (y, si se indica, el profesional) de una cita confirmada que aún no ha empezado.
     * Sigue confirmada; el cliente ve la hora anterior y recibe un aviso.
     */
    @Transactional
    public Appointment reschedule(Long centerId, Long appointmentId, String dateTime, Long workerId, boolean allowOutsideHours) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        LocalDateTime now = CenterClock.now(clock, center);
        if (appointment.getStatus() != AppointmentStatus.CONFIRMED || !appointment.getDateTime().isAfter(now)) {
            throw new BusinessRuleException("Solo se pueden mover citas confirmadas que aún no han empezado.");
        }
        LocalDateTime start = parse(dateTime);
        User worker = workerId != null ? workerOfCenter(centerId, workerId) : appointment.getWorker();
        Long workerToCheck = worker != null ? worker.getId() : null;
        checkSchedule(center, now, start, duration(appointment), workerToCheck, appointment.getId(), allowOutsideHours);

        boolean timeChanged = !start.equals(appointment.getDateTime());
        boolean workerChanged = !Objects.equals(workerToCheck, appointment.getWorker() != null ? appointment.getWorker().getId() : null);
        if (!timeChanged && !workerChanged) {
            return appointment;
        }
        if (timeChanged) {
            appointment.setPreviousDateTime(appointment.getDateTime());
            appointment.setDateTime(start);
            appointment.forgetReminder();
        }
        appointment.setWorker(worker);
        appointment.recordChange(AppointmentChange.RESCHEDULED, LocalDateTime.now(clock));
        Appointment saved = save(appointment, AppointmentChange.RESCHEDULED);
        releaseTakenProposals(center, saved);
        return saved;
    }

    /** El centro anula una cita confirmada que aún no ha empezado (el cliente recibe un aviso). */
    @Transactional
    public void cancelByCenter(Long centerId, Long appointmentId, String message) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        LocalDateTime now = CenterClock.now(clock, center);
        if (appointment.getStatus() != AppointmentStatus.CONFIRMED || !appointment.getDateTime().isAfter(now)) {
            throw new BusinessRuleException("Solo se pueden anular citas confirmadas que aún no han empezado.");
        }
        String note = note(message);
        appointment.setStatus(AppointmentStatus.CANCELLED);
        if (note != null) {
            appointment.setWorkerMessage(note);
        }
        appointment.recordChange(AppointmentChange.CANCELLED_BY_CENTER, LocalDateTime.now(clock));
        save(appointment, AppointmentChange.CANCELLED_BY_CENTER);
    }

    /**
     * El cliente no vino: la cita confirmada que ya ha empezado pasa a «No se presentó». Pierde los puntos que
     * hubiera sumado y no avisa a nadie (el cliente lo ve en su historial).
     */
    @Transactional
    public void markNoShow(Long centerId, Long appointmentId) {
        Center center = lockCenter(centerId);
        Appointment appointment = findInCenter(centerId, appointmentId);
        LocalDateTime now = CenterClock.now(clock, center);
        AppointmentStatus status = appointment.getStatus();
        if ((status != AppointmentStatus.CONFIRMED && status != AppointmentStatus.COMPLETED)
                || appointment.getDateTime().isAfter(now)) {
            throw new BusinessRuleException("Solo se puede marcar «No se presentó» en una cita confirmada que ya ha empezado.");
        }
        appointment.setStatus(AppointmentStatus.NO_SHOW);
        appointmentRepository.save(appointment);
        loyaltyService.revokeAppointment(appointment.getId());
    }

    /** Se marcó por error: la cita vuelve a contar como hecha (y sus puntos se apuntan de nuevo al consultarlos). */
    @Transactional
    public void undoNoShow(Long centerId, Long appointmentId) {
        Appointment appointment = findInCenter(centerId, appointmentId);
        if (appointment.getStatus() != AppointmentStatus.NO_SHOW) {
            throw new BusinessRuleException("Esta cita no está marcada como «No se presentó».");
        }
        appointment.setStatus(AppointmentStatus.CONFIRMED);
        appointmentRepository.save(appointment);
    }

    /* =====================================================================
       Bloqueos de agenda
       ===================================================================== */

    /**
     * Qué les pasaría a las solicitudes sin responder y a las horas propuestas al bloquear [start, end)
     * ({@code workerId} nulo = cierre de todo el centro): cuántas se rechazarían y cuántas propuestas
     * perderían alguna hora pero seguirían abiertas.
     */
    public record BlockImpact(List<Appointment> rejected, List<Appointment> trimmed) {
        public boolean isEmpty() {
            return rejected.isEmpty() && trimmed.isEmpty();
        }
    }

    @Transactional(readOnly = true)
    public BlockImpact blockImpact(Long centerId, Long workerId, LocalDateTime start, LocalDateTime end) {
        List<Appointment> rejected = new ArrayList<>();
        List<Appointment> trimmed = new ArrayList<>();
        for (Appointment app : appointmentRepository.findByCenterIdAndStatusIn(centerId,
                List.of(AppointmentStatus.PENDING, AppointmentStatus.PROPOSED))) {
            if (workerId != null && (app.getWorker() == null || !app.getWorker().getId().equals(workerId))) {
                continue;
            }
            if (app.getStatus() == AppointmentStatus.PENDING) {
                // Las que ya han pasado se quedan como estén: con plazo, el programador ya las rechazó (o lo hará) y avisó
                // a la clienta; las de antes de V48 sin plazo se quedan como «Sin respuesta»
                if (app.overlaps(start, end) && app.getDateTime().isAfter(CenterClock.now(clock, app.getCenter()))) {
                    rejected.add(app);
                }
                continue;
            }
            long inside = app.getProposals().stream().filter(p -> proposalOverlaps(app, p, start, end)).count();
            if (inside > 0 && inside == app.getProposals().size()) {
                rejected.add(app);
            } else if (inside > 0) {
                trimmed.add(app);
            }
        }
        return new BlockImpact(rejected, trimmed);
    }

    /**
     * Tras bloquear [start, end): rechaza las solicitudes que caen dentro (el cliente recibe el aviso con
     * {@code message}) y quita de las propuestas las horas bloqueadas; si no le queda ninguna, también se rechaza.
     */
    @Transactional
    public void releaseForBlock(Long centerId, Long workerId, LocalDateTime start, LocalDateTime end, String message) {
        BlockImpact impact = blockImpact(centerId, workerId, start, end);
        for (Appointment app : impact.rejected()) {
            app.setStatus(AppointmentStatus.REJECTED);
            app.setWorkerMessage(note(message));
            clearProposal(app);
            app.recordChange(AppointmentChange.REJECTED, LocalDateTime.now(clock));
            save(app, AppointmentChange.REJECTED);
        }
        for (Appointment app : impact.trimmed()) {
            app.getProposals().removeIf(p -> proposalOverlaps(app, p, start, end));
            appointmentRepository.save(app);
        }
    }

    /**
     * Qué pasa con las citas por venir si el horario pasa a ser {@code hours} ({@code workerId} nulo = el del centro;
     * si no, el de ese profesional, y solo cuentan sus citas). {@code confirmed}: confirmadas que quedan fuera (no se
     * tocan: el centro decide si las mueve); {@code rejected}: solicitudes que se rechazarían y propuestas que se
     * quedarían sin ninguna hora; {@code trimmed}: propuestas que pierden alguna hora. {@code lines} lo cuenta para
     * el aviso de la pantalla, en el mismo orden (por fecha).
     */
    public record HoursImpact(List<Appointment> confirmed, List<Appointment> rejected, List<Appointment> trimmed,
                              List<OutsideHoursLine> lines) {
        public boolean isEmpty() {
            return lines.isEmpty();
        }
    }

    /** Una cita que queda fuera del horario nuevo, ya en texto para el aviso. */
    public record OutsideHoursLine(String client, String when, String worker, String outcome, boolean confirmed)
            implements Serializable {
    }

    @Transactional(readOnly = true)
    public HoursImpact hoursImpact(Long centerId, Long workerId, OpeningHours hours) {
        return hoursImpact(centerId, workerId, hours, date -> true);
    }

    /**
     * Como {@link #hoursImpact(Long, Long, OpeningHours)}, pero solo con las citas (y horas propuestas) de los días que
     * cumplen {@code onDates}: al poner o quitar un horario especial solo cambian esas fechas, y una cita que ya
     * estaba fuera de horario otro día no tiene nada que ver.
     */
    @Transactional(readOnly = true)
    public HoursImpact hoursImpact(Long centerId, Long workerId, OpeningHours hours, Predicate<LocalDate> onDates) {
        Center center = centerRepository.findById(centerId)
                .orElseThrow(() -> new ResourceNotFoundException("Centro no encontrado."));
        LocalDateTime now = CenterClock.now(clock, center);
        List<Appointment> confirmed = new ArrayList<>();
        List<Appointment> rejected = new ArrayList<>();
        List<Appointment> trimmed = new ArrayList<>();
        List<OutsideHoursLine> lines = new ArrayList<>();
        List<Appointment> open = appointmentRepository.findByCenterIdAndStatusIn(centerId,
                List.of(AppointmentStatus.PENDING, AppointmentStatus.PROPOSED, AppointmentStatus.CONFIRMED)).stream()
                .sorted(Comparator.comparing(Appointment::getDateTime))
                .toList();
        for (Appointment app : open) {
            if (workerId != null && (app.getWorker() == null || !app.getWorker().getId().equals(workerId))) {
                continue;
            }
            AppointmentStatus status = app.getStatus();
            if (status == AppointmentStatus.PROPOSED) {
                List<LocalDateTime> outside = app.getProposals().stream()
                        .map(AppointmentProposal::getDateTime)
                        .filter(at -> at.isAfter(now) && onDates.test(at.toLocalDate()) && !fitsHours(hours, at, app.getDurationMinutes()))
                        .sorted()
                        .toList();
                if (outside.isEmpty()) {
                    continue;
                }
                boolean none = outside.size() == app.getProposals().size();
                (none ? rejected : trimmed).add(app);
                lines.add(line(app, outside.getFirst(), now, none ? "Propuesta: no le queda ninguna hora, se rechaza y se le avisa"
                        : "Propuesta: se quitan las horas que quedan fuera", false));
            } else if (app.getDateTime().isAfter(now) && onDates.test(app.getDateTime().toLocalDate())
                    && !fitsHours(hours, app.getDateTime(), app.getDurationMinutes())) {
                if (status == AppointmentStatus.CONFIRMED) {
                    confirmed.add(app);
                    lines.add(line(app, app.getDateTime(), now, "Confirmada: sigue en la agenda, muévela o llama a la clienta", true));
                } else {
                    rejected.add(app);
                    lines.add(line(app, app.getDateTime(), now, "Solicitud: se rechaza y se le avisa", false));
                }
            }
        }
        return new HoursImpact(confirmed, rejected, trimmed, lines);
    }

    /**
     * Tras cambiar el horario: rechaza las solicitudes que quedan fuera (el cliente recibe el aviso con
     * {@code message}) y quita de las propuestas las horas que quedan fuera; si no le queda ninguna, también se
     * rechaza. Las confirmadas no se tocan.
     */
    @Transactional
    public void releaseForHours(Long centerId, Long workerId, OpeningHours hours, String message) {
        releaseForHours(centerId, workerId, hours, message, date -> true);
    }

    /** Como {@link #releaseForHours(Long, Long, OpeningHours, String)}, solo en los días que cumplen {@code onDates}. */
    @Transactional
    public void releaseForHours(Long centerId, Long workerId, OpeningHours hours, String message, Predicate<LocalDate> onDates) {
        HoursImpact impact = hoursImpact(centerId, workerId, hours, onDates);
        for (Appointment app : impact.rejected()) {
            app.setStatus(AppointmentStatus.REJECTED);
            app.setWorkerMessage(note(message));
            clearProposal(app);
            app.recordChange(AppointmentChange.REJECTED, LocalDateTime.now(clock));
            save(app, AppointmentChange.REJECTED);
        }
        for (Appointment app : impact.trimmed()) {
            app.getProposals().removeIf(p -> onDates.test(p.getDateTime().toLocalDate())
                    && !fitsHours(hours, p.getDateTime(), app.getDurationMinutes()));
            appointmentRepository.save(app);
        }
    }

    private static OutsideHoursLine line(Appointment app, LocalDateTime at, LocalDateTime now, String outcome, boolean confirmed) {
        return new OutsideHoursLine(app.getClient() != null ? app.getClient().getName() : "Cliente",
                FriendlyDates.dateTime(at, now.toLocalDate()),
                app.getWorker() != null ? app.getWorker().getName() : null, outcome, confirmed);
    }

    /** Si la cita cabe entera en el horario (sin exigir que empiece en punto o y media: la agenda deja otras horas). */
    private static boolean fitsHours(OpeningHours hours, LocalDateTime start, int durationMinutes) {
        return hours.covers(start, start.plusMinutes(durationMinutes));
    }

    private static boolean proposalOverlaps(Appointment app, AppointmentProposal proposal, LocalDateTime start, LocalDateTime end) {
        return start.isBefore(proposal.getDateTime().plusMinutes(app.getDurationMinutes())) && end.isAfter(proposal.getDateTime());
    }

    /* =====================================================================
       Tareas periódicas
       ===================================================================== */

    /** Anula las propuestas que han caducado sin respuesta del cliente. Devuelve cuántas. */
    @Transactional
    public int expireProposals() {
        List<Appointment> expired = appointmentRepository.findByStatusAndProposalExpiresAtBefore(
                AppointmentStatus.PROPOSED, LocalDateTime.now(clock).plusDays(1)).stream()
                .filter(app -> isExpired(app, CenterClock.now(clock, app.getCenter())))
                .toList();
        for (Appointment appointment : expired) {
            appointment.setStatus(AppointmentStatus.CANCELLED);
            clearProposal(appointment);
            appointment.recordChange(AppointmentChange.PROPOSAL_EXPIRED, LocalDateTime.now(clock));
            save(appointment, AppointmentChange.PROPOSAL_EXPIRED);
        }
        return expired.size();
    }

    /**
     * Centros con alguna solicitud que ya no se puede aceptar ({@link Appointment#getResponseFinalAt()}, hora de cada
     * centro). El programador rechaza después las de cada uno con {@link #expireRequests(Long)}, cada centro en su propia
     * transacción.
     */
    @Transactional(readOnly = true)
    public List<Long> centersWithExpiredRequests() {
        // Un día de margen al buscar: cada centro guarda sus horas en su zona horaria
        return appointmentRepository.findByStatusAndResponseDueAtBefore(AppointmentStatus.PENDING,
                        LocalDateTime.now(clock).plusDays(1)).stream()
                .filter(app -> isPastFinalAnswer(app, CenterClock.now(clock, app.getCenter())))
                .map(app -> app.getCenter().getId())
                .distinct()
                .toList();
    }

    /**
     * Rechaza las solicitudes del centro que nadie ha contestado y ya no se pueden aceptar: {@value #RESPONSE_MARGIN_HOURS} h
     * antes de la cita ({@link Appointment#getResponseFinalAt()}). Al pasar su plazo ({@code responseDueAt}) solo se avisa
     * (AppointmentMailService.sendOverdueNotices): así una cita que el centro aún podía coger no se pierde por un rato sin
     * mirar el móvil. Quedan rechazadas con {@link #REQUEST_EXPIRED_NOTE} y la clienta recibe un correo para que pida otra
     * hora. Con el centro bloqueado, como todo cambio de cita: si alguien del equipo la acepta a la vez, uno espera al otro
     * y no se pisan. Devuelve cuántas.
     */
    @Transactional
    public int expireRequests(Long centerId) {
        Center center = lockCenter(centerId);
        LocalDateTime now = CenterClock.now(clock, center);
        List<Appointment> expired = appointmentRepository.findByCenterIdAndStatus(centerId, AppointmentStatus.PENDING).stream()
                .filter(app -> isPastFinalAnswer(app, now))
                .toList();
        for (Appointment appointment : expired) {
            // Cuenta como lo que más tardó el centro: todo lo que esperó (ResponseTimeService sube el plazo siguiente)
            recordResponseTime(appointment);
            appointment.setStatus(AppointmentStatus.REJECTED);
            appointment.setWorkerMessage(REQUEST_EXPIRED_NOTE);
            appointment.recordChange(AppointmentChange.REQUEST_EXPIRED, LocalDateTime.now(clock));
            save(appointment, AppointmentChange.REQUEST_EXPIRED);
        }
        return expired.size();
    }

    /**
     * Hasta cuándo puede el centro contestar una solicitud pedida en {@code requestedAt} para las {@code start} (hora del
     * centro): {@code hours} horas, pero nunca más tarde de {@value #RESPONSE_MARGIN_HOURS} h antes de la cita, para que
     * a la clienta le dé tiempo a buscar otra hora. Si al pedirla ya faltaban menos de {@value #RESPONSE_MARGIN_HOURS} h
     * (centros sin antelación mínima o con 1 h), vence a la hora de la cita: hasta entonces el centro aún puede aceptarla.
     */
    public static LocalDateTime responseDeadline(LocalDateTime requestedAt, LocalDateTime start, int hours) {
        LocalDateTime latest = start.minusHours(RESPONSE_MARGIN_HOURS);
        if (!latest.isAfter(requestedAt)) {
            return start;
        }
        return earliest(requestedAt.plusHours(hours), latest);
    }

    /** Horas que tiene el centro para contestar una solicitud que se pide ahora (automático o elegido a mano). */
    public int responseHours(Center center) {
        return responseTimes.hoursFor(center);
    }

    /** «Ahora» en la hora del centro, al minuto: el selector de la reserva lo usa en vez de la hora del navegador. */
    public LocalDateTime centerNow(Center center) {
        return CenterClock.now(clock, center).truncatedTo(ChronoUnit.MINUTES);
    }

    /** Mensaje cuando una hora no respeta la antelación mínima del centro. */
    public static String minNoticeMessage(int hours) {
        return "Este centro acepta reservas con al menos " + hours + " h de antelación. Elige una hora más adelante.";
    }

    /* =====================================================================
       Ayudas
       ===================================================================== */

    /**
     * Comprueba día, horario y hueco de una cita que coloca el trabajador. Fuera del horario de reservas
     * solo se permite si lo confirma ({@code allowOutsideHours}); las horas propuestas a otros clientes no
     * frenan al trabajador (la propuesta pierde esa opción después).
     */
    private void checkSchedule(Center center, LocalDateTime now, LocalDateTime start, int duration,
                               Long workerId, Long ignoredAppointmentId, boolean allowOutsideHours) {
        if (!start.isAfter(now)) {
            throw new BusinessRuleException("No se pueden poner citas en una hora que ya ha pasado.");
        }
        if (!allowOutsideHours && !openingHours.forCenter(center.getId()).fits(start, duration)) {
            throw new OutsideOpeningHoursException();
        }
        AgendaSnapshot agenda = availability.snapshot(center, start, start.plusDays(1));
        // Fuera del horario propio del profesional, igual: se pregunta y, si lo confirma, se pone
        if (workerId != null && agenda.offDuty(workerId, start, start.plusMinutes(duration))) {
            if (!allowOutsideHours) {
                String name = userRepository.findById(workerId).map(User::getName).orElse("Ese profesional");
                throw new OutsideOpeningHoursException(name + " no trabaja a esa hora según su horario.");
            }
            agenda = agenda.ignoringWorkerHours();
        }
        ensureFits(agenda, new AgendaSnapshot.Request(start, duration, workerId, ignoredAppointmentId, false));
    }

    /**
     * Tras ocupar un hueco, las propuestas abiertas de otros clientes que ya no caben pierden esa hora;
     * si no les queda ninguna, la solicitud vuelve a estar pendiente.
     */
    private void releaseTakenProposals(Center center, Appointment taken) {
        List<Appointment> proposed = appointmentRepository.findByCenterIdAndStatus(center.getId(), AppointmentStatus.PROPOSED);
        if (proposed.isEmpty()) {
            return;
        }
        AgendaSnapshot agenda = availability.snapshot(center, taken.getDateTime().minusDays(1), taken.getDateTime().plusDays(1));
        for (Appointment other : proposed) {
            if (other.getId().equals(taken.getId())) {
                continue;
            }
            Long workerId = other.getWorker() != null ? other.getWorker().getId() : null;
            boolean removed = other.getProposals().removeIf(p -> p.getDateTime().toLocalDate().equals(taken.getDateTime().toLocalDate())
                    && !agenda.fits(new AgendaSnapshot.Request(p.getDateTime(), duration(other), workerId, other.getId(), false)));
            if (removed && other.getProposals().isEmpty()) {
                other.setStatus(AppointmentStatus.PENDING);
                other.setProposalExpiresAt(null);
                awaitResponse(other, center, CenterClock.now(clock, center));
                other.recordChange(AppointmentChange.PROPOSAL_WITHDRAWN, LocalDateTime.now(clock));
                save(other, AppointmentChange.PROPOSAL_WITHDRAWN);
            } else if (removed) {
                appointmentRepository.save(other);
            }
        }
    }

    private User clientFor(Long centerId, Long creatorId, WorkerAppointmentForm form) {
        if (form.clientId() != null) {
            return clientCardService.requireClientOfCenter(centerId, form.clientId());
        }
        if (FormText.isBlank(form.newClientName()) || FormText.isBlank(form.newClientPhone())) {
            throw new BusinessRuleException("Elige un cliente de tu cartera o escribe el nombre y el teléfono del cliente nuevo.");
        }
        var created = clientCardService.createClientManually(centerId,
                new NewClientForm(form.newClientName(), form.newClientPhone(), form.newClientEmail(), null), creatorId);
        return userRepository.findById(created.clientId()).orElseThrow();
    }

    /**
     * Quién puede atender la cita del cliente: el profesional que ha elegido o, con «Cualquiera», el más libre de
     * los que hacen el tratamiento. Si el cliente ha elegido a alguien o el tratamiento no lo hace todo el equipo,
     * tiene que quedar uno libre; si no, puede ser nulo (la solicitud espera a que el centro la organice).
     */
    private User freeCandidate(AgendaSnapshot agenda, AgendaSnapshot.Request slot, Treatment treatment, Long workerId) {
        Long centerId = treatment.getCenter().getId();
        List<User> team = userRepository.findByCenterIdAndRole(centerId, Role.WORKER);
        List<User> candidates;
        if (workerId != null) {
            User chosen = team.stream().filter(w -> w.getId().equals(workerId)).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("Ese profesional ya no está en el centro. Elige otro."));
            if (!treatment.doneBy(team).contains(chosen)) {
                throw new BusinessRuleException(chosen.getName() + " no hace " + treatment.getName() + ". Elige otro profesional.");
            }
            candidates = List.of(chosen);
        } else {
            candidates = treatment.doneBy(team);
        }
        User free = agenda.freeWorker(slot, candidates).orElse(null);
        if (free == null && (workerId != null || candidates.size() < team.size())) {
            String chosenName = workerId != null ? candidates.getFirst().getName() : null;
            throw new SlotUnavailableException(workerId == null
                    ? "No hay ningún profesional libre a esa hora para este servicio."
                    : agenda.offDuty(workerId, slot.start(), slot.end())
                    ? chosenName + " no trabaja a esa hora. Elige otra hora u otro profesional."
                    : chosenName + " no está libre a esa hora. Elige otra hora u otro profesional.");
        }
        return free;
    }

    /**
     * Quién atiende una solicitud sin profesional cuando el centro la acepta o propone horas sin elegir a nadie: quien
     * lo hace ({@code actingWorkerId}) si hace ese tratamiento y está libre en todas las horas; si no, el primero de los
     * que lo hacen que esté libre (el más desocupado); y si nadie lo está, quien lo hace o el primero que lo hace, para
     * que la comprobación de después diga por qué no cabe. Antes era siempre quien aceptaba, aunque no lo hiciera.
     */
    private Long defaultWorker(Long centerId, Appointment appointment, AgendaSnapshot agenda,
                               List<AgendaSnapshot.Request> slots, Long actingWorkerId) {
        List<User> doers = appointment.getTreatment().doneBy(userRepository.findByCenterIdAndRole(centerId, Role.WORKER));
        if (doers.isEmpty()) {
            return actingWorkerId;
        }
        Predicate<User> freeAtAll = w -> slots.stream().allMatch(slot -> agenda.freeWorker(slot, List.of(w)).isPresent());
        Optional<User> acting = doers.stream().filter(w -> w.getId().equals(actingWorkerId)).findFirst();
        if (acting.isPresent() && freeAtAll.test(acting.get())) {
            return actingWorkerId;
        }
        return agenda.freeWorker(slots.getFirst(), doers.stream().filter(freeAtAll).toList())
                .map(User::getId)
                .orElse(acting.map(User::getId).orElse(doers.getFirst().getId()));
    }

    private User workerOfCenter(Long centerId, Long workerId) {
        if (workerId == null) {
            throw new BusinessRuleException("Elige el profesional que atenderá la cita.");
        }
        return userRepository.findByIdAndCenterIdAndRole(workerId, centerId, Role.WORKER)
                .orElseThrow(() -> new ResourceNotFoundException("Ese profesional no es de tu centro."));
    }

    /**
     * Una solicitud cuya hora ya pasó sin respuesta no se acepta ni se le proponen horas (en la agenda sale como
     * «Sin respuesta»): si el cliente sigue interesado, se le pone una cita nueva.
     */
    private void ensureNotPast(Appointment appointment, Center center) {
        if (!appointment.getDateTime().isAfter(CenterClock.now(clock, center))) {
            throw new BusinessRuleException("La hora de esta solicitud ya ha pasado y no se puede aceptar. "
                    + "Si el cliente sigue interesado, ponle una cita nueva.");
        }
    }

    /**
     * Antelación mínima del centro para pedir o cambiar una cita desde la web ({@link Center#getMinNoticeHours()}). El
     * equipo no la tiene: pone y mueve citas desde la agenda cuando quiera.
     */
    private static void ensureMinNotice(Center center, LocalDateTime start, LocalDateTime now) {
        int hours = center.getMinNoticeHours();
        if (hours > 0 && start.isBefore(now.plusHours(hours))) {
            throw new BusinessRuleException(minNoticeMessage(hours));
        }
    }

    /**
     * La solicitud empieza (o vuelve a empezar) a esperar respuesta del centro en {@code now} (hora del centro): plazo
     * nuevo y sin el aviso de «vence pronto» enviado.
     */
    private void awaitResponse(Appointment appointment, Center center, LocalDateTime now) {
        appointment.setResponseDueAt(responseDeadline(now, appointment.getDateTime(), responseTimes.hoursFor(center)));
        appointment.setResponseReminderSentAt(null);
        appointment.setOverdueNoticeSentAt(null);
        appointment.setAwaitingSince(LocalDateTime.now(clock));
    }

    /**
     * El centro contesta una solicitud que esperaba respuesta (la acepta, la rechaza o propone otra hora) o vence sin
     * respuesta: se apunta cuánto tardó, para calcular el plazo automático (ResponseTimeService). Las propuestas que
     * contesta la clienta y las solicitudes de antes de V50 (sin {@code awaitingSince}) no cuentan.
     */
    private void recordResponseTime(Appointment appointment) {
        if (appointment.getStatus() == AppointmentStatus.PENDING && appointment.getAwaitingSince() != null) {
            long minutes = ChronoUnit.MINUTES.between(appointment.getAwaitingSince(), LocalDateTime.now(clock));
            appointment.setResponseMinutes((int) Math.max(0, minutes));
        }
        appointment.setAwaitingSince(null);
    }

    private static boolean isPastFinalAnswer(Appointment appointment, LocalDateTime now) {
        return appointment.getResponseFinalAt() != null && !appointment.getResponseFinalAt().isAfter(now);
    }

    private static void ensureFits(AgendaSnapshot agenda, AgendaSnapshot.Request request) {
        agenda.problem(request).ifPresent(problem -> {
            throw new SlotUnavailableException(problem);
        });
    }

    /** Los cambios se anotan con la hora del servidor (la misma con la que se compara la campana de avisos). */
    private Appointment save(Appointment appointment, AppointmentChange change) {
        Appointment saved = appointmentRepository.save(appointment);
        events.publishEvent(new AppointmentChangedEvent(saved.getId(), change));
        return saved;
    }

    /** La nota del centro al cliente, sin espacios de sobra (nula si está vacía); falla si pasa de {@link #MAX_MESSAGE}. */
    private static String note(String message) {
        String note = FormText.trimToNull(message);
        if (note != null && note.length() > MAX_MESSAGE) {
            throw new BusinessRuleException("La nota para el cliente no puede pasar de " + MAX_MESSAGE + " caracteres.");
        }
        return note;
    }

    private static void clearProposal(Appointment appointment) {
        appointment.getProposals().clear();
        appointment.setProposalExpiresAt(null);
    }

    private static boolean isExpired(Appointment appointment, LocalDateTime now) {
        return appointment.getProposalExpiresAt() != null && !appointment.getProposalExpiresAt().isAfter(now);
    }

    private static int duration(Appointment appointment) {
        return appointment.getDurationMinutes();
    }

    private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? a : b;
    }

    private static String label(LocalDateTime time) {
        return time.format(DateTimeFormatter.ofPattern("dd/MM HH:mm"));
    }

    static LocalDateTime parse(String value) {
        if (value == null) {
            throw new BusinessRuleException("Selecciona un día y una hora válidos.");
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException e) {
            throw new BusinessRuleException("Selecciona un día y una hora válidos.");
        }
    }

    private Center lockCenter(Long centerId) {
        return centerRepository.findByIdForUpdate(centerId)
                .orElseThrow(() -> new ResourceNotFoundException("Centro no encontrado."));
    }

    private Appointment findInCenter(Long centerId, Long appointmentId) {
        return appointmentRepository.findByIdAndCenterId(appointmentId, centerId)
                .orElseThrow(() -> new ResourceNotFoundException("La cita no existe en tu centro."));
    }

    /**
     * Una clienta pide cita como mucho hasta el final del {@code maxMonthsAhead}-ésimo mes siguiente: lo mismo que deja
     * elegir el calendario de la reserva (booking-picker.js). El equipo sí puede poner citas más lejos desde la agenda.
     */
    private void ensureWithinBookingWindow(LocalDateTime start, LocalDateTime now) {
        LocalDate limit = now.toLocalDate().withDayOfMonth(1).plusMonths(maxMonthsAhead + 1L);
        if (!start.toLocalDate().isBefore(limit)) {
            throw new BusinessRuleException("Se puede pedir cita con hasta " + maxMonthsAhead
                    + " meses de antelación. Elige una fecha más cercana.");
        }
    }

    /**
     * Bloquea el centro de una cita de la clienta antes de leerla. Todos los cambios de cita bloquean el centro: así, si
     * la clienta anula mientras el centro acepta, uno espera al otro y lee la cita ya cambiada, en vez de pisarla.
     * Por eso se pide solo el id del centro: la cita se lee después, ya con el bloqueo.
     */
    private Center lockCenterOfClientAppointment(Long clientId, Long appointmentId) {
        Long centerId = appointmentRepository.findCenterIdByIdAndClientId(appointmentId, clientId)
                .orElseThrow(() -> new ResourceNotFoundException("La cita no existe."));
        return lockCenter(centerId);
    }

    private Appointment findForClient(Long clientId, Long appointmentId) {
        return appointmentRepository.findByIdAndClientId(appointmentId, clientId)
                .orElseThrow(() -> new ResourceNotFoundException("La cita no existe."));
    }

    /** El hueco está ocupado (409 en las llamadas fetch de la agenda). */
    public static class SlotUnavailableException extends BusinessRuleException {
        @Serial
        private static final long serialVersionUID = 1L;

        public SlotUnavailableException(String message) {
            super(message);
        }
    }

    /** La hora queda fuera del horario de reservas: la agenda pregunta si se quiere guardar igualmente. */
    public static class OutsideOpeningHoursException extends BusinessRuleException {
        @Serial
        private static final long serialVersionUID = 1L;

        public OutsideOpeningHoursException() {
            this("La cita queda fuera del horario de reservas del centro.");
        }

        public OutsideOpeningHoursException(String message) {
            super(message);
        }
    }
}
