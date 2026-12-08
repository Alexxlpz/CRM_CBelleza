package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.LoyaltyMode;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.LoyaltyMovementRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.LoyaltyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dos cambios a la vez sobre lo mismo (auditoría del 7 dic 2026, E3 y E8). Sin {@code @Transactional}: cada llamada al
 * servicio va en su propia transacción, como dos peticiones de verdad. Lo que se crea se borra al terminar.
 */
@SpringBootTest
class ConcurrentChangesTests {

    @Autowired
    private BookingService booking;
    @Autowired
    private LoyaltyService loyalty;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private LoyaltyMovementRepository movements;

    private final List<User> createdClients = new ArrayList<>();
    private User carlos;
    private Center center;
    private Treatment treatment;

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> !t.isHidden() && t.getDuration() <= 60 && t.getWorkerIds().isEmpty())
                .findFirst().orElseThrow();
    }

    @AfterEach
    void cleanUp() {
        for (User client : createdClients) {
            movements.deleteAll(movements.findByClientId(client.getId()));
            appointments.deleteAll(appointments.findByClientIdOrderByDateTimeDesc(client.getId()));
            users.delete(client);
        }
    }

    private User newClient() {
        User client = users.save(User.builder().name("Cliente " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").role(Role.CLIENT).build());
        createdClients.add(client);
        return client;
    }

    /** Un lunes lejano, para no chocar con las citas de ejemplo ni con las de otros tests. */
    private static LocalDateTime monday(int weeksAhead, int hour) {
        LocalDate day = LocalDate.now().plusWeeks(weeksAhead).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        return LocalDateTime.of(day, LocalTime.of(hour, 0));
    }

    /** Lanza las acciones a la vez y devuelve lo que lanzó cada una (null si salió bien). */
    private static Throwable[] race(Runnable... actions) throws Exception {
        CyclicBarrier start = new CyclicBarrier(actions.length);
        ExecutorService pool = Executors.newFixedThreadPool(actions.length);
        try {
            List<Future<Throwable>> results = Arrays.stream(actions)
                    .map(action -> pool.submit(() -> {
                        try {
                            start.await(10, TimeUnit.SECONDS);
                            action.run();
                            return (Throwable) null;
                        } catch (Throwable t) {
                            return t;
                        }
                    }))
                    .toList();
            Throwable[] thrown = new Throwable[actions.length];
            for (int i = 0; i < thrown.length; i++) {
                thrown[i] = results.get(i).get(30, TimeUnit.SECONDS);
            }
            return thrown;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * E3: la clienta anula su solicitud justo cuando el centro la acepta. Antes, 19 de cada 20 veces ella leía «Cita
     * anulada» y la cita acababa confirmada. Ahora los dos cambios bloquean el centro: el segundo lee la cita ya cambiada.
     */
    @Test
    void cancellingWhileTheCenterAcceptsNeverLeavesTheAppointmentConfirmed() throws Exception {
        for (int i = 0; i < 6; i++) {
            User client = newClient();
            Appointment request = booking.requestBooking(client.getId(), center.getId(), treatment.getId(), monday(80 + i, 10));

            Throwable[] thrown = race(
                    () -> booking.cancelByClient(client.getId(), request.getId()),
                    () -> booking.approve(center.getId(), request.getId(), carlos.getId(), carlos.getId(), null));

            assertNull(thrown[0], "la clienta puede anular tanto la solicitud como la cita ya aceptada");
            if (thrown[1] != null) {
                assertInstanceOf(BusinessRuleException.class, thrown[1], "el centro recibe un aviso, no un error");
            }
            assertEquals(AppointmentStatus.CANCELLED, appointments.findById(request.getId()).orElseThrow().getStatus(),
                    "intento " + (i + 1) + ": la clienta anuló, la cita no puede quedar confirmada");
        }
    }

    /**
     * E8: «Mis citas» abierta en dos pestañas a la vez apunta los puntos de una cita completada. Antes las dos lecturas
     * los apuntaban y una acababa en error 500 (appointment_id es único); ahora la segunda espera y ya los ve.
     */
    @Test
    void readingTheLoyaltyCardTwiceAtOnceAwardsThePointsOnce() throws Exception {
        Center saved = centers.findById(center.getId()).orElseThrow();
        LoyaltyMode mode = saved.getLoyaltyMode();
        Integer perUnit = saved.getLoyaltyPointsPerUnit();
        LocalDateTime since = saved.getLoyaltySince();
        try {
            saved.setLoyaltyMode(LoyaltyMode.PER_ITEM);
            saved.setLoyaltyPointsPerUnit(10);
            saved.setLoyaltySince(LocalDateTime.now().minusMonths(1));
            centers.save(saved);

            User client = newClient();
            LocalDateTime at = LocalDateTime.now().minusDays(3).withHour(10).withMinute(0).withSecond(0).withNano(0);
            Appointment done = appointments.save(Appointment.builder()
                    .center(saved).treatment(treatment).client(client).worker(carlos)
                    .status(AppointmentStatus.CONFIRMED).price(treatment.getPrice())
                    .dateTime(at).createdAt(at.minusDays(7))
                    .build());

            Throwable[] thrown = race(
                    () -> loyalty.cardsOfClient(client.getId()),
                    () -> loyalty.cardsOfClient(client.getId()),
                    () -> loyalty.cardsOfClient(client.getId()));

            assertTrue(Arrays.stream(thrown).allMatch(Objects::isNull), "ninguna lectura falla: " + Arrays.toString(thrown));
            assertEquals(1, movements.findByClientId(client.getId()).stream()
                    .filter(m -> done.getId().equals(m.getAppointmentId())).count());
        } finally {
            Center restore = centers.findById(center.getId()).orElseThrow();
            restore.setLoyaltyMode(mode);
            restore.setLoyaltyPointsPerUnit(perUnit);
            restore.setLoyaltySince(since);
            centers.save(restore);
        }
    }
}
