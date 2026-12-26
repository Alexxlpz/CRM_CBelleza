package com.alexxlpz.crm_cbelleza.booking;

import com.alexxlpz.crm_cbelleza.entities.AgendaBlock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentProposal;
import com.alexxlpz.crm_cbelleza.entities.User;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Foto de la agenda de un centro en un rango de fechas: citas confirmadas, horas propuestas que siguen
 * abiertas, bloqueos y trabajadores. Responde si cabe una cita más en un intervalo:
 * <ul>
 *     <li>el centro no puede estar cerrado (bloqueo de todo el centro);</li>
 *     <li>el profesional elegido tiene que trabajar a esa hora (su horario, si tiene uno propio) y no puede tener
 *     otra cita ni un bloqueo;</li>
 *     <li>a la vez no puede haber más citas que cabinas ni que profesionales disponibles.</li>
 * </ul>
 * Las horas propuestas a un cliente reservan hueco frente a otras solicitudes y propuestas,
 * pero el trabajador puede ocuparlas al crear o mover citas (la propuesta pierde esa opción).
 * <p>
 * El selector de hora del cliente pregunta unas 5.000 veces por petición (siete meses de franjas): al crearla, las
 * citas y las horas propuestas se ordenan por hora de inicio (también las de cada profesional) y los bloqueos se
 * agrupan por profesional, así cada pregunta solo mira lo que puede pisar el intervalo en vez de recorrer la agenda
 * entera. Las respuestas son las mismas que recorriéndolo todo (lo comprueba {@code AgendaSnapshotIndexTest}).
 */
public final class AgendaSnapshot {

    private final int cabins;
    private final List<User> workers;
    /** Horario propio de los profesionales que lo tienen; los demás trabajan todo el horario del centro. */
    private final Map<Long, OpeningHours> workerHours;
    private final Index index;

    /** Hora propuesta a otra cita, ocupada mientras el cliente decide. */
    public record Hold(Long appointmentId, Long workerId, LocalDateTime start, LocalDateTime end) {
    }

    /** Qué se comprueba: intervalo, profesional (opcional), cita que se está moviendo y si cuentan las horas propuestas. */
    public record Request(LocalDateTime start, int durationMinutes, Long workerId, Long ignoredAppointmentId, boolean countHolds) {
        public LocalDateTime end() {
            return start.plusMinutes(durationMinutes);
        }
    }

    public AgendaSnapshot(int cabins, List<User> workers, List<Appointment> confirmed,
                          List<Appointment> proposed, List<AgendaBlock> blocks, Map<Long, OpeningHours> workerHours) {
        this.workerHours = workerHours;
        this.cabins = Math.max(1, cabins);
        this.workers = workers;
        List<Hold> holds = new ArrayList<>();
        for (Appointment app : proposed) {
            int duration = app.getDurationMinutes();
            Long workerId = app.getWorker() != null ? app.getWorker().getId() : null;
            for (AppointmentProposal proposal : app.getProposals()) {
                holds.add(new Hold(app.getId(), workerId, proposal.getDateTime(), proposal.getDateTime().plusMinutes(duration)));
            }
        }
        this.index = new Index(workers, confirmed, holds, blocks);
    }

    private AgendaSnapshot(AgendaSnapshot other, Map<Long, OpeningHours> workerHours) {
        this.cabins = other.cabins;
        this.workers = other.workers;
        this.index = other.index;
        this.workerHours = workerHours;
    }

    /** La misma agenda sin los horarios propios: el trabajador ha confirmado poner la cita fuera de horario. */
    public AgendaSnapshot ignoringWorkerHours() {
        return new AgendaSnapshot(this, Map.of());
    }

    /** Motivo por el que no cabe la cita, o vacío si cabe. */
    public Optional<String> problem(Request request) {
        LocalDateTime start = request.start();
        LocalDateTime end = request.end();
        if (centerBlocked(start, end)) {
            return Optional.of("El centro está cerrado en ese horario.");
        }
        if (request.workerId() != null) {
            Optional<String> workerProblem = workerProblem(request.workerId(), start, end, request.ignoredAppointmentId());
            if (workerProblem.isPresent()) {
                return workerProblem;
            }
        }
        return capacityProblem(request);
    }

    public boolean fits(Request request) {
        return problem(request).isEmpty();
    }

    /**
     * Profesional que puede atender la cita sin chocar con sus citas, bloqueos u horas que ha propuesto a otros
     * clientes. Si hay varios, el que menos citas tiene ese día, para repartir las reservas automáticas.
     * Vacío si no queda ninguno libre.
     */
    public Optional<User> freeWorker(Request request) {
        return freeWorker(request, workers);
    }

