package com.alexxlpz.crm_cbelleza.booking;

import com.alexxlpz.crm_cbelleza.booking.AgendaSnapshot.Hold;
import com.alexxlpz.crm_cbelleza.booking.AgendaSnapshot.Request;
import com.alexxlpz.crm_cbelleza.entities.AgendaBlock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentProposal;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.User;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link AgendaSnapshot} ordena y agrupa la agenda para contestar rápido: con agendas aleatorias (citas que se pisan,
 * horas propuestas, bloqueos de un profesional y de todo el centro, horarios propios, citas sin profesional o de alguien
 * que ya no está, la cita que se mueve...) tiene que responder exactamente lo mismo que la versión anterior, que
 * recorría todas las citas en cada pregunta ({@link NaiveAgendaSnapshot}, copiada tal cual).
 */
class AgendaSnapshotIndexTest {

    private static final LocalDate DAY = LocalDate.of(2027, 3, 1);
    private static final int[] DURATIONS = {0, 15, 30, 45, 60, 90, 120, 240};

    @Test
    void answersLikeTheNaiveVersionOnRandomAgendas() {
        int compared = 0;
        for (long seed = 1; seed <= 400; seed++) {
            compared += compareOn(new Random(seed));
        }
        // Que el test pregunte de verdad (cientos de miles de respuestas comparadas)
        org.junit.jupiter.api.Assertions.assertTrue(compared > 100_000, "comparadas: " + compared);
    }

    private int compareOn(Random rnd) {
        List<User> workers = new ArrayList<>();
        int teamSize = 1 + rnd.nextInt(5);
        for (long id = 1; id <= teamSize; id++) {
            workers.add(User.builder().id(id).name(rnd.nextInt(8) == 0 ? null : "Profesional " + id).role(Role.WORKER).build());
        }
        if (rnd.nextInt(10) == 0) {
            workers.add(workers.getFirst()); // repetido: cuenta como antes
        }
        User stranger = User.builder().id(99L).name("Ya no está").role(Role.WORKER).build();
        int cabins = rnd.nextInt(5); // 0 = como 1

        long nextId = 100;
        List<Appointment> confirmed = new ArrayList<>();
        int count = rnd.nextInt(45);
        for (int i = 0; i < count; i++) {
            Integer duration = rnd.nextInt(10) == 0 ? null : DURATIONS[1 + rnd.nextInt(DURATIONS.length - 1)];
            confirmed.add(Appointment.builder().id(nextId++).dateTime(randomTime(rnd)).durationMinutes(duration)
                    .worker(workerOrNot(rnd, workers, stranger)).status(AppointmentStatus.CONFIRMED).build());
        }
        List<Appointment> proposed = new ArrayList<>();
        int proposals = rnd.nextInt(6);
        for (int i = 0; i < proposals; i++) {
            Appointment app = Appointment.builder().id(nextId++).dateTime(randomTime(rnd))
                    .durationMinutes(DURATIONS[1 + rnd.nextInt(DURATIONS.length - 1)])
                    .worker(workerOrNot(rnd, workers, stranger)).status(AppointmentStatus.PROPOSED).build();
            int hours = 1 + rnd.nextInt(3);
            for (int h = 0; h < hours; h++) {
                app.getProposals().add(AppointmentProposal.builder().appointment(app).dateTime(randomTime(rnd)).build());
            }
            proposed.add(app);
        }
        List<AgendaBlock> blocks = new ArrayList<>();
        int blockCount = rnd.nextInt(9);
        for (int i = 0; i < blockCount; i++) {
            LocalDateTime start = randomTime(rnd);
            LocalDateTime end = start.plusMinutes(30L * (1 + rnd.nextInt(rnd.nextInt(6) == 0 ? 150 : 12)));
            User who = rnd.nextInt(5) == 0 ? null : rnd.nextInt(12) == 0 ? stranger : workers.get(rnd.nextInt(workers.size()));
            blocks.add(AgendaBlock.builder().id(nextId++).worker(who).startsAt(start).endsAt(end).build());
        }
        Map<Long, OpeningHours> workerHours = new HashMap<>();
        for (User worker : workers) {
            if (rnd.nextInt(3) == 0) {
                List<OpeningHours.Period> periods = new ArrayList<>();
                for (DayOfWeek day : DayOfWeek.values()) {
                    if (rnd.nextBoolean()) {
                        int opens = 8 + rnd.nextInt(5);
                        periods.add(new OpeningHours.Period(day, LocalTime.of(opens, 0), LocalTime.of(opens + 2 + rnd.nextInt(8), 30)));
                    }
                }
                workerHours.put(worker.getId(), new OpeningHours(30, periods));
            }
        }
        List<Long> ids = new ArrayList<>();
        confirmed.forEach(a -> ids.add(a.getId()));
        proposed.forEach(a -> ids.add(a.getId()));

        AgendaSnapshot fast = new AgendaSnapshot(cabins, workers, confirmed, proposed, blocks, workerHours);
        NaiveAgendaSnapshot naive = new NaiveAgendaSnapshot(cabins, workers, confirmed, proposed, blocks, workerHours);
        int compared = 0;
        for (int q = 0; q < 300; q++) {
            LocalDateTime start = randomTime(rnd).minusHours(rnd.nextInt(3));
            int duration = DURATIONS[rnd.nextInt(DURATIONS.length)];
            Long workerId = switch (rnd.nextInt(6)) {
                case 0, 1 -> null;
                case 2 -> 99L;
                case 3 -> 1234L;
                default -> workers.get(rnd.nextInt(workers.size())).getId();
            };
            Long ignored = ids.isEmpty() || rnd.nextInt(3) > 0 ? (rnd.nextInt(10) == 0 ? 777L : null) : ids.get(rnd.nextInt(ids.size()));
            Request request = new Request(start, duration, workerId, ignored, rnd.nextBoolean());
            List<User> candidates = new ArrayList<>(workers);
            Collections.shuffle(candidates, rnd);
            candidates = candidates.subList(0, rnd.nextInt(candidates.size() + 1));
            if (rnd.nextInt(8) == 0) {
                candidates = new ArrayList<>(candidates);
                candidates.add(stranger);
            }
            String context = "petición " + request + " candidatos " + candidates.stream().map(User::getId).toList();

            assertEquals(naive.problem(request), fast.problem(request), context);
            assertEquals(naive.fits(request), fast.fits(request), context);
            assertEquals(id(naive.freeWorker(request)), id(fast.freeWorker(request)), context);
            assertEquals(id(naive.freeWorker(request, candidates)), id(fast.freeWorker(request, candidates)), context);
            assertEquals(naive.centerClosed(request.start(), request.end()), fast.centerClosed(request.start(), request.end()), context);
            if (workerId != null) {
                assertEquals(naive.offDuty(workerId, request.start(), request.end()), fast.offDuty(workerId, request.start(), request.end()), context);
            }
            NaiveAgendaSnapshot naiveAnyHours = naive.ignoringWorkerHours();
            AgendaSnapshot fastAnyHours = fast.ignoringWorkerHours();
            assertEquals(naiveAnyHours.problem(request), fastAnyHours.problem(request), context);
            assertEquals(id(naiveAnyHours.freeWorker(request, candidates)), id(fastAnyHours.freeWorker(request, candidates)), context);
            compared += 8;
        }
        return compared;
    }

