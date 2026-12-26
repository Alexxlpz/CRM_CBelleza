package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.TreatmentType;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.forms.WorkerAppointmentForm;
import com.alexxlpz.crm_cbelleza.mail.AppointmentMailService;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.scheduler.AppointmentStatusScheduler;
import com.alexxlpz.crm_cbelleza.services.AgendaAvailabilityService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.ClientNotificationService;
import com.alexxlpz.crm_cbelleza.services.NotificationService;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Plazos de las reservas desde la web (V48, Ajustes > Reservas):
 * <ul>
 *     <li>FN1: una solicitud que nadie contesta se rechaza sola al vencer su plazo y la clienta recibe un correo; antes,
 *     el centro recibe un único aviso.</li>
 *     <li>FN3: antelación mínima para pedir o cambiar una cita desde la web (no para el equipo en la agenda).</li>
 * </ul>
 * Con un reloj de pruebas que empieza un lunes lejano a las 08:00 (hora de Madrid, la del centro) y un centro nuevo para
 * cada test, sin más solicitudes que las suyas. El programador de cada minuto va simulado: con el reloj adelantado
 * tocaría las citas de los demás tests.
 */
@SpringBootTest(properties = "crm.site-url=" + BookingDeadlinesTests.SITE)
@AutoConfigureMockMvc
@Transactional
class BookingDeadlinesTests {

    static final String SITE = "https://cuquora.test";
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(new AtomicReference<>(Instant.now()), MADRID);
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private MutableClock clock;
    @Autowired
    private BookingService booking;
    @Autowired
    private AppointmentMailService mail;
    @Autowired
    private AgendaAvailabilityService availability;
    @Autowired
    private OpeningHoursService openingHours;
    @Autowired
    private ClientNotificationService clientNotifications;
    @Autowired
    private NotificationService workerNotifications;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private EmailGateway emailGateway;
    @MockitoBean
    private AppointmentStatusScheduler scheduler;

    /** Lunes a las 08:00, antes de abrir (el centro abre de 9 a 20 de lunes a viernes, el horario por defecto). */
    private LocalDateTime monday;
    private Center center;
    private User worker;
    private Treatment treatment;

    @BeforeEach
    void setUp() {
        LocalDate day = LocalDate.now().plusWeeks(40).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        monday = LocalDateTime.of(day, LocalTime.of(8, 0));
        setClock(monday);
        String id = UUID.randomUUID().toString().substring(0, 8);
        center = centers.save(Center.builder()
                .name("Centro de plazos " + id)
                .address("Calle Mayor 1, 28013 Madrid")
                .email("plazos-" + id + "@centro.test")
                .slug("centro-de-plazos-" + id)
                .timeZone("Europe/Madrid")
                .build());
        worker = users.save(User.builder().name("Nerea Gil").email("nerea-" + id + "@centro.test")
                .role(Role.WORKER).center(center).build());
        center.setOwnerId(worker.getId());
        treatment = treatments.save(Treatment.builder().name("Manicura semipermanente").price(25.0).duration(30)
                .type(TreatmentType.MANICURA_PEDICURA).center(center).build());
    }

    @AfterEach
    void resetClock() {
        clock.set(Instant.now());
    }

    /* ---------- FN1: plazo para contestar las solicitudes ---------- */

    @Test
    void theDeadlineIsTheCenterWindowButNeverLaterThanTwoHoursBeforeTheAppointment() {
        LocalDateTime now = monday;
        assertEquals(now.plusHours(12), BookingService.responseDeadline(now, now.plusDays(3), 12));
        assertEquals(now.plusHours(3), BookingService.responseDeadline(now, now.plusHours(5), 12), "2 h antes de la cita");
        assertEquals(now.plusHours(2), BookingService.responseDeadline(now, now.plusHours(30), 2));
        // Si ni eso da tiempo (centro sin antelación mínima), vence a la hora de la cita
        assertEquals(now.plusMinutes(90), BookingService.responseDeadline(now, now.plusMinutes(90), 12));
    }

