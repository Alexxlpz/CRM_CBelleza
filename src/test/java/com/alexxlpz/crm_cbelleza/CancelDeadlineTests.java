package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.AccountPrivacyService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.SecureTokens;
import com.alexxlpz.crm_cbelleza.services.UserService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Plazo mínimo para anular desde la web (Ajustes > Reservas): pasado el plazo, una cita confirmada ya no se anula desde
 * «Mis citas» ni con «No puedo ir» del recordatorio; hay que llamar al centro. Centro Histórico: Carlos (dueño), Lucía
 * y la clienta Sofía.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CancelDeadlineTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private CenterService centerService;
    @Autowired
    private BookingService bookingService;
    @Autowired
    private UserService userService;
    @Autowired
    private AccountPrivacyService accountPrivacy;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private Clock clock;
    @Autowired
    private EntityManager entityManager;

    private User sofia;
    private Center center;
    private Treatment treatment;

    @BeforeEach
    void setUp() {
        User carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        treatment = treatments.findByCenterId(center.getId()).getFirst();
    }

    /* ---------- Tarea 1: el ajuste ---------- */

    @Test
    void centersLetClientsCancelUntilTheAppointmentStartsByDefault() {
        assertEquals(0, center.getClientCancelHours(), "Los centros que ya existían siguen como antes");
        Center fresh = centers.saveAndFlush(Center.builder().name("Centro nuevo").address("Calle Mayor 1, 28013 Madrid").build());
        assertEquals(0, centers.findById(fresh.getId()).orElseThrow().getClientCancelHours());
    }

    @Test
    void theOwnerPicksTheDeadlineFromTheList() {
        centerService.setClientCancelHours(center.getId(), 24);
        assertEquals(24, centers.findById(center.getId()).orElseThrow().getClientCancelHours());

        BusinessRuleException error = assertThrows(BusinessRuleException.class,
                () -> centerService.setClientCancelHours(center.getId(), 5));
        assertEquals("Elige uno de los plazos de la lista.", error.getMessage());
        assertThrows(BusinessRuleException.class, () -> centerService.setClientCancelHours(center.getId(), -1));
        assertEquals(24, centers.findById(center.getId()).orElseThrow().getClientCancelHours());
    }

    /* ---------- Tarea 2: la regla al anular ---------- */

    @Test
    void insideTheDeadlineAConfirmedAppointmentIsNotCancelledFromTheWeb() {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(3), AppointmentStatus.CONFIRMED);

        BusinessRuleException error = assertThrows(BusinessRuleException.class,
                () -> bookingService.cancelByClient(sofia.getId(), app.getId()));
        assertEquals("Solo se puede anular desde la web hasta 24 h antes de la cita. Llama a " + center.getName()
                + " para anularla.", error.getMessage());
        assertEquals(AppointmentStatus.CONFIRMED, reload(app).getStatus());
        assertEquals(error.getMessage(), bookingService.clientCancelProblem(reload(app)).orElseThrow());
    }

    @Test
    void beforeTheDeadlineItIsCancelledAsUsual() {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(25), AppointmentStatus.CONFIRMED);
        assertTrue(bookingService.clientCancelProblem(app).isEmpty());

        bookingService.cancelByClient(sofia.getId(), app.getId());
        assertEquals(AppointmentStatus.CANCELLED, reload(app).getStatus());
    }

    @Test
    void aRequestNotYetAcceptedCanAlwaysBeWithdrawn() {
        centerService.setClientCancelHours(center.getId(), 48);
        Appointment app = appointment(inHours(3), AppointmentStatus.PENDING);
        assertTrue(bookingService.clientCancelProblem(app).isEmpty());

        bookingService.cancelByClient(sofia.getId(), app.getId());
        assertEquals(AppointmentStatus.CANCELLED, reload(app).getStatus());
    }

    @Test
    void withoutADeadlineItCanBeCancelledUntilItStarts() {
        Appointment app = appointment(inHours(1), AppointmentStatus.CONFIRMED);
        assertTrue(bookingService.clientCancelProblem(app).isEmpty());

        bookingService.cancelByClient(sofia.getId(), app.getId());
        assertEquals(AppointmentStatus.CANCELLED, reload(app).getStatus());
    }

    @Test
    void anAppointmentThatHasStartedSaysItCanNoLongerBeCancelled() {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(-1), AppointmentStatus.CONFIRMED);
        assertEquals("Esta cita ya no se puede anular.", bookingService.clientCancelProblem(app).orElseThrow());
    }

    /* ---------- Tarea 3: borrar la cuenta ---------- */

    @Test
    void deletingTheAccountCancelsItsAppointmentsEvenInsideTheDeadline() {
        centerService.setClientCancelHours(center.getId(), 24);
        User nora = userService.createUser("Nora Plazo", "nora.plazo@gmail.com", "+34 611 222 444", "Privada2026!", Role.CLIENT, null);
        Appointment soon = appointment(inHours(3), AppointmentStatus.CONFIRMED, nora);

        accountPrivacy.deleteClientAccount(nora.getId(), "Privada2026!");

        assertTrue(users.findById(nora.getId()).orElseThrow().isDeleted());
        assertEquals(AppointmentStatus.CANCELLED, reload(soon).getStatus(), "el hueco queda libre aunque falten 3 h");
    }

    /* ---------- Tarea 4: «No puedo ir» del recordatorio ---------- */

    @Test
    void insideTheDeadlineTheReminderLinkSaysToCallTheCenter() throws Exception {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(3), AppointmentStatus.CONFIRMED);
        String token = attendanceLink(app);

        mvc.perform(get("/cita/" + token).param("respuesta", "no-puedo-ir"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Faltan menos de 24 h para tu cita")))
                .andExpect(content().string(containsString("href=\"tel:+34910111222\"")))
                .andExpect(content().string(containsString("Llamar al centro")))
                .andExpect(content().string(not(containsString("/cita/" + token + "/anular"))));

        mvc.perform(post("/cita/" + token + "/anular").with(csrf()))
                .andExpect(redirectedUrl("/cita/" + token))
                .andExpect(flash().attribute("errorMessage", containsString("Llama a " + center.getName())));
        assertEquals(AppointmentStatus.CONFIRMED, reload(app).getStatus());
    }

    @Test
    void afterConfirmingInsideTheDeadlineTheLinkNoLongerOffersToCancel() throws Exception {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(3), AppointmentStatus.CONFIRMED);
        String token = attendanceLink(app);
        mvc.perform(post("/cita/" + token + "/confirmar").with(csrf())).andExpect(redirectedUrl("/cita/" + token));

        mvc.perform(get("/cita/" + token))
                .andExpect(content().string(containsString("Cita confirmada")))
                .andExpect(content().string(containsString("Si al final no puedes, llama al centro")))
                .andExpect(content().string(not(containsString("/cita/" + token + "/anular"))));
    }

    @Test
    void beforeTheDeadlineTheReminderLinkStillCancels() throws Exception {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(30), AppointmentStatus.CONFIRMED);
        String token = attendanceLink(app);

        mvc.perform(get("/cita/" + token).param("respuesta", "no-puedo-ir"))
                .andExpect(content().string(containsString("/cita/" + token + "/anular")))
                .andExpect(content().string(not(containsString("Faltan menos de"))));
        mvc.perform(post("/cita/" + token + "/anular").with(csrf()))
                .andExpect(flash().attribute("successMessage", containsString("Cita anulada")));
        assertEquals(AppointmentStatus.CANCELLED, reload(app).getStatus());
    }

    /* ---------- Tarea 5: «Mis citas» ---------- */

    @Test
    void insideBothDeadlinesMyAppointmentsSaysToCallToChangeOrCancel() throws Exception {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(3), AppointmentStatus.CONFIRMED);

        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/client/appointments/" + app.getId() + "/cancel"))))
                .andExpect(content().string(containsString("Para cambiar la hora o anular, llama a")));
    }

    @Test
    void whenOnlyTheCancelDeadlineHasPassedItCanStillBeMovedButNotCancelled() throws Exception {
        centerService.setClientRescheduleHours(center.getId(), 2);
        centerService.setClientCancelHours(center.getId(), 48);
        Appointment app = appointment(inHours(30), AppointmentStatus.CONFIRMED);

        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(content().string(containsString("/client/appointments/" + app.getId() + "/cambiar")))
                .andExpect(content().string(not(containsString("/client/appointments/" + app.getId() + "/cancel"))))
                .andExpect(content().string(containsString("Para anular, llama a")));
    }

    @Test
    void beforeTheDeadlineMyAppointmentsKeepsTheCancelButton() throws Exception {
        centerService.setClientCancelHours(center.getId(), 24);
        Appointment app = appointment(inHours(30), AppointmentStatus.CONFIRMED);

        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(content().string(containsString("/client/appointments/" + app.getId() + "/cancel")));
    }

    /* ---------- Tarea 6: Ajustes > Reservas ---------- */

    @Test
    void theOwnerChoosesTheDeadlineInBookingSettings() throws Exception {
        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Anulaciones por el cliente")))
                .andExpect(content().string(containsString("id=\"cancelHours\"")))
                .andExpect(content().string(containsString("Tus clientes pueden anular su cita desde la web hasta que empieza.")));

        mvc.perform(post("/worker/center/cancel-hours").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("hours", "24"))
                .andExpect(redirectedUrl("/worker/center/reservas"))
                .andExpect(flash().attribute("bookingsMessage",
                        "Guardado: tus clientes podrán anular sus citas desde la web hasta 24 h antes. Después tendrán que llamaros."));
        assertEquals(24, centers.findById(center.getId()).orElseThrow().getClientCancelHours());

        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(content().string(containsString("Tus clientes pueden anular su cita desde la web hasta 24 h antes. Después tienen que llamaros.")));
    }

    @Test
    void onlyTheOwnerChangesTheDeadline() throws Exception {
        mvc.perform(post("/worker/center/cancel-hours").with(csrf()).with(TestUsers.as(users, "lucia.romero@cbelleza.com"))
                        .param("hours", "48"))
                .andExpect(redirectedUrl("/worker/center"));
        assertEquals(0, centers.findById(center.getId()).orElseThrow().getClientCancelHours());

        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, "lucia.romero@cbelleza.com")))
                .andExpect(content().string(not(containsString("id=\"cancelHours\""))));
    }

    /* ---------- Tarea 7: antes de reservar ---------- */

    @Test
    void theBookingFormSaysUntilWhenItCanBeCancelled() throws Exception {
        String page = "/client/centers/" + centerService.shortSlug(center);
        mvc.perform(get(page).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Podrás anularla desde «Mis citas»"))));

        centerService.setClientCancelHours(center.getId(), 24);
        mvc.perform(get(page).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(content().string(containsString("Podrás anularla desde «Mis citas» hasta 24 h antes. Después, llama al centro.")));
    }

    /* ---------- Ayudas ---------- */

    /** El enlace «Confirmo / No puedo ir» del recordatorio, como lo deja AppointmentMailService. */
    private String attendanceLink(Appointment app) {
        String token = SecureTokens.newToken();
        appointments.setAttendanceToken(app.getId(), SecureTokens.hash(token));
        entityManager.flush();
        entityManager.clear();
        return token;
    }

    private LocalDateTime inHours(int hours) {
        return CenterClock.now(clock, center).plusHours(hours).withSecond(0).withNano(0);
    }

    private Appointment appointment(LocalDateTime at, AppointmentStatus status) {
        return appointment(at, status, sofia);
    }

    private Appointment appointment(LocalDateTime at, AppointmentStatus status, User client) {
        return appointments.saveAndFlush(Appointment.builder()
                .dateTime(at)
                .treatment(treatment)
                .center(center)
                .client(client)
                .status(status)
                .price(treatment.getPrice())
                .workerMessage("")
                .createdAt(LocalDateTime.now(clock))
                .build());
    }

    private Appointment reload(Appointment app) {
        return appointments.findById(app.getId()).orElseThrow();
    }
}