    /** Como {@link #freeWorker(Request)}, pero solo entre {@code candidates} (quienes hacen el tratamiento o el elegido). */
    public Optional<User> freeWorker(Request request, List<User> candidates) {
        LocalDateTime start = request.start();
        LocalDateTime end = request.end();
        // Cierre del centro y cabinas/profesionales libres no dependen de quién la atienda: se miran una vez
        if (candidates.isEmpty() || centerBlocked(start, end) || capacityProblem(request).isPresent()) {
            return Optional.empty();
        }
        LocalDate day = start.toLocalDate();
        return candidates.stream()
                .filter(w -> workerProblem(w.getId(), start, end, request.ignoredAppointmentId()).isEmpty())
                .filter(w -> !index.holdOverlaps(w.getId(), start, end, request.ignoredAppointmentId()))
                .min(Comparator.comparingLong(w -> index.confirmedOn(w.getId(), day)));
    }

    /** true si el profesional tiene horario propio y el intervalo se sale de él. */
    public boolean offDuty(Long workerId, LocalDateTime start, LocalDateTime end) {
        OpeningHours hours = workerHours.get(workerId);
        return hours != null && !hours.covers(start, end);
    }

    /** true si el intervalo cae dentro de un cierre de todo el centro. */
    public boolean centerClosed(LocalDateTime start, LocalDateTime end) {
        return index.centerBlocks.stream().anyMatch(b -> !b.getStartsAt().isAfter(start) && !b.getEndsAt().isBefore(end));
    }

    /** Un bloqueo de todo el centro pisa el intervalo. */
    private boolean centerBlocked(LocalDateTime start, LocalDateTime end) {
        return index.centerBlocks.stream().anyMatch(b -> b.overlaps(start, end));
    }

    /** Por qué ese profesional no puede atender en el intervalo (fuera de su horario, bloqueado u ocupado). */
    private Optional<String> workerProblem(Long workerId, LocalDateTime start, LocalDateTime end, Long ignoredAppointmentId) {
        String name = workerName(workerId);
        if (offDuty(workerId, start, end)) {
            return Optional.of(name + " no trabaja a esa hora.");
        }
        if (index.workerBlocked(workerId, start, end)) {
            return Optional.of(name + " no está disponible en ese horario.");
        }
        if (index.workerBusy(workerId, start, end, ignoredAppointmentId)) {
            return Optional.of(name + " ya tiene otra cita a esa hora.");
        }
        return Optional.empty();
    }

    /** Si a la vez quedarían más citas que cabinas o que profesionales disponibles. */
    private Optional<String> capacityProblem(Request request) {
        LocalDateTime start = request.start();
        LocalDateTime end = request.end();
        List<LocalDateTime[]> occupying = new ArrayList<>();
        index.confirmed.collectOverlapping(start, end, request.ignoredAppointmentId(), occupying);
        if (request.countHolds()) {
            index.holds.collectOverlapping(start, end, request.ignoredAppointmentId(), occupying);
        }
        long freeWorkers = workers.stream()
                .filter(w -> !offDuty(w.getId(), start, end))
                .filter(w -> !index.workerBlocked(w.getId(), start, end))
                .count();
        int busyAtOnce = maxConcurrent(occupying, start, end);
        if (busyAtOnce + 1 > cabins) {
            return Optional.of(cabins == 1
                    ? "Esa hora ya está ocupada por otra cita."
                    : "No quedan cabinas libres a esa hora.");
        }
        if (busyAtOnce + 1 > freeWorkers) {
            return Optional.of("No hay ningún profesional libre a esa hora.");
        }
        return Optional.empty();
    }

    /** Máximo de intervalos que coinciden en algún momento dentro de [start, end). */
    private static int maxConcurrent(List<LocalDateTime[]> intervals, LocalDateTime start, LocalDateTime end) {
        int max = 0;
        List<LocalDateTime> points = new ArrayList<>();
        points.add(start);
        intervals.forEach(i -> {
            if (i[0].isAfter(start) && i[0].isBefore(end)) points.add(i[0]);
        });
        for (LocalDateTime point : points) {
            int count = (int) intervals.stream().filter(i -> !i[0].isAfter(point) && i[1].isAfter(point)).count();
            max = Math.max(max, count);
        }
        return max;
    }

    private String workerName(Long workerId) {
        User worker = index.workersById.get(workerId);
        return worker != null ? Objects.requireNonNullElse(worker.getName(), "Ese profesional") : "Ese profesional";
    }

    /** Citas, horas propuestas y bloqueos ordenados y agrupados para no recorrer la agenda entera en cada pregunta. */
    private static final class Index {

        private final Map<Long, User> workersById = new HashMap<>();
        private final List<AgendaBlock> centerBlocks = new ArrayList<>();
        private final Map<Long, List<AgendaBlock>> blocksByWorker = new HashMap<>();
        private final Timeline confirmed;
        private final Map<Long, Timeline> confirmedByWorker = new HashMap<>();
        private final Map<Long, Map<LocalDate, Long>> confirmedPerDay = new HashMap<>();
        private final Timeline holds;
        private final Map<Long, Timeline> holdsByWorker = new HashMap<>();