    @Test
    void aRequestGetsItsDeadlineAndAnAutoAcceptedBookingDoesNot() {
        Appointment request = request(monday.plusDays(1).withHour(10));
        assertEquals(AppointmentStatus.PENDING, request.getStatus());
        assertEquals(monday.plusHours(12), request.getResponseDueAt());

        center.setRequestResponseHours(2);
        center.setRequestResponseAuto(false);
        Appointment soon = request(monday.withHour(12));
        assertEquals(monday.plusHours(2), soon.getResponseDueAt());

        center.setAutoAcceptBookings(true);
        Appointment booked = request(monday.plusDays(2).withHour(10));
        assertEquals(AppointmentStatus.CONFIRMED, booked.getStatus());
        assertNull(booked.getResponseDueAt());
    }

    @Test
    void whenTheDeadlinePassesTheClientAndTheCenterAreToldButTheRequestStaysOpen() {
        // Pedida el lunes a las 08:00 para el martes a las 10:00: plazo hasta las 20:00, se puede aceptar hasta el martes a las 08:00
        Appointment request = request(monday.plusDays(1).withHour(10));
        assertEquals(monday.plusHours(24), request.getResponseFinalAt());

        setClock(monday.plusHours(12).minusMinutes(1));
        assertEquals(0, mail.sendOverdueNotices());
        assertTrue(sentTo(request.getClient().getEmail()).isEmpty());

        setClock(monday.plusHours(12));
        assertEquals(1, mail.sendOverdueNotices());
        EmailMessage toClient = sentTo(request.getClient().getEmail()).getFirst();
        assertEquals(center.getName() + " aún no ha contestado tu solicitud - Cuquora", toClient.subject());
        assertTrue(toClient.htmlBody().contains("Puede confirmarla hasta el"));
        EmailMessage toCenter = sentTo(center.getEmail()).getFirst();
        assertEquals("Ha pasado el plazo de 1 solicitud - Cuquora", toCenter.subject());
        assertTrue(toCenter.htmlBody().contains("Hasta mañana a las 08:00"));
        assertEquals(0, booking.expireRequests(center.getId()), "Aún no se rechaza");
        assertEquals(AppointmentStatus.PENDING, reload(request).getStatus());

        // Un solo aviso
        setClock(monday.plusHours(13));
        assertEquals(0, mail.sendOverdueNotices());
        assertEquals(1, sentTo(request.getClient().getEmail()).size());
    }

    @Test
    void anOverdueRequestCanStillBeAccepted() {
        Appointment request = request(monday.plusDays(1).withHour(10));
        setClock(monday.plusHours(15));
        mail.sendOverdueNotices();
        booking.approve(center.getId(), request.getId(), worker.getId(), null, null);
        assertEquals(AppointmentStatus.CONFIRMED, reload(request).getStatus());
        assertEquals(15 * 60, reload(request).getResponseMinutes(), "Cuenta todo lo que tardó: el plazo automático sube");
    }

    @Test
    void aLateRequestWithoutRoomGetsNoNoticeAndIsRejectedAtItsDeadline() {
        // Pedida a las 08:00 para las 09:30: vence a su hora y no hay margen después
        Appointment request = request(monday.withHour(9).withMinute(30));
        assertEquals(request.getResponseDueAt(), request.getResponseFinalAt());
        setClock(monday.withHour(9).withMinute(30));
        assertEquals(0, mail.sendOverdueNotices());
        assertEquals(1, booking.expireRequests(center.getId()));
        assertEquals(AppointmentStatus.REJECTED, reload(request).getStatus());
    }

