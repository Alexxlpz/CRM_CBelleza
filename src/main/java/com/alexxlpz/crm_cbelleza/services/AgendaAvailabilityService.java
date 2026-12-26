package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.AgendaSnapshot;
import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.repositories.AgendaBlockRepository;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Carga la agenda de un centro ({@link AgendaSnapshot}) y calcula los huecos llenos para el selector del cliente y el
 * «Primer hueco» del buscador. Las dos cosas son públicas y se guardan un rato en {@link AgendaCache}.
 */
@Service
public class AgendaAvailabilityService {

    /** Días hacia delante que ve el selector de hora del cliente (booking-picker.js enseña 6 meses). */
    static final int BOOKING_HORIZON_DAYS = 215;

    /** Días hacia delante en los que se busca el «Primer hueco» del buscador. */
    static final int FIRST_SLOT_DAYS = 14;

    private final AppointmentRepository appointments;
    private final AgendaBlockRepository blocks;
    private final UserRepository users;
    private final CenterRepository centers;
    private final TreatmentRepository treatments;
    private final OpeningHoursService openingHours;
    private final WorkerHoursService workerHours;
    private final AgendaCache cache;
    private final Clock clock;

    public AgendaAvailabilityService(AppointmentRepository appointments,
                                     AgendaBlockRepository blocks,
                                     UserRepository users,
                                     CenterRepository centers,
                                     TreatmentRepository treatments,
                                     OpeningHoursService openingHours,
                                     WorkerHoursService workerHours,
                                     AgendaCache cache,
                                     Clock clock) {
        this.workerHours = workerHours;
        this.cache = cache;
        this.appointments = appointments;
        this.blocks = blocks;
        this.users = users;
        this.centers = centers;
        this.treatments = treatments;
        this.openingHours = openingHours;
        this.clock = clock;
    }

    /** Agenda del centro entre dos momentos (con un día de margen para citas que empiezan antes). */
    @Transactional(readOnly = true)
    public AgendaSnapshot snapshot(Center center, LocalDateTime from, LocalDateTime to) {
        LocalDateTime since = from.minusDays(1);
        return new AgendaSnapshot(
                center.getCabins() != null ? center.getCabins() : 1,
                users.findByCenterIdAndRole(center.getId(), Role.WORKER),
                appointments.findByCenterIdAndStatusAndDateTimeBetween(center.getId(), AppointmentStatus.CONFIRMED, since, to),
                appointments.findByCenterIdAndStatus(center.getId(), AppointmentStatus.PROPOSED),
                blocks.findByCenterIdAndEndsAtAfterAndStartsAtBeforeOrderByStartsAtAsc(center.getId(), since, to),
                workerHours.forCenter(center.getId()));
    }

    /**
     * Huecos del selector de hora del cliente en los que ya no cabe ninguna cita (ni cabina ni profesional libre, o ya
     * han pasado o no respetan la antelación mínima del centro) y días enteros cerrados por un bloqueo del centro.
     */
    @Transactional(readOnly = true)
    public Availability availability(Long centerId) {
        return availability(centerId, null, null, null, null);
    }

