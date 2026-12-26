package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.ClientVisitAnalyzer;
import com.alexxlpz.crm_cbelleza.dto.AppointmentCalendarDTO;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentMedia;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Consultas de citas (solo lectura). Los cambios de estado están en {@link BookingService}. */
@Service
@Transactional(readOnly = true)
public class AppointmentService {

    private static final List<AppointmentStatus> VISIT_STATUSES =
            List.of(AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);

    private final AppointmentRepository appointmentRepository;
    private final ClientVisitAnalyzer visitAnalyzer;
    private final AppointmentCalendarMapper calendarMapper;
    private final TreatmentSummaryService summaryService;
    private final AppointmentMediaService mediaService;
    private final ClientAllergyService allergyService;
    private final ClientCardService clientCards;
    private final Clock clock;

    public AppointmentService(AppointmentRepository appointmentRepository,
                              ClientVisitAnalyzer visitAnalyzer,
                              AppointmentCalendarMapper calendarMapper,
                              TreatmentSummaryService summaryService,
                              AppointmentMediaService mediaService,
                              ClientAllergyService allergyService,
                              ClientCardService clientCards,
                              Clock clock) {
        this.appointmentRepository = appointmentRepository;
        this.visitAnalyzer = visitAnalyzer;
        this.calendarMapper = calendarMapper;
        this.summaryService = summaryService;
        this.mediaService = mediaService;
        this.allergyService = allergyService;
        this.clientCards = clientCards;
        this.clock = clock;
    }

    /**
     * Citas del cliente para «Mis citas»: primero las próximas, de la más cercana a la más lejana, y después
     * las pasadas, de la más reciente a la más antigua. En las que tienen propuesta abierta se cargan ya las
     * horas propuestas (las pinta la vista).
     */
    public List<Appointment> getClientAppointments(Long clientId) {
        List<Appointment> appointments = appointmentRepository.findByClientIdOrderByDateTimeDesc(clientId);
        appointments.stream()
                .filter(app -> app.getStatus() == AppointmentStatus.PROPOSED)
                .forEach(app -> app.getProposals().size());
        // Cada cita, con la hora local de su centro (el cliente puede tener citas en centros de otra zona)
        List<Appointment> ordered = new ArrayList<>(appointments.stream()
                .filter(app -> !hasStarted(app))
                .sorted(Comparator.comparing(Appointment::getDateTime))
                .toList());
        appointments.stream()
                .filter(this::hasStarted)
                .forEach(ordered::add);
        return ordered;
    }

    /**
     * «Mis citas» en dos bloques: las próximas (solicitudes, propuestas y citas confirmadas que aún no han
     * empezado), de la más cercana a la más lejana, y el historial con todo lo demás, de la más reciente a la más antigua.
     */
    public ClientAppointments getClientAppointmentsSplit(Long clientId) {
        List<Appointment> upcoming = new ArrayList<>();
        List<Appointment> history = new ArrayList<>();
        for (Appointment app : getClientAppointments(clientId)) {
            AppointmentStatus status = app.getStatus();
            boolean pending = status.isOpen() || status == AppointmentStatus.CONFIRMED;
            (pending && app.getDateTime().isAfter(CenterClock.now(clock, app.getCenter())) ? upcoming : history).add(app);
        }
        return new ClientAppointments(upcoming, history);
    }

    /** Ya ha llegado su hora, en la hora local de su centro. */
    private boolean hasStarted(Appointment app) {
        return app.getDateTime().isBefore(CenterClock.now(clock, app.getCenter()));
    }

    /** Una cita del cliente, con tratamiento (y quién lo hace), centro y profesional. */
    public Appointment getClientAppointment(Long clientId, Long appointmentId) {
        Appointment appointment = appointmentRepository.findByIdAndClientId(appointmentId, clientId)
                .orElseThrow(() -> new com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException("La cita no existe."));
        appointment.getTreatment().getWorkerIds().size();
        return appointment;
    }

    /**
     * «Añadir al calendario» de «Mis citas»: su cita confirmada como archivo .ics. Una de otro cliente, o que ya no
     * está confirmada (anulada, aún por confirmar), no existe para él.
     */
    public CalendarInvites.CalendarFile clientCalendarFile(Long clientId, Long appointmentId, String siteUrl) {
        Appointment appointment = appointmentRepository.findByIdAndClientId(appointmentId, clientId)
                .filter(app -> app.getStatus() == AppointmentStatus.CONFIRMED)
                .orElseThrow(() -> new com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException("La cita no existe."));
        return new CalendarInvites.CalendarFile(CalendarInvites.fileName(appointment),
                CalendarInvites.ics(appointment, siteUrl, clock.instant()));
    }