    @Test
    void anUnansweredRequestIsRejectedTwoHoursBeforeTheAppointmentAndTheClientIsTold() {
        Appointment request = request(monday.plusDays(1).withHour(10));

        setClock(monday.plusHours(24).minusMinutes(1));
        assertFalse(booking.centersWithExpiredRequests().contains(center.getId()));
        assertEquals(0, booking.expireRequests(center.getId()));

        setClock(monday.plusHours(24));
        assertTrue(booking.centersWithExpiredRequests().contains(center.getId()));
        assertEquals(1, booking.expireRequests(center.getId()));
        Appointment expired = reload(request);
        assertEquals(AppointmentStatus.REJECTED, expired.getStatus());
        assertEquals(AppointmentChange.REQUEST_EXPIRED, expired.getLastChange());
        assertEquals(BookingService.REQUEST_EXPIRED_NOTE, expired.getWorkerMessage());
        assertEquals(0, booking.expireRequests(center.getId()), "Solo una vez");

        // Correo a la clienta para que pida otra hora (sin la nota estándar como si fuera del centro) y aviso al centro
        mail.notifyChange(request.getId(), AppointmentChange.REQUEST_EXPIRED);
        EmailMessage toClient = sentTo(request.getClient().getEmail()).getFirst();
        assertEquals("No hemos podido confirmar tu cita en " + center.getName() + " - Cuquora", toClient.subject());
        assertTrue(toClient.htmlBody().contains("no ha podido confirmar a tiempo tu solicitud"));
        assertTrue(toClient.htmlBody().contains("Pedir otra hora"));
        assertTrue(toClient.htmlBody().contains(SITE + "/client/centers/" + center.getSlug() + "?tratamiento=" + treatment.getId()));
        assertFalse(toClient.htmlBody().contains("Mensaje del centro"));
        assertTrue(sentTo(center.getEmail()).getFirst().subject().startsWith("Solicitud sin contestar"));

        // Campanas de la clienta y del centro
        assertTrue(clientNotifications.forClient(request.getClient().getId()).items().stream()
                .anyMatch(n -> n.message().contains("no ha podido confirmar a tiempo tu solicitud")));
        assertTrue(workerNotifications.getNotificationsForCenter(center.getId()).stream()
                .anyMatch(n -> n.message().startsWith("Nadie contestó a tiempo la solicitud de " + request.getClient().getName())));
    }

    @Test
    void aRequestAnsweredBeforeTheDeadlineIsNotTouched() {
        Appointment accepted = request(monday.plusDays(1).withHour(10));
        Appointment rejected = request(monday.plusDays(1).withHour(12));
        setClock(monday.plusHours(11));
        booking.approve(center.getId(), accepted.getId(), worker.getId(), null, null);
        booking.reject(center.getId(), rejected.getId(), "Ese día cerramos antes.");

        setClock(monday.plusDays(2));
        assertEquals(0, booking.expireRequests(center.getId()));
        assertEquals(AppointmentStatus.CONFIRMED, reload(accepted).getStatus());
        assertEquals(AppointmentChange.REJECTED, reload(rejected).getLastChange());
        assertEquals("Ese día cerramos antes.", reload(rejected).getWorkerMessage());
    }

    @Test
    void autoAcceptedBookingsNeverExpire() {
        center.setAutoAcceptBookings(true);
        Appointment booked = request(monday.plusDays(1).withHour(10));
        setClock(monday.plusDays(1));
        assertFalse(booking.centersWithExpiredRequests().contains(center.getId()));
        assertEquals(0, booking.expireRequests(center.getId()));
        assertEquals(AppointmentStatus.CONFIRMED, reload(booked).getStatus());
    }

    @Test
    void theCenterIsWarnedOnceBeforeTheDeadline() {
        Appointment request = request(monday.plusDays(1).withHour(10));

        // Faltan 3 h: aún no
        setClock(monday.plusHours(9));
        mail.sendRequestReminders();
        assertTrue(sentTo(center.getEmail()).isEmpty());

        // Faltan 2 h o menos: un correo con la solicitud y cuándo vence
        setClock(monday.plusHours(10).plusMinutes(30));
        mail.sendRequestReminders();
        List<EmailMessage> warnings = sentTo(center.getEmail());
        assertEquals(1, warnings.size());
        assertEquals("Tienes 1 solicitud sin contestar - Cuquora", warnings.getFirst().subject());
        assertTrue(warnings.getFirst().htmlBody().contains(request.getClient().getName()));
        assertTrue(warnings.getFirst().htmlBody().contains("Vence hoy a las 20:00"));
        assertTrue(warnings.getFirst().htmlBody().contains(SITE + "/worker/dashboard#porAprobar"));

        // Ni en la pasada siguiente ni más tarde
        setClock(monday.plusHours(11));
        mail.sendRequestReminders();
        assertEquals(1, sentTo(center.getEmail()).size());
        entityManager.clear();
        assertNotNull(reload(request).getResponseReminderSentAt());
    }