    /**
     * Igual, para un tratamiento y profesional concretos: un hueco también está lleno si no queda libre el profesional
     * elegido ({@code workerId}) o, con «Cualquiera», nadie de los que hacen el tratamiento. {@code changingAppointmentId}:
     * cita del cliente {@code clientId} que se está cambiando de hora, cuyo hueco cuenta como libre.
     * <p>
     * Lo que dice la agenda se guarda un rato ({@link AgendaCache}) por centro, tratamiento, profesional y cita que se
     * cambia (solo si es de quien pregunta); lo que ya ha pasado y la antelación mínima se miran en cada petición.
     */
    @Transactional(readOnly = true)
    public Availability availability(Long centerId, Long treatmentId, Long workerId, Long changingAppointmentId, Long clientId) {
        // Es público (/api/centers/{id}/availability): un centro en revisión no enseña su horario ni sus huecos,
        // igual que su ficha da 404
        Center center = centers.findById(centerId)
                .filter(Center::isPublished)
                .orElseThrow(() -> new ResourceNotFoundException("Centro no encontrado."));
        Long ignored = changingAppointmentId != null && clientId != null
                && appointments.findByIdAndClientId(changingAppointmentId, clientId)
                        .filter(app -> app.getCenter().getId().equals(centerId)).isPresent()
                ? changingAppointmentId : null;
        LocalDateTime now = CenterClock.now(clock, center);
        // Lo que ya ha pasado y lo que no respeta la antelación mínima del centro no se puede pedir (BookingService)
        LocalDateTime earliest = now.plusHours(center.getMinNoticeHours());
        LocalDate today = now.toLocalDate();
        AgendaDays agenda = cache.availability(centerId, new AvailabilityKey(centerId, treatmentId, workerId, ignored),
                (AgendaDays cached) -> cached.today().equals(today),
                () -> agendaDays(center, treatmentId, workerId, ignored, today));

        List<String> full = new ArrayList<>();
        int index = 0;
        int slot = agenda.hours().slotMinutes();
        for (LocalDate day = today; !day.isAfter(agenda.last()); day = day.plusDays(1)) {
            List<OpeningHours.Period> periods = agenda.hours().periodsOn(day);
            if (periods.isEmpty() || agenda.closed().contains(day)) {
                continue;
            }
            for (OpeningHours.Period period : periods) {
                LocalDateTime close = day.atTime(period.closes());
                for (LocalDateTime start = day.atTime(period.opens()); start.isBefore(close); start = start.plusMinutes(slot)) {
                    if (start.isBefore(earliest) || agenda.full().get(index)) {
                        full.add(start.toString());
                    }
                    index++;
                }
            }
        }
        return new Availability(agenda.hours(), full, agenda.closedDates(), now.truncatedTo(ChronoUnit.MINUTES),
                center.getMinNoticeHours());
    }

    /**
     * Lo que dice la agenda de los próximos {@value #BOOKING_HORIZON_DAYS} días, sin mirar la hora: días cerrados por un
     * bloqueo de todo el centro y, para cada franja de los demás días en orden, si no cabe nada (bit a 1).
     */
    private AgendaDays agendaDays(Center center, Long treatmentId, Long workerId, Long ignored, LocalDate today) {
        Long centerId = center.getId();
        List<User> team = users.findByCenterIdAndRole(centerId, Role.WORKER);
        Treatment treatment = treatmentId != null ? treatments.findByIdAndCenterId(treatmentId, centerId).orElse(null) : null;
        List<User> candidates = workerId != null
                ? team.stream().filter(w -> w.getId().equals(workerId) && (treatment == null || treatment.isDoneBy(workerId))).toList()
                : treatment != null ? treatment.doneBy(team) : team;
        boolean restricted = candidates.size() < team.size();
        LocalDate last = today.plusDays(BOOKING_HORIZON_DAYS);
        AgendaSnapshot agenda = snapshot(center, today.atStartOfDay(), last.plusDays(1).atStartOfDay());
        OpeningHours hours = openingHours.forCenter(centerId);
        int slot = hours.slotMinutes();

        BitSet full = new BitSet();
        List<String> closedDates = new ArrayList<>();
        int index = 0;
        for (LocalDate day = today; !day.isAfter(last); day = day.plusDays(1)) {
            List<OpeningHours.Period> periods = hours.periodsOn(day);
            if (periods.isEmpty()) {
                continue;
            }
            if (agenda.centerClosed(day.atTime(periods.getFirst().opens()), day.atTime(periods.getLast().closes()))) {
                closedDates.add(day.toString());
                continue;
            }
            for (OpeningHours.Period period : periods) {
                LocalDateTime close = day.atTime(period.closes());
                for (LocalDateTime start = day.atTime(period.opens()); start.isBefore(close); start = start.plusMinutes(slot)) {
                    AgendaSnapshot.Request request = new AgendaSnapshot.Request(start, slot, null, ignored, true);
                    if (!agenda.fits(request) || (restricted && agenda.freeWorker(request, candidates).isEmpty())) {
                        full.set(index);
                    }
                    index++;
                }
            }
        }
        return new AgendaDays(today, last, hours, List.copyOf(closedDates),
                Set.copyOf(closedDates.stream().map(LocalDate::parse).toList()), full);
    }

