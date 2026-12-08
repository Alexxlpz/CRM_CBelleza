package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.forms.WorkerAppointmentForm;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService.CalendarSyncStatus;
import com.alexxlpz.crm_cbelleza.mail.AppointmentMailService;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.AppointmentService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.DashboardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sesión S1: «Añadir al calendario» en «Mis citas» y en los correos de cita confirmada, y «WhatsApp» con el saludo
 * escrito en la ficha, la agenda, «Hoy» y «Por aprobar».
 */
@SpringBootTest(properties = "crm.site-url=" + CalendarAndWhatsAppTests.SITE)
@AutoConfigureMockMvc
@Transactional
class CalendarAndWhatsAppTests {

    /** Con la dirección de la web los correos llevan enlaces a «Mis citas» (sin ella no se podría ver si faltan). */
    static final String SITE = "https://cuquora.test";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private BookingService booking;
    @Autowired
    private AppointmentMailService mail;
    @Autowired
    private DashboardService dashboard;
    @Autowired
    private AppointmentService appointmentService;

    @MockitoBean
    private EmailGateway emailGateway;
    @MockitoBean
    private GoogleCalendarService googleCalendar;

    private User sofia;
    private User carlos;
    private Center center;

    @BeforeEach
    void setUp() {
        sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        when(googleCalendar.status(any())).thenReturn(new CalendarSyncStatus(true, false, null));
    }