        Index(List<User> workers, List<Appointment> appointments, List<Hold> holdList, List<AgendaBlock> blocks) {
            // Como antes: si un profesional saliera dos veces, cuenta el primero
            workers.forEach(w -> workersById.putIfAbsent(w.getId(), w));
            for (AgendaBlock block : blocks) {
                if (block.isWholeCenter()) {
                    centerBlocks.add(block);
                } else {
                    blocksByWorker.computeIfAbsent(block.getWorker().getId(), id -> new ArrayList<>()).add(block);
                }
            }
            List<Slot> all = new ArrayList<>();
            Map<Long, List<Slot>> byWorker = new HashMap<>();
            for (Appointment app : appointments) {
                Slot slot = new Slot(app.getDateTime(), app.getEndDateTime(), app.getId());
                all.add(slot);
                if (app.getWorker() != null) {
                    Long workerId = app.getWorker().getId();
                    byWorker.computeIfAbsent(workerId, id -> new ArrayList<>()).add(slot);
                    confirmedPerDay.computeIfAbsent(workerId, id -> new HashMap<>())
                            .merge(app.getDateTime().toLocalDate(), 1L, Long::sum);
                }
            }
            confirmed = new Timeline(all);
            byWorker.forEach((workerId, slots) -> confirmedByWorker.put(workerId, new Timeline(slots)));

            List<Slot> holdSlots = new ArrayList<>();
            Map<Long, List<Slot>> holdsOfWorker = new HashMap<>();
            for (Hold hold : holdList) {
                Slot slot = new Slot(hold.start(), hold.end(), hold.appointmentId());
                holdSlots.add(slot);
                if (hold.workerId() != null) {
                    holdsOfWorker.computeIfAbsent(hold.workerId(), id -> new ArrayList<>()).add(slot);
                }
            }
            holds = new Timeline(holdSlots);
            holdsOfWorker.forEach((workerId, slots) -> holdsByWorker.put(workerId, new Timeline(slots)));
        }

        boolean workerBlocked(Long workerId, LocalDateTime start, LocalDateTime end) {
            List<AgendaBlock> own = blocksByWorker.get(workerId);
            return own != null && own.stream().anyMatch(b -> b.overlaps(start, end));
        }

        boolean workerBusy(Long workerId, LocalDateTime start, LocalDateTime end, Long ignoredAppointmentId) {
            Timeline own = confirmedByWorker.get(workerId);
            return own != null && own.anyOverlapping(start, end, ignoredAppointmentId);
        }

        boolean holdOverlaps(Long workerId, LocalDateTime start, LocalDateTime end, Long ignoredAppointmentId) {
            Timeline own = holdsByWorker.get(workerId);
            return own != null && own.anyOverlapping(start, end, ignoredAppointmentId);
        }

        long confirmedOn(Long workerId, LocalDate day) {
            Map<LocalDate, Long> perDay = confirmedPerDay.get(workerId);
            return perDay == null ? 0 : perDay.getOrDefault(day, 0L);
        }
    }

    /** Intervalo [start, end) de una cita o de una hora propuesta, con el id de la cita. */
    private record Slot(LocalDateTime start, LocalDateTime end, Long appointmentId) {

        boolean overlaps(LocalDateTime from, LocalDateTime to) {
            return from.isBefore(end) && to.isAfter(start);
        }
    }

    /**
     * Intervalos ordenados por inicio. Uno que pisa [from, to) empieza antes de {@code to} y, como ninguno dura más que
     * el más largo, después de {@code from} menos esa duración: solo se miran los que empiezan en ese tramo.
     */
    private static final class Timeline {

        private final Slot[] slots;
        private final Duration longest;

        Timeline(List<Slot> list) {
            slots = list.toArray(Slot[]::new);
            Arrays.sort(slots, Comparator.comparing(Slot::start));
            Duration max = Duration.ZERO;
            for (Slot slot : slots) {
                Duration length = Duration.between(slot.start(), slot.end());
                if (length.compareTo(max) > 0) {
                    max = length;
                }
            }
            longest = max;
        }

        /** Primer intervalo que empieza en {@code from} o después. */
        private int firstStartingAtOrAfter(LocalDateTime from) {
            int low = 0;
            int high = slots.length;
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (slots[mid].start().isBefore(from)) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }
            return low;
        }

        boolean anyOverlapping(LocalDateTime from, LocalDateTime to, Long ignoredAppointmentId) {
            for (int i = firstStartingAtOrAfter(from.minus(longest)); i < slots.length && slots[i].start().isBefore(to); i++) {
                Slot slot = slots[i];
                if (!slot.appointmentId().equals(ignoredAppointmentId) && slot.overlaps(from, to)) {
                    return true;
                }
            }
            return false;
        }

        void collectOverlapping(LocalDateTime from, LocalDateTime to, Long ignoredAppointmentId, List<LocalDateTime[]> into) {
            for (int i = firstStartingAtOrAfter(from.minus(longest)); i < slots.length && slots[i].start().isBefore(to); i++) {
                Slot slot = slots[i];
                if (!slot.appointmentId().equals(ignoredAppointmentId) && slot.overlaps(from, to)) {
                    into.add(new LocalDateTime[]{slot.start(), slot.end()});
                }
            }
        }
    }
}