    @Test
    void aJustMadeRequestThatExpiresSoonWaitsBeforeTheWarning() {
        // Pedida a las 08:00 para las 11:30: vence a las 09:30, pero el centro acaba de recibir el correo de la solicitud
        Appointment request = request(monday.withHour(11).withMinute(30));
        assertEquals(monday.withHour(9).withMinute(30), request.getResponseDueAt());
        mail.sendRequestReminders();
        assertTrue(sentTo(center.getEmail()).isEmpty());

        setClock(monday.plusMinutes(61));
        mail.sendRequestReminders();
        assertEquals(1, sentTo(center.getEmail()).size());
    }

    @Test
    void withdrawingAProposalStartsANewDeadline() {
        Appointment request = request(monday.plusDays(2).withHour(10));
        booking.propose(center.getId(), request.getId(), worker.getId(), List.of(monday.plusDays(2).withHour(12).toString()), null);
        setClock(monday.plusHours(20));
        booking.withdrawProposal(center.getId(), request.getId());
        Appointment back = reload(request);
        assertEquals(AppointmentStatus.PENDING, back.getStatus());
        assertEquals(monday.plusHours(32), back.getResponseDueAt());
    }

    @Test
    void theOwnerChoosesTheResponseWindowFromTheList() throws Exception {
        Long centerId = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter().getId();
        assertTrue(centers.findById(centerId).orElseThrow().isRequestResponseAuto(), "automático por defecto");

        mvc.perform(post("/worker/center/response-hours").with(csrf()).param("hours", "6")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();
        entityManager.clear();
        assertEquals(6, centers.findById(centerId).orElseThrow().getRequestResponseHours());
        assertFalse(centers.findById(centerId).orElseThrow().isRequestResponseAuto());

        mvc.perform(post("/worker/center/response-hours").with(csrf()).param("hours", "5")
                .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)));
        // Una trabajadora que no es la dueña no lo cambia
        mvc.perform(post("/worker/center/response-hours").with(csrf()).param("hours", "24")
                .with(TestUsers.as(users, "lucia.romero@cbelleza.com")));
        entityManager.flush();
        entityManager.clear();
        assertEquals(6, centers.findById(centerId).orElseThrow().getRequestResponseHours());