    private Appointment request(int weeksAhead) {
        Treatment treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> t.getDuration() <= 60).findFirst().orElseThrow();
        LocalDate day = LocalDate.now().plusWeeks(weeksAhead).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        return booking.requestBooking(sofia.getId(), center.getId(), treatment.getId(), LocalDateTime.of(day, LocalTime.of(10, 0)));
    }

    private Appointment confirmed(int weeksAhead) {
        Appointment app = request(weeksAhead);
        booking.approve(center.getId(), app.getId(), carlos.getId(), null, null);
        return app;
    }

    private void sofiaConnectedGoogleCalendar() {
        when(googleCalendar.status(eq(sofia.getId()))).thenReturn(new CalendarSyncStatus(true, true, "sofia@gmail.com"));
    }

    /* ---------- «Mis citas» ---------- */

    @Test
    void confirmedAppointmentDownloadsAsIcs() throws Exception {
        Appointment app = confirmed(60);
        mvc.perform(get("/client/appointments/" + app.getId() + "/calendario.ics").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/calendar")))
                .andExpect(header().string("Content-Disposition", startsWith("attachment; filename=\"cita-")))
                .andExpect(content().string(containsString("UID:cita-" + app.getId() + "@cuquora.com\r\n")))
                .andExpect(content().string(containsString("METHOD:PUBLISH\r\n")));
    }

    @Test
    void aRequestStillPendingHasNoFile() throws Exception {
        Appointment app = request(61);
        mvc.perform(get("/client/appointments/" + app.getId() + "/calendario.ics").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isNotFound());
    }

    @Test
    void myAppointmentsOffersTheCalendarOnlyForConfirmedOnes() throws Exception {
        Appointment confirmed = confirmed(62);
        Appointment pending = request(63);
        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/client/appointments/" + confirmed.getId() + "/calendario.ics")))
                .andExpect(content().string(containsString("data-calendar-google=\"https://calendar.google.com/calendar/render?action=TEMPLATE&amp;text=")))
                .andExpect(content().string(containsString("id=\"calendarModal\"")))
                .andExpect(content().string(not(containsString("/client/appointments/" + pending.getId() + "/calendario.ics"))));
    }

    @Test
    void withGoogleCalendarConnectedItSaysItIsAlreadyThere() throws Exception {
        Appointment app = confirmed(64);
        app.setClientGoogleEventId("evento-de-google");
        sofiaConnectedGoogleCalendar();
        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("En tu Google Calendar")))
                .andExpect(content().string(not(containsString("/client/appointments/" + app.getId() + "/calendario.ics"))));
    }

    @Test
    void ifTheCopyToGoogleCalendarIsMissingItStillOffersTheLink() throws Exception {
        Appointment app = confirmed(65);
        sofiaConnectedGoogleCalendar();
        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/client/appointments/" + app.getId() + "/calendario.ics")))
                .andExpect(content().string(not(containsString("En tu Google Calendar"))))
                // Ya lo tiene conectado: la hoja no le invita a conectarlo
                .andExpect(content().string(not(containsString("activarlo en tu perfil"))));
    }

    @Test
    void theCalendarLinkSaysWhichAppointmentItIs() throws Exception {
        Appointment app = confirmed(66);
        String label = appointmentService.friendlyDates(List.of(app)).get(app.getId());
        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(content().string(containsString("aria-label=\"Añadir al calendario: " + app.getTreatment().getName()
                        .replace("&", "&amp;") + " · " + label + "\"")))
                .andExpect(content().string(containsString("activarlo en tu perfil")));
    }

    /* ---------- Correos ---------- */

    private EmailMessage toSofia(List<EmailMessage> sent) {
        return sent.stream().filter(m -> m.to().equals(sofia.getEmail())).findFirst().orElseThrow();
    }

    private boolean nothingToSofia(List<EmailMessage> sent) {
        return sent.stream().noneMatch(m -> m.to().equals(sofia.getEmail()));
    }

    private List<EmailMessage> sentFor(Appointment app, AppointmentChange change) {
        clearInvocations(emailGateway);
        mail.notifyChange(app.getId(), change);
        ArgumentCaptor<EmailMessage> sent = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailGateway, atLeastOnce()).send(sent.capture());
        return sent.getAllValues();
    }

    @Test
    void confirmationEmailCarriesTheAppointmentForTheCalendar() {
        Appointment app = confirmed(65);
        EmailMessage toClient = sentFor(app, AppointmentChange.CONFIRMED).stream()
                .filter(m -> m.to().equals(sofia.getEmail())).findFirst().orElseThrow();

        assertEquals(1, toClient.attachments().size());
        EmailMessage.Attachment ics = toClient.attachments().getFirst();
        assertTrue(ics.fileName().endsWith(".ics"), ics.fileName());
        assertTrue(ics.contentType().startsWith("text/calendar"), ics.contentType());
        assertTrue(new String(ics.content(), StandardCharsets.UTF_8).contains("UID:cita-" + app.getId() + "@cuquora.com"));
        assertTrue(toClient.htmlBody().contains("Añadir a Google Calendar"), toClient.htmlBody());
        // Sin punto tras el enlace: en texto plano quedaría pegado a la dirección
        assertTrue(toClient.htmlBody().contains("Añadir a Google Calendar</a><br>"), toClient.htmlBody());
        assertTrue(toClient.htmlBody().contains(SITE + "/client/appointments"), toClient.htmlBody());
    }

    /* ---------- Lo que cambia la propia clienta: el correo solo lleva la cita a su calendario ---------- */

    @Test
    void acceptingAProposalSendsHerTheCalendar() {
        Appointment app = confirmed(70);
        EmailMessage toClient = toSofia(sentFor(app, AppointmentChange.PROPOSAL_ACCEPTED));
        assertEquals(1, toClient.attachments().size());
        assertTrue(toClient.htmlBody().contains("Has elegido el"), toClient.htmlBody());
    }

    @Test
    void movingHerConfirmedAppointmentSendsTheNewTime() {
        Appointment app = confirmed(71);
        EmailMessage toClient = toSofia(sentFor(app, AppointmentChange.RESCHEDULED_BY_CLIENT));
        assertEquals(1, toClient.attachments().size());
        assertTrue(toClient.htmlBody().contains("bórrala para que no te quede repetida"), toClient.htmlBody());
        // El centro mueve la cita: el mismo aviso para que no le quede la de antes
        assertTrue(toSofia(sentFor(app, AppointmentChange.RESCHEDULED)).htmlBody().contains("bórrala para que no te quede repetida"));
    }

    @Test
    void noOwnChangeEmailForARequestOrWithGoogleCalendar() {
        assertTrue(nothingToSofia(sentFor(request(72), AppointmentChange.RESCHEDULED_BY_CLIENT)));
        Appointment app = confirmed(73);
        sofiaConnectedGoogleCalendar();
        assertTrue(nothingToSofia(sentFor(app, AppointmentChange.RESCHEDULED_BY_CLIENT)));
        assertTrue(nothingToSofia(sentFor(app, AppointmentChange.PROPOSAL_ACCEPTED)));
    }

    @Test
    void cancellingAConfirmedAppointmentRemindsHerToRemoveIt() throws Exception {
        Appointment app = confirmed(74);
        mvc.perform(post("/client/appointments/" + app.getId() + "/cancel").with(csrf()).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(flash().attribute("successMessage", "Cita anulada. Hemos avisado al centro. Si la guardaste en tu calendario, bórrala de allí."));
        Appointment pending = request(75);
        mvc.perform(post("/client/appointments/" + pending.getId() + "/cancel").with(csrf()).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(flash().attribute("successMessage", "Cita anulada. Hemos avisado al centro."));
    }

    @Test
    void clientWithoutAccountGetsThePhoneInsteadOfMyAppointments() {
        Treatment treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> t.getDuration() <= 60).findFirst().orElseThrow();
        LocalDate day = LocalDate.now().plusWeeks(76).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        Appointment app = booking.createByWorker(center.getId(), carlos.getId(), new WorkerAppointmentForm(null, "Marta Ruiz",
                "699888777", "marta.ruiz@example.com", treatment.getId(), LocalDateTime.of(day, LocalTime.of(10, 0)).toString(),
                carlos.getId(), null, null));
        EmailMessage toMarta = sentFor(app, AppointmentChange.CREATED_BY_CENTER).stream()
                .filter(m -> m.to().equals("marta.ruiz@example.com")).findFirst().orElseThrow();
        // No puede entrar en «Mis citas»: ni botón ni enlace en el evento, y sí el teléfono del centro
        assertTrue(!toMarta.htmlBody().contains("/client/appointments") && !toMarta.htmlBody().contains("client%2Fappointments"),
                toMarta.htmlBody());
        String ics = new String(toMarta.attachments().getFirst().content(), StandardCharsets.UTF_8).replace("\r\n ", "");
        assertTrue(ics.contains("llama al centro: " + center.getPhone()), ics);
        assertTrue(!ics.contains("/client/appointments"), ics);
    }

    @Test
    void requestEmailsHaveNoCalendar() {
        Appointment app = request(66);
        sentFor(app, AppointmentChange.REQUESTED).forEach(m -> {
            assertTrue(m.attachments().isEmpty(), m.subject());
            assertTrue(!m.htmlBody().contains("Añadir a Google Calendar"), m.subject());
        });
    }

    @Test
    void noFileIfTheAppointmentIsAlreadyInHerGoogleCalendar() {
        Appointment app = confirmed(67);
        sofiaConnectedGoogleCalendar();
        EmailMessage toClient = sentFor(app, AppointmentChange.CONFIRMED).stream()
                .filter(m -> m.to().equals(sofia.getEmail())).findFirst().orElseThrow();
        assertTrue(toClient.attachments().isEmpty());
        assertTrue(!toClient.htmlBody().contains("Añadir a Google Calendar"));
    }

    @Test
    void cancellationEmailRemindsToRemoveItFromTheCalendar() {
        Appointment app = confirmed(69);
        EmailMessage toClient = sentFor(app, AppointmentChange.CANCELLED_BY_CENTER).stream()
                .filter(m -> m.to().equals(sofia.getEmail())).findFirst().orElseThrow();
        assertTrue(toClient.htmlBody().contains("Si la guardaste en tu calendario, bórrala de allí."), toClient.htmlBody());
        assertTrue(toClient.attachments().isEmpty());

        // Con Google Calendar conectado se borra sola: no hace falta decírselo
        sofiaConnectedGoogleCalendar();
        EmailMessage synced = sentFor(app, AppointmentChange.CANCELLED_BY_CENTER).stream()
                .filter(m -> m.to().equals(sofia.getEmail())).findFirst().orElseThrow();
        assertTrue(!synced.htmlBody().contains("bórrala de allí"), synced.htmlBody());
    }

    /* ---------- WhatsApp ---------- */

    @Test
    void clientFileHasWhatsAppWithAGreeting() throws Exception {
        // El texto depende de su próxima cita (lo prueba CalendarAndWhatsAppLinksTest); aquí, que el enlace sale
        mvc.perform(get("/worker/clients/" + sofia.getId()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"https://wa.me/34600111222?text=Hola%2C%20Sof%C3%ADa.%20")))
                .andExpect(content().string(containsString("aria-label=\"Escribir por WhatsApp a Sofía Martínez\"")));
    }

    @Test
    void requestsToApproveAndTheAgendaHaveWhatsApp() {
        Appointment app = request(68);
        DashboardService.PendingRequest pending = dashboard.pendingFor(center).stream()
                .filter(r -> r.id().equals(app.getId())).findFirst().orElseThrow();
        assertNotNull(pending.whatsAppUrl());
        assertTrue(pending.whatsAppUrl().startsWith("https://wa.me/34600111222?text=Hola%2C%20Sof%C3%ADa."), pending.whatsAppUrl());
        assertTrue(pending.whatsAppUrl().contains("hemos%20recibido%20tu%20solicitud"), pending.whatsAppUrl());

        String agenda = appointmentService.getCalendarAppointment(center.getId(), app.getId()).getWhatsAppUrl();
        assertEquals(pending.whatsAppUrl(), agenda);
    }

    @Test
    void theAgendaKnowsWhetherTheClientGetsEmails() {
        // Tras un cambio, la agenda dice si le ha llegado un correo o si hay que avisarle por WhatsApp
        Appointment withAccount = confirmed(69);
        assertTrue(appointmentService.getCalendarAppointment(center.getId(), withAccount.getId()).isClientGetsEmail());
        Treatment treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> t.getDuration() <= 60).findFirst().orElseThrow();
        LocalDate day = LocalDate.now().plusWeeks(77).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        Appointment phoneOnly = booking.createByWorker(center.getId(), carlos.getId(), new WorkerAppointmentForm(null, "Marta Ruiz",
                "699888777", null, treatment.getId(), LocalDateTime.of(day, LocalTime.of(10, 0)).toString(), carlos.getId(), null, null));
        var dto = appointmentService.getCalendarAppointment(center.getId(), phoneOnly.getId());
        assertFalse(dto.isClientGetsEmail());
        assertNotNull(dto.getWhatsAppUrl());
    }

    @Test
    void todayAndRequestsHaveCallAndWhatsAppButtons() throws Exception {
        request(78);
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"contact-buttons\"")))
                .andExpect(content().string(containsString("aria-label=\"Llamar a Sofía Martínez, ")));
    }
}