    private static LocalDateTime randomTime(Random rnd) {
        return DAY.plusDays(rnd.nextInt(3)).atTime(7 + rnd.nextInt(14), 15 * rnd.nextInt(4));
    }

    private static User workerOrNot(Random rnd, List<User> workers, User stranger) {
        int pick = rnd.nextInt(20);
        return pick == 0 ? null : pick == 1 ? stranger : workers.get(rnd.nextInt(workers.size()));
    }

    private static Long id(Optional<User> user) {
        return user.map(User::getId).orElse(null);
    }

    /** {@link AgendaSnapshot} tal como era antes del índice (recorre todas las citas en cada pregunta). */
    static final class NaiveAgendaSnapshot {

        private final int cabins;
        private final List<User> workers;
        private final List<Appointment> confirmed;
        private final List<Hold> holds;
        private final List<AgendaBlock> blocks;
        /** Horario propio de los profesionales que lo tienen; los demás trabajan todo el horario del centro. */
        private final Map<Long, OpeningHours> workerHours;


        NaiveAgendaSnapshot(int cabins, List<User> workers, List<Appointment> confirmed,
                              List<Appointment> proposed, List<AgendaBlock> blocks, Map<Long, OpeningHours> workerHours) {
            this.workerHours = workerHours;
            this.cabins = Math.max(1, cabins);
            this.workers = workers;
            this.confirmed = confirmed;
            this.blocks = blocks;
            this.holds = new ArrayList<>();
            for (Appointment app : proposed) {
                int duration = app.getDurationMinutes();
                Long workerId = app.getWorker() != null ? app.getWorker().getId() : null;
                for (AppointmentProposal proposal : app.getProposals()) {
                    holds.add(new Hold(app.getId(), workerId, proposal.getDateTime(), proposal.getDateTime().plusMinutes(duration)));
                }
            }
        }