    public record ClientAppointments(List<Appointment> upcoming, List<Appointment> history) {
        public boolean isEmpty() {
            return upcoming.isEmpty() && history.isEmpty();
        }

        /** Las mismas citas, con la que se acaba de pedir la primera de las próximas (si está entre ellas). */
        public ClientAppointments withFirst(Long appointmentId) {
            if (appointmentId == null || upcoming.stream().noneMatch(a -> appointmentId.equals(a.getId()))) {
                return this;
            }
            List<Appointment> reordered = new ArrayList<>(upcoming.size());
            upcoming.stream().filter(a -> appointmentId.equals(a.getId())).forEach(reordered::add);
            upcoming.stream().filter(a -> !appointmentId.equals(a.getId())).forEach(reordered::add);
            return new ClientAppointments(reordered, history);
        }
    }

    /**
     * La próxima cita del cliente para la tarjeta de arriba del buscador de centros (la misma que «Tu próxima cita» de
     * «Mis citas»), con el día dicho como se dice («Hoy», «Mañana», «vie 20 nov») y cuántas tiene por venir.
     */
    public Optional<NextAppointment> nextForClient(Long clientId) {
        List<Appointment> upcoming = getClientAppointmentsSplit(clientId).upcoming();
        if (upcoming.isEmpty()) {
            return Optional.empty();
        }
        Appointment next = upcoming.get(0);
        String day = FriendlyDates.day(next.getDateTime().toLocalDate(), CenterClock.now(clock, next.getCenter()).toLocalDate());
        return Optional.of(new NextAppointment(next, day, upcoming.size()));
    }

    /** @param dayLabel «Hoy», «Mañana» o «vie 20 nov»; {@code upcomingCount} = citas por venir (para «Mis citas (N)») */
    public record NextAppointment(Appointment appointment, String dayLabel, int upcomingCount) {
    }

    /** Fecha de cada cita como se dice («Hoy · 11:00», «Mañana, lun 16 nov · 09:00»), con el hoy de su centro. */
    public Map<Long, String> friendlyDates(List<Appointment> appointments) {
        Map<Long, String> labels = new HashMap<>();
        for (Appointment app : appointments) {
            labels.put(app.getId(), FriendlyDates.dateTime(app.getDateTime(),
                    CenterClock.now(clock, app.getCenter()).toLocalDate()));
        }
        return labels;
    }

    /** Una cita del centro en el formato de la agenda (respuesta de las acciones de la agenda). */
    public AppointmentCalendarDTO getCalendarAppointment(Long centerId, Long appointmentId) {
        Appointment appointment = appointmentRepository.findByIdAndCenterId(appointmentId, centerId)
                .orElseThrow(() -> new com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException("La cita no existe en tu centro."));
        Long clientId = appointment.getClient() != null ? appointment.getClient().getId() : null;
        List<Appointment> alerts = clientId == null ? List.of()
                : summaryService.alertsByClient(centerId).getOrDefault(clientId, List.of());
        int noShows = clientId == null ? 0
                : (int) appointmentRepository.countByCenterIdAndClientIdAndStatus(centerId, clientId, AppointmentStatus.NO_SHOW);
        AppointmentCalendarDTO dto = calendarMapper.toDto(appointment, summaryService.centerNow(centerId), alerts, noShows,
                mediaService.forAppointment(centerId, appointmentId));
        dto.setClientAllergies(allergyService.of(centerId, clientId));
        dto.setHealthConsentMissing(clientCards.isHealthConsentMissing(centerId, appointment.getClient()));
        return dto;
    }

    public long countClientAppointments(Long clientId) {
        return appointmentRepository.countByClientId(clientId);
    }

    /** Días que puede abarcar como mucho una petición de la agenda (unos cuatro meses). */
    public static final int MAX_CALENDAR_DAYS = 120;

    /** Días de la agenda que se cargan: del primero al último, los dos incluidos. */
    public record CalendarRange(LocalDate from, LocalDate to) {

        /** El mes del día dado con una semana de margen a cada lado (lo que pinta la vista de mes, y la de semana). */
        public static CalendarRange around(LocalDate day) {
            LocalDate first = day.withDayOfMonth(1);
            return new CalendarRange(first.minusDays(7), first.plusMonths(1).plusDays(6));
        }
    }

    /** La agenda alrededor de hoy (hora del centro). */
    public List<AppointmentCalendarDTO> getCalendarAppointments(Long centerId) {
        return getCalendarAppointments(centerId, calendarRangeAround(centerId, null));
    }

