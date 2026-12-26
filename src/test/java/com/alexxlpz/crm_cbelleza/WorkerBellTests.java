package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.ClientCard;
import com.alexxlpz.crm_cbelleza.entities.Inventory;
import com.alexxlpz.crm_cbelleza.entities.Product;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.TreatmentType;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.ClientCardRepository;
import com.alexxlpz.crm_cbelleza.repositories.InventoryRepository;
import com.alexxlpz.crm_cbelleza.repositories.ProductRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.NotificationService;
import com.alexxlpz.crm_cbelleza.services.NotificationService.NotificationItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Campana del equipo ({@link NotificationService}): se pinta en cada página de /worker y lee solo lo que enseña. Cada
 * prueba usa un centro nuevo para saber exactamente qué avisos tiene que salir.
 */
@SpringBootTest
@Transactional
class WorkerBellTests {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");

    @Autowired
    private NotificationService notifications;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private UserRepository users;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private ClientCardRepository cards;
    @Autowired
    private ProductRepository products;
    @Autowired
    private InventoryRepository inventories;
    @Autowired
    private Clock clock;

    private Center center;
    private Treatment treatment;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        center = centers.saveAndFlush(Center.builder().name("Centro Campana").address("Calle Campana 1, Madrid").build());
        treatment = treatments.saveAndFlush(Treatment.builder().name("Limpieza facial").description("Prueba").price(40.0)
                .duration(30).type(TreatmentType.FACIAL).center(center).build());
        now = CenterClock.now(clock, center);
    }

    @Test
    void aNewCenterHasAnEmptyBell() {
        assertEquals(List.of(), bell(center));
    }

    @Test
    void recentChangesShowWhateverTheDateOfTheAppointment() {
        LocalDateTime serverNow = LocalDateTime.now(clock);
        User ana = client("Ana Lejana");
        // Reservada hoy para dentro de más de un año: la campana avisa aunque la cita esté lejos
        Appointment far = appointment(ana, now.plusDays(400).with(LocalTime.of(10, 0)), AppointmentStatus.CONFIRMED);
        far.recordChange(AppointmentChange.BOOKED, serverNow.minusMinutes(5));
        // Anulada hace dos horas una cita que ya pasó
        Appointment past = appointment(ana, now.minusDays(30).with(LocalTime.of(12, 30)), AppointmentStatus.CANCELLED);
        past.recordChange(AppointmentChange.CANCELLED_BY_CLIENT, serverNow.minusHours(2));
        // Hace más de 24 h: ya no sale
        Appointment old = appointment(client("Otra Antigua"), now.plusDays(10).with(LocalTime.of(11, 0)),
                AppointmentStatus.CONFIRMED);
        old.recordChange(AppointmentChange.BOOKED, serverNow.minusHours(25));
        appointments.saveAllAndFlush(List.of(far, past, old));

        List<NotificationItem> bell = bell(center);
        String booked = "Ana Lejana ha reservado Limpieza facial el " + far.getDateTime().format(WHEN)
                + " (confirmada automáticamente).";
        String cancelled = "Ana Lejana ha anulado su cita del " + past.getDateTime().format(WHEN) + ".";
        assertEquals(List.of(booked, cancelled), messages(bell), "La cita más tardía primero");
        assertEquals("/worker/calendar?date=" + far.getDateTime().toLocalDate(), bell.getFirst().url());
    }

    @Test
    void pendingRequestsCountOnlyTheOnesThatCanStillBeAnswered() {
        LocalDateTime dueTomorrow = now.toLocalDate().plusDays(1).atTime(9, 30);
        Appointment first = appointment(client("Pide Primero"), now.plusDays(3).with(LocalTime.of(10, 0)),
                AppointmentStatus.PENDING);
        first.setResponseDueAt(dueTomorrow);
        // Su hora ya pasó: no se puede aceptar y no cuenta
        appointment(client("Pide Tarde"), now.minusHours(1), AppointmentStatus.PENDING);
        appointments.flush();

        NotificationItem one = only(bell(center));
        assertEquals("Tienes 1 solicitud de cita pendiente de aprobación. Vence mañana a las 09:30.", one.message());
        assertEquals("/worker/calendar?date=" + first.getDateTime().toLocalDate(), one.url());

        appointment(client("Pide Después"), now.plusDays(5).with(LocalTime.of(10, 0)), AppointmentStatus.PENDING);
        appointments.flush();
        NotificationItem two = only(bell(center));
        assertEquals("Tienes 2 solicitudes de cita pendientes de aprobación. La primera vence mañana a las 09:30.",
                two.message());
        assertEquals("/worker/calendar?date=" + first.getDateTime().toLocalDate(), two.url());
    }

    @Test
    void confirmedTodayAndTomorrowOnlyCountTheOnesNotFinished() {
        User client = client("Viene Mañana");
        appointment(client, now.plusDays(1).with(LocalTime.of(10, 0)), AppointmentStatus.CONFIRMED);
        appointment(client, now.plusDays(1).with(LocalTime.of(12, 0)), AppointmentStatus.CONFIRMED);
        appointment(client, now.plusDays(2).with(LocalTime.of(12, 0)), AppointmentStatus.CONFIRMED);
        appointments.flush();
        assertTrue(messages(bell(center)).contains("Tienes 2 citas confirmadas para mañana."));

        // Hoy: la que ya terminó se lee como completada y no cuenta; la que está en curso, sí
        LocalTime time = now.toLocalTime();
        if (time.isAfter(LocalTime.of(1, 0)) && time.isBefore(LocalTime.of(22, 0))) {
            appointment(client("Ya Atendida"), now.minusMinutes(50), AppointmentStatus.CONFIRMED);
            appointment(client("En La Cabina"), now.minusMinutes(10), AppointmentStatus.CONFIRMED, 60);
            appointments.flush();
            assertTrue(messages(bell(center)).contains("Tienes 1 cita confirmada para hoy."));
        }
    }

    @Test
    void pendingCardsLeaveOutFilledCardsWhateverTheirFirstLetter() {
        User alba = client("Alba Sin Ficha");
        visit(alba);
        NotificationItem single = only(bell(center));
        assertEquals("Ficha pendiente: recuerda rellenar la ficha de Alba Sin Ficha tras su cita.", single.message());
        assertEquals("/worker/clients/" + alba.getId(), single.url());

        // En blanco o vacías: pendientes
        withCard(visit(client("Ficha En Blanco")), "{\"f1\":\"   \",\"f2\":\"\"}");
        withCard(visit(client("Ficha Vacía")), "{}");
        // Rellenas, empiecen por lo que empiecen (las de tilde o signo se leen; las demás las descarta la base de datos)
        withCard(visit(client("Ficha Con Tilde")), "{\"f1\":\"Ácido hialurónico\"}");
        withCard(visit(client("Ficha Con Signo")), "{\"f1\":\"\",\"f2\":\"¿Embarazo? No\"}");
        withCard(visit(client("Ficha Normal")), "{\"f1\":\"Piel grasa\"}");
        // Aún no ha venido: no le toca ficha
        appointment(client("Viene Pasado Mañana"), now.plusDays(2).with(LocalTime.of(10, 0)), AppointmentStatus.CONFIRMED);
        appointments.flush();

        assertEquals(List.of("Tienes 3 fichas de clientes pendientes de rellenar tras sus citas."), messages(bell(center)));
        assertEquals("/worker/clients", bell(center).getFirst().url());
    }

    @Test
    void stockAlertsOnlyForSoldOutOrLowProducts() {
        stock("Champú agotado", 0, null);
        stock("Crema bajo mínimos", 2, 3);
        stock("Sérum con stock", 5, 3);
        stock("Aceite sin aviso", 1, null);

        assertEquals(List.of("Agotado: Champú agotado. Hay que reponerlo.",
                "Stock bajo: quedan 2 ud de Crema bajo mínimos."), messages(bell(center)));
    }

    @Test
    void eachCenterOnlyHearsItsOwnBell() {
        stock("Producto De Otro Centro", 0, null);
        visit(client("Clienta De Otro Centro"));
        appointments.flush();
        Long demoCenter = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter().getId();

        assertTrue(notifications.getNotificationsForCenter(demoCenter).stream()
                .noneMatch(n -> n.message().contains("De Otro Centro")));
        assertEquals(2, bell(center).size());
    }

    private List<NotificationItem> bell(Center c) {
        return notifications.getNotificationsForCenter(c.getId());
    }

    private static List<String> messages(List<NotificationItem> bell) {
        return bell.stream().map(NotificationItem::message).toList();
    }

    private static NotificationItem only(List<NotificationItem> bell) {
        assertEquals(1, bell.size(), () -> "Avisos: " + messages(bell));
        return bell.getFirst();
    }

    private User client(String name) {
        String phone = "6" + String.format("%08d", Math.abs(name.hashCode()) % 100_000_000);
        return users.save(User.builder().name(name).phone(phone)
                .email("campana_" + phone + User.PLACEHOLDER_EMAIL_DOMAIN).role(Role.CLIENT).build());
    }

    private Appointment appointment(User client, LocalDateTime at, AppointmentStatus status) {
        return appointment(client, at, status, 30);
    }

    private Appointment appointment(User client, LocalDateTime at, AppointmentStatus status, int minutes) {
        return appointments.save(Appointment.builder().center(center).client(client).treatment(treatment)
                .dateTime(at.withSecond(0).withNano(0)).durationMinutes(minutes).status(status).build());
    }

    /** Una visita de ayer. */
    private User visit(User client) {
        appointment(client, now.minusDays(1).with(LocalTime.of(11, 0)), AppointmentStatus.COMPLETED);
        return client;
    }

    private void withCard(User client, String json) {
        cards.save(ClientCard.builder().center(center).client(client).dataJson(json).updatedAt(now).build());
    }

    private void stock(String name, int units, Integer lowStockAlert) {
        Product product = products.save(Product.builder().name(name).price(10.0).centerId(center.getId()).build());
        inventories.saveAndFlush(Inventory.builder().center(center).product(product).stock(units)
                .lowStockAlert(lowStockAlert).build());
    }
}