        private NaiveAgendaSnapshot(NaiveAgendaSnapshot other, Map<Long, OpeningHours> workerHours) {
            this.cabins = other.cabins;
            this.workers = other.workers;
            this.confirmed = other.confirmed;
            this.holds = other.holds;
            this.blocks = other.blocks;
            this.workerHours = workerHours;
        }

        /** La misma agenda sin los horarios propios: el trabajador ha confirmado poner la cita fuera de horario. */
        NaiveAgendaSnapshot ignoringWorkerHours() {
            return new NaiveAgendaSnapshot(this, Map.of());
        }

        /** Motivo por el que no cabe la cita, o vacío si cabe. */
        public Optional<String> problem(Request request) {
            LocalDateTime start = request.start();
            LocalDateTime end = request.end();

            if (blocks.stream().anyMatch(b -> b.isWholeCenter() && b.overlaps(start, end))) {
                return Optional.of("El centro está cerrado en ese horario.");
            }
            if (request.workerId() != null) {
                String name = workerName(request.workerId());
                if (offDuty(request.workerId(), start, end)) {
                    return Optional.of(name + " no trabaja a esa hora.");
                }
                if (blocks.stream().anyMatch(b -> !b.isWholeCenter() && b.getWorker().getId().equals(request.workerId()) && b.overlaps(start, end))) {
                    return Optional.of(name + " no está disponible en ese horario.");
                }
                boolean busy = confirmed.stream()
                        .filter(app -> !app.getId().equals(request.ignoredAppointmentId()))
                        .anyMatch(app -> app.getWorker() != null && app.getWorker().getId().equals(request.workerId()) && app.overlaps(start, end));
                if (busy) {
                    return Optional.of(name + " ya tiene otra cita a esa hora.");
                }
            }

            List<LocalDateTime[]> occupying = new ArrayList<>();
            confirmed.stream()
                    .filter(app -> !app.getId().equals(request.ignoredAppointmentId()))
                    .filter(app -> app.overlaps(start, end))
                    .forEach(app -> occupying.add(new LocalDateTime[]{app.getDateTime(), app.getEndDateTime()}));
            if (request.countHolds()) {
                holds.stream()
                        .filter(hold -> !hold.appointmentId().equals(request.ignoredAppointmentId()))
                        .filter(hold -> start.isBefore(hold.end()) && end.isAfter(hold.start()))
                        .forEach(hold -> occupying.add(new LocalDateTime[]{hold.start(), hold.end()}));
            }

            long freeWorkers = workers.stream()
                    .filter(w -> !offDuty(w.getId(), start, end))
                    .filter(w -> blocks.stream().noneMatch(b -> !b.isWholeCenter() && b.getWorker().getId().equals(w.getId()) && b.overlaps(start, end)))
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
            return candidates.stream()
                    .filter(w -> fits(new Request(start, request.durationMinutes(), w.getId(), request.ignoredAppointmentId(), request.countHolds())))
                    .filter(w -> holds.stream().noneMatch(hold -> w.getId().equals(hold.workerId())
                            && !hold.appointmentId().equals(request.ignoredAppointmentId())
                            && start.isBefore(hold.end()) && end.isAfter(hold.start())))
                    .min(Comparator.comparingLong(w -> confirmed.stream()
                            .filter(app -> app.getWorker() != null && app.getWorker().getId().equals(w.getId()))
                            .filter(app -> app.getDateTime().toLocalDate().equals(start.toLocalDate()))
                            .count()));
        }

        /** true si el profesional tiene horario propio y el intervalo se sale de él. */
        public boolean offDuty(Long workerId, LocalDateTime start, LocalDateTime end) {
            OpeningHours hours = workerHours.get(workerId);
            return hours != null && !hours.covers(start, end);
        }

        /** true si el intervalo cae dentro de un cierre de todo el centro. */
        public boolean centerClosed(LocalDateTime start, LocalDateTime end) {
            return blocks.stream().anyMatch(b -> b.isWholeCenter() && !b.getStartsAt().isAfter(start) && !b.getEndsAt().isBefore(end));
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
            Map<Long, User> byId = workers.stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));
            User worker = byId.get(workerId);
            return worker != null ? Objects.requireNonNullElse(worker.getName(), "Ese profesional") : "Ese profesional";
        }
    }
}