    /**
     * Lo que carga la agenda al abrirse: el mes del día {@code date} (AAAA-MM-DD, el de los enlaces de los avisos)
     * o, si no llega o está mal escrito, el de hoy en el centro.
     */
    public CalendarRange calendarRangeAround(Long centerId, String date) {
        if (date != null) {
            try {
                return CalendarRange.around(LocalDate.parse(date));
            } catch (DateTimeParseException ignored) {
                // Fecha mal escrita en la dirección: se abre en hoy, como sin fecha
            }
        }
        return CalendarRange.around(summaryService.centerNow(centerId).toLocalDate());
    }

    /**
     * Citas del centro entre dos días para la agenda. Solo se leen las de ese rango; lo que depende del historial
     * (si es la primera visita, cuántas veces no vino, avisos y alergias) se pide ya resumido para sus clientes.
     */
    public List<AppointmentCalendarDTO> getCalendarAppointments(Long centerId, CalendarRange range) {
        if (range.to().isBefore(range.from())) {
            throw new BusinessRuleException("El último día va antes que el primero.");
        }
        if (ChronoUnit.DAYS.between(range.from(), range.to()) >= MAX_CALENDAR_DAYS) {
            throw new BusinessRuleException("La agenda carga como mucho " + MAX_CALENDAR_DAYS + " días a la vez.");
        }
        LocalDateTime now = summaryService.centerNow(centerId);
        List<Appointment> appointments = appointmentRepository
                .findByCenterIdAndDateTimeGreaterThanEqualAndDateTimeLessThanOrderByDateTimeDesc(centerId,
                        range.from().atStartOfDay(), range.to().plusDays(1).atStartOfDay());
        Set<Long> clientIds = appointments.stream()
                .filter(app -> app.getClient() != null)
                .map(app -> app.getClient().getId())
                .collect(Collectors.toSet());
        Set<String> guestPhones = appointments.stream()
                .filter(app -> app.getClient() == null && app.getGuestPhone() != null && !app.getGuestPhone().isBlank())
                .map(Appointment::getGuestPhone)
                .collect(Collectors.toSet());

        Map<Long, Boolean> firstVisit = visitAnalyzer.firstVisitFlags(appointments,
                clientIds.isEmpty() ? Map.of() : toMap(appointmentRepository.firstDateByClient(centerId, clientIds,
                        ClientVisitAnalyzer.visitStatuses())),
                guestPhones.isEmpty() ? Map.of() : toMap(appointmentRepository.firstDateByGuestPhone(centerId, guestPhones,
                        ClientVisitAnalyzer.visitStatuses())));
        appointments.forEach(app -> app.setIsNewClient(firstVisit.get(app.getId())));
        Map<Long, Long> noShows = clientIds.isEmpty() ? Map.of()
                : toMap(appointmentRepository.countByClientAndStatus(centerId, clientIds, AppointmentStatus.NO_SHOW));
        Map<Long, List<Appointment>> alerts = summaryService.alertsByClient(centerId);
        Map<Long, List<AppointmentMedia>> media = mediaService.byAppointment(centerId,
                appointments.stream().map(Appointment::getId).toList());
        Map<Long, String> allergies = allergyService.byClient(centerId, clientIds);
        Set<Long> withConsent = clientCards.withHealthConsent(centerId, clientIds);
        return appointments.stream()
                .map(app -> {
                    if (app.getClient() == null) {
                        return calendarMapper.toDto(app, now, List.of(), 0, media.getOrDefault(app.getId(), List.of()));
                    }
                    Long clientId = app.getClient().getId();
                    AppointmentCalendarDTO dto = calendarMapper.toDto(app, now, alerts.getOrDefault(clientId, List.of()),
                            noShows.getOrDefault(clientId, 0L).intValue(), media.getOrDefault(app.getId(), List.of()));
                    dto.setClientAllergies(allergies.get(clientId));
                    dto.setHealthConsentMissing(app.getClient().hasAccount() && !withConsent.contains(clientId));
                    return dto;
                })
                .toList();
    }

    /** Filas [clave, valor] de una consulta agrupada, como mapa. */
    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> toMap(List<Object[]> rows) {
        Map<K, V> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put((K) row[0], (V) row[1]);
        }
        return map;
    }

    public List<Appointment> getClientAppointmentsInCenter(Long centerId, Long clientId) {
        return appointmentRepository.findByCenterIdAndClientIdOrderByDateTimeDesc(centerId, clientId);
    }

    public boolean hasVisitedCenter(Long centerId, Long clientId) {
        return appointmentRepository.existsByCenterIdAndClientIdAndStatusIn(centerId, clientId, VISIT_STATUSES);
    }
}