        mvc.perform(post("/worker/center/response-hours").with(csrf()).param("hours", "auto")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();
        entityManager.clear();
        assertTrue(centers.findById(centerId).orElseThrow().isRequestResponseAuto());
        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("Automático (ahora")));
    }

    /* ---------- Plazo automático: según lo que tarda de verdad el equipo ---------- */

    @Test
    void answeringARequestRecordsHowLongTheCenterTook() {
        Appointment accepted = request(monday.plusDays(1).withHour(10));
        Appointment rejected = request(monday.plusDays(1).withHour(11));
        Appointment proposed = request(monday.plusDays(1).withHour(12));
        Appointment expired = request(monday.plusDays(1).withHour(13));
        assertEquals(monday, accepted.getAwaitingSince());

        setClock(monday.plusMinutes(45));
        booking.reject(center.getId(), rejected.getId(), null);
        setClock(monday.plusHours(3));
        booking.approve(center.getId(), accepted.getId(), worker.getId(), null, null);
        booking.propose(center.getId(), proposed.getId(), worker.getId(), List.of(monday.plusDays(2).withHour(12).toString()), null);
        // Si se rechaza sola (2 h antes de la cita, el martes a las 11:00), cuenta todo lo que esperó
        setClock(monday.plusHours(27).plusMinutes(1));
        booking.expireRequests(center.getId());

        assertEquals(45, reload(rejected).getResponseMinutes());
        assertEquals(180, reload(accepted).getResponseMinutes());
        assertEquals(180, reload(proposed).getResponseMinutes());
        assertEquals(27 * 60 + 1, reload(expired).getResponseMinutes());
        assertNull(reload(accepted).getAwaitingSince());

        // Una propuesta que contesta la clienta no es tiempo del centro: no cambia lo apuntado
        Appointment back = reload(proposed);
        assertEquals(AppointmentStatus.PROPOSED, back.getStatus());
        booking.reject(center.getId(), back.getId(), null);
        assertEquals(180, reload(proposed).getResponseMinutes());
    }

    @Test
    void theAutomaticDeadlineFollowsHowFastTheTeamAnswers() {
        // Sin bastantes solicitudes contestadas, 12 h
        Appointment first = request(monday.plusDays(1).withHour(9));
        assertEquals(monday.plusHours(12), first.getResponseDueAt());
        booking.reject(center.getId(), first.getId(), null);

        // 10 contestadas en 2 h: 9 de cada 10 en menos de 2 h, con margen 2,5 h; nunca menos de 4 h
        List<Appointment> requests = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            requests.add(request(monday.plusDays(2).withHour(9).plusMinutes(30L * i)));
        }
        setClock(monday.plusHours(2));
        requests.forEach(app -> booking.approve(center.getId(), app.getId(), worker.getId(), null, null));

        Appointment next = request(monday.plusDays(3).withHour(10));
        assertEquals(monday.plusHours(2 + 4), next.getResponseDueAt());
        assertEquals(4, booking.responseHours(center));

        // Si tardan más, el plazo sube: 10 más contestadas en 8 h → 9 de cada 10 en menos de 8 h, 10 h
        List<Appointment> slow = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            slow.add(request(monday.plusDays(4).withHour(9).plusMinutes(30L * i)));
        }
        setClock(monday.plusHours(10));
        slow.forEach(app -> booking.approve(center.getId(), app.getId(), worker.getId(), null, null));
        assertEquals(10, booking.responseHours(center));

        // Elegido a mano, manda lo elegido
        center.setRequestResponseAuto(false);
        center.setRequestResponseHours(24);
        assertEquals(24, booking.responseHours(center));
    }

    /* ---------- FN3: antelación mínima para reservar desde la web ---------- */

    @Test
    void existingCentersHaveNoMinimumNotice() {
        Long centerId = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter().getId();
        assertEquals(0, centers.findById(centerId).orElseThrow().getMinNoticeHours());
        assertEquals(0, center.getMinNoticeHours());
        // Sin mínimo se puede pedir para dentro de 20 minutos
        setClock(monday.withHour(9).withMinute(10));
        assertEquals(AppointmentStatus.PENDING, request(monday.withHour(9).withMinute(30)).getStatus());
    }

    @Test
    void aClientCannotBookInsideTheMinimumNotice() {
        center.setMinNoticeHours(2);
        BusinessRuleException error = assertThrows(BusinessRuleException.class, () -> request(monday.withHour(9)));
        assertEquals("Este centro acepta reservas con al menos 2 h de antelación. Elige una hora más adelante.", error.getMessage());
        assertThrows(BusinessRuleException.class, () -> request(monday.withHour(9).withMinute(30)));
        assertEquals(AppointmentStatus.PENDING, request(monday.withHour(10)).getStatus(), "Justo 2 h después sí");
    }

    @Test
    void aClientCannotMoveHerAppointmentInsideTheMinimumNotice() {
        Appointment request = request(monday.plusDays(2).withHour(10));
        center.setMinNoticeHours(4);
        User client = request.getClient();
        assertThrows(BusinessRuleException.class,
                () -> booking.rescheduleByClient(client.getId(), request.getId(), null, monday.withHour(11)));
        Appointment moved = booking.rescheduleByClient(client.getId(), request.getId(), null, monday.withHour(12));
        assertEquals(monday.withHour(12), moved.getDateTime());
        // Sigue siendo una solicitud: plazo nuevo desde ahora, 2 h antes de la cita nueva
        assertEquals(monday.withHour(10), moved.getResponseDueAt());
    }

    @Test
    void theTeamIsNotLimitedByTheMinimumNotice() {
        center.setMinNoticeHours(48);
        Appointment created = booking.createByWorker(center.getId(), worker.getId(), new WorkerAppointmentForm(null,
                "Marta Gil", "612 345 678", null, treatment.getId(), monday.withHour(9).toString(), worker.getId(), null, false));
        assertEquals(AppointmentStatus.CONFIRMED, created.getStatus());
    }

    @Test
    void freeSlotsAndFirstSlotRespectTheMinimumNotice() throws Exception {
        center.setMinNoticeHours(4);
        AgendaAvailabilityService.Availability free = availability.availability(center.getId());
        assertTrue(free.occupied().contains(monday.withHour(9).toString()));
        assertTrue(free.occupied().contains(monday.withHour(11).withMinute(30).toString()));
        assertFalse(free.occupied().contains(monday.withHour(12).toString()));
        assertEquals(monday, free.now());
        assertEquals(4, free.minNoticeHours());

        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals(monday.withHour(12), availability.firstFreeSlot(center, hours).orElseThrow());

        // El selector recibe «ahora» con la hora del centro y la antelación mínima
        mvc.perform(get("/api/centers/" + center.getId() + "/availability"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.now", is(monday.toString())))
                .andExpect(jsonPath("$.minNoticeHours", is(4)));
    }

    @Test
    void theOwnerChoosesTheMinimumNoticeFromTheList() throws Exception {
        Long centerId = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter().getId();
        mvc.perform(post("/worker/center/min-notice").with(csrf()).param("hours", "24")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is3xxRedirection());
        assertEquals(24, centers.findById(centerId).orElseThrow().getMinNoticeHours());

        mvc.perform(post("/worker/center/min-notice").with(csrf()).param("hours", "3")
                .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)));
        mvc.perform(post("/worker/center/min-notice").with(csrf()).param("hours", "0")
                .with(TestUsers.as(users, "lucia.romero@cbelleza.com")));
        entityManager.clear();
        assertEquals(24, centers.findById(centerId).orElseThrow().getMinNoticeHours());
    }

    /* ---------- Ayudas ---------- */

    /**
     * Una clienta nueva con cuenta (los correos solo llevan botones a quien puede entrar) pide cita en el centro del
     * test; cada una la suya, así no choca con el tope de solicitudes.
     */
    private Appointment request(LocalDateTime start) {
        User client = users.save(User.builder().name("Clienta " + UUID.randomUUID().toString().substring(0, 8))
                .email(UUID.randomUUID() + "@ejemplo.com").password("sin-uso").role(Role.CLIENT).build());
        return booking.requestBooking(client.getId(), center.getId(), treatment.getId(), start);
    }

    private Appointment reload(Appointment app) {
        return appointments.findById(app.getId()).orElseThrow();
    }

    private void setClock(LocalDateTime madridTime) {
        clock.set(madridTime.atZone(MADRID).toInstant());
    }

    /** Correos enviados a esa dirección (el EmailGateway va simulado). */
    private List<EmailMessage> sentTo(String address) {
        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        try {
            verify(emailGateway, atLeastOnce()).send(captor.capture());
        } catch (AssertionError none) {
            return List.of();
        }
        return captor.getAllValues().stream().filter(m -> m.to().equalsIgnoreCase(address)).toList();
    }

    /** Reloj que los tests mueven: comparte el instante con sus copias en otras zonas horarias (CenterClock). */
    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;
        private final ZoneId zone;

        MutableClock(AtomicReference<Instant> now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @SuppressWarnings("unused")
        void advance(Duration duration) {
            now.set(now.get().plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId other) {
            return new MutableClock(now, other);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