    /**
     * Primer hueco libre del centro de aquí a {@value #FIRST_SLOT_DAYS} días, del largo de un tramo del selector
     * (con cabina y alguien del equipo libre, y con la antelación mínima del centro): «Primer hueco: hoy a las 17:30» en
     * el buscador. Vacío si no hay.
     * <p>
     * Se guarda un rato ({@link AgendaCache}): mientras no cambie la agenda, el hueco guardado sigue siendo el primero
     * hasta que pase su hora (antes de él no había nada libre), así que solo se recalcula entonces o al cambiar el día.
     */
    @Transactional(readOnly = true)
    public Optional<LocalDateTime> firstFreeSlot(Center center, OpeningHours hours) {
        LocalDateTime now = CenterClock.now(clock, center);
        LocalDateTime earliest = now.plusHours(center.getMinNoticeHours());
        // El horario que llega del buscador trae los días especiales de unas semanas desde hoy (en la hora del servidor)
        FirstSlotContext context = new FirstSlotContext(now.toLocalDate(), LocalDate.now(clock), center.getMinNoticeHours(),
                center.getTimeZone(), earliest);
        FirstSlot first = cache.firstSlot(center.getId(), center.getId(),
                (FirstSlot cached) -> cached.stillFirstAt(context),
                () -> new FirstSlot(context, computeFirstFreeSlot(center, hours, now.toLocalDate(), earliest)));
        return first.slot();
    }

    private Optional<LocalDateTime> computeFirstFreeSlot(Center center, OpeningHours hours, LocalDate today, LocalDateTime earliest) {
        LocalDate last = today.plusDays(FIRST_SLOT_DAYS);
        AgendaSnapshot agenda = snapshot(center, today.atStartOfDay(), last.plusDays(1).atStartOfDay());
        int slot = hours.slotMinutes();
        for (LocalDate day = today; !day.isAfter(last); day = day.plusDays(1)) {
            for (OpeningHours.Period period : hours.periodsOn(day)) {
                LocalDateTime close = day.atTime(period.closes());
                for (LocalDateTime start = day.atTime(period.opens()); start.isBefore(close); start = start.plusMinutes(slot)) {
                    if (!start.isBefore(earliest) && agenda.fits(new AgendaSnapshot.Request(start, slot, null, null, true))) {
                        return Optional.of(start);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** Clave de los huecos guardados: la cita que se cambia solo entra si ya se ha comprobado que es de quien pregunta. */
    private record AvailabilityKey(Long centerId, Long treatmentId, Long workerId, Long ignoredAppointmentId) {
    }

    /** Lo que dice la agenda desde {@code today} hasta {@code last}: días cerrados y franjas sin hueco (en orden). */
    private record AgendaDays(LocalDate today, LocalDate last, OpeningHours hours, List<String> closedDates,
                              Set<LocalDate> closed, BitSet full) {
    }

    /** Con qué se buscó el primer hueco: el día del centro y del servidor, la antelación, la zona y desde qué hora. */
    private record FirstSlotContext(LocalDate centerToday, LocalDate serverToday, int minNoticeHours, String timeZone,
                                    LocalDateTime earliest) {
    }

    private record FirstSlot(FirstSlotContext context, Optional<LocalDateTime> slot) {

        /**
         * Mismo día, antelación y zona y sin retroceder el reloj: si había hueco y aún no ha llegado su hora, sigue siendo
         * el primero; si no había ninguno, sigue sin haberlo (la búsqueda acaba el mismo día).
         */
        boolean stillFirstAt(FirstSlotContext now) {
            return context.centerToday().equals(now.centerToday()) && context.serverToday().equals(now.serverToday())
                    && context.minNoticeHours() == now.minNoticeHours() && context.timeZone().equals(now.timeZone())
                    && !now.earliest().isBefore(context.earliest())
                    && slot.map(first -> !first.isBefore(now.earliest())).orElse(true);
        }
    }

    /**
     * {@code now}: «ahora» en la hora del centro, al minuto; el selector de la reserva lo usa en vez de la hora del
     * navegador. {@code minNoticeHours}: antelación mínima del centro para reservar desde la web.
     */
    public record Availability(OpeningHours hours, List<String> occupied, List<String> closedDates, LocalDateTime now,
                               int minNoticeHours) {
    }
}
