package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService.CalendarSyncStatus;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService;
import com.alexxlpz.crm_cbelleza.mail.AppointmentMailService;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.SecureTokens;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sesión S2: «Confirmo» y «No puedo ir» en el recordatorio de las 24 h. El enlace no pide iniciar sesión, la página pide
 * pulsar otra vez (los antivirus del correo abren los enlaces), «Confirmo» lo marca la agenda y «No puedo ir» anula
 * la cita como si la anulara la clienta desde «Mis citas».
 * <p>Mismas propiedades y simulacros que {@link CalendarAndWhatsAppTests}: comparten el contexto de Spring.
 */
@SpringBootTest(properties = "crm.site-url=" + CalendarAndWhatsAppTests.SITE)
@AutoConfigureMockMvc
@Transactional
class AttendanceTests {

    private static final Pattern LINK = Pattern.compile(Pattern.quote(CalendarAndWhatsAppTests.SITE)
            + "/cita/([A-Za-z0-9_-]{43})\\?respuesta=voy");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private AppointmentMailService mail;
    @Autowired
    private BookingService booking;
    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private EmailGateway emailGateway;
    @MockitoBean
    private GoogleCalendarService googleCalendar;

    private User sofia;
    private User carlos;
    private Center center;
    private Treatment treatment;

    @BeforeEach
    void setUp() {
        sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        treatment = treatments.findByCenterId(center.getId()).getFirst();
        when(googleCalendar.status(any())).thenReturn(new CalendarSyncStatus(true, false, null));
    }

    /** Cita confirmada de Sofía dentro de {@code hours} horas (hora del centro), lista para el recordatorio. */
    private Appointment confirmedInHours(int hours) {
        return appointments.saveAndFlush(Appointment.builder()
                .dateTime(CenterClock.now(Clock.systemDefaultZone(), center).plusHours(hours).withMinute(7).withSecond(0).withNano(0))
                .treatment(treatment)
                .center(center)
                .client(sofia)
                .worker(carlos)
                .status(AppointmentStatus.CONFIRMED)
                .price(treatment.getPrice())
                .workerMessage("")
                .createdAt(LocalDateTime.now())
                .build());
    }

    /** Manda los recordatorios y devuelve el enlace secreto del de esta cita. */
    private String remind(Appointment app) {
        Mockito.clearInvocations(emailGateway);
        mail.sendReminders();
        forgetLoadedAppointments();
        String html = reminderTo(app).htmlBody();
        Matcher link = LINK.matcher(html);
        assertTrue(link.find(), "el recordatorio lleva «Confirmo que voy»");
        return link.group(1);
    }

    private EmailMessage reminderTo(Appointment app) {
        ArgumentCaptor<EmailMessage> sent = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailGateway, Mockito.atLeast(0)).send(sent.capture());
        String time = app.getDateTime().toLocalTime().toString();
        return sent.getAllValues().stream()
                .filter(m -> m.to().equals(sofia.getEmail()) && m.subject().startsWith("Recordatorio")
                        && m.subject().contains(" a las " + time + ", "))
                .findFirst().orElseThrow();
    }

    /**
     * El recordatorio apunta el enlace con un UPDATE directo, que no toca las citas ya cargadas en esta transacción
     * (en la web cada petición carga las suyas): se olvidan para leer lo que hay en la base de datos.
     */
    private void forgetLoadedAppointments() {
        entityManager.flush();
        entityManager.clear();
    }

    /** Como lo escribe Thymeleaf: solo {@code & < > " '} pasan a entidades; las tildes van tal cual. */
    private static String html(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }

    private Appointment reload(Appointment app) {
        return appointments.findById(app.getId()).orElseThrow();
    }

    @Test
    void reminderCarriesConfirmAndCancelLinksAndOnlyTheirFingerprintIsSaved() {
        Appointment app = confirmedInHours(5);
        String token = remind(app);

        String html = reminderTo(app).htmlBody();
        assertTrue(html.contains("/cita/" + token + "?respuesta=no-puedo-ir"), "y «No puedo ir»");
        assertTrue(html.contains("Confirmo que voy"));
        assertFalse(html.contains("Ver o anular mi cita"), "los dos botones sustituyen al de siempre");
        assertEquals(SecureTokens.hash(token), reload(app).getAttendanceTokenHash());
    }

    @Test
    void theLinkOpensAPageThatAsksAgainWithoutLoggingIn() throws Exception {
        Appointment app = confirmedInHours(5);
        String token = remind(app);

        mvc.perform(get("/cita/" + token).param("respuesta", "voy"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("¿Vienes a tu cita?")))
                .andExpect(content().string(containsString(html(treatment.getName()))))
                .andExpect(content().string(containsString("Confirmo que voy")));
        mvc.perform(get("/cita/" + token).param("respuesta", "no-puedo-ir"))
                .andExpect(content().string(containsString("¿Anulamos tu cita?")))
                .andExpect(content().string(containsString("Anular mi cita")));
        // Abrir el enlace no cambia nada (lo abren también los antivirus del correo)
        assertNull(reload(app).getAttendanceConfirmedAt());
        assertEquals(AppointmentStatus.CONFIRMED, reload(app).getStatus());
    }

    @Test
    void confirmingMarksTheAgenda() throws Exception {
        Appointment app = confirmedInHours(5);
        String token = remind(app);
        String day = app.getDateTime().toLocalDate().toString();
        String nextDay = app.getDateTime().toLocalDate().plusDays(1).toString();
        String jsonFlag = "$.appointments[?(@.id == " + app.getId() + ")]";

        mvc.perform(get("/worker/calendar/data").param("desde", day).param("hasta", nextDay)
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(jsonPath(jsonFlag + ".attendanceAwaited", contains(true)))
                .andExpect(jsonPath(jsonFlag + ".attendanceConfirmed", contains(false)));

        mvc.perform(post("/cita/" + token + "/confirmar").with(csrf()))
                .andExpect(redirectedUrl("/cita/" + token))
                .andExpect(flash().attribute("successMessage", "Gracias por confirmar. Te esperamos."));
        assertNotNull(reload(app).getAttendanceConfirmedAt());

        mvc.perform(get("/worker/calendar/data").param("desde", day).param("hasta", nextDay)
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(jsonPath(jsonFlag + ".attendanceConfirmed", contains(true)))
                .andExpect(jsonPath(jsonFlag + ".attendanceAwaited", contains(false)));
        mvc.perform(get("/cita/" + token))
                .andExpect(content().string(containsString("Cita confirmada")))
                .andExpect(content().string(not(containsString("Confirmo que voy"))));
    }

    @Test
    void cannotGoCancelsTheAppointmentAndTellsTheCenter() throws Exception {
        Appointment app = confirmedInHours(5);
        String token = remind(app);

        mvc.perform(post("/cita/" + token + "/anular").with(csrf()))
                .andExpect(redirectedUrl("/cita/" + token))
                .andExpect(flash().attribute("successMessage", "Cita anulada. Hemos avisado al centro y el hueco queda libre."));

        Appointment cancelled = reload(app);
        assertEquals(AppointmentStatus.CANCELLED, cancelled.getStatus());
        // El mismo cambio que anular desde «Mis citas»: la campana y el correo del centro salen de aquí
        assertEquals(AppointmentChange.CANCELLED_BY_CLIENT, cancelled.getLastChange());

        // Aún por venir: ve qué es lo que acaba de anular
        mvc.perform(get("/cita/" + token))
                .andExpect(content().string(containsString("Cita anulada")))
                .andExpect(content().string(containsString(html(treatment.getName()))));
        mvc.perform(post("/cita/" + token + "/confirmar").with(csrf()))
                .andExpect(flash().attribute("errorMessage", "Esta cita está anulada: ya no hace falta confirmarla."));
    }

    @Test
    void anAppointmentThatHasStartedCanNoLongerBeAnswered() throws Exception {
        Appointment app = confirmedInHours(-1);
        String token = SecureTokens.newToken();
        appointments.setAttendanceToken(app.getId(), SecureTokens.hash(token));
        forgetLoadedAppointments();

        // Pasada la hora, quien tenga el enlace (un correo reenviado) ya no ve qué tratamiento ni a qué hora
        mvc.perform(get("/cita/" + token))
                .andExpect(content().string(containsString("Esta cita ya ha pasado")))
                .andExpect(content().string(containsString(html(center.getName()))))
                .andExpect(content().string(not(containsString(html(treatment.getName())))))
                .andExpect(content().string(not(containsString("Te atiende"))));
        mvc.perform(post("/cita/" + token + "/confirmar").with(csrf()))
                .andExpect(flash().attribute("errorMessage", "Esta cita ya ha pasado."));
        mvc.perform(post("/cita/" + token + "/anular").with(csrf()))
                .andExpect(flash().attribute("errorMessage", "Esta cita ya no se puede anular."));
        assertNull(reload(app).getAttendanceConfirmedAt());
    }

    @Test
    void movingTheAppointmentForgetsTheAnswerButTheLinkShowsTheNewTime() throws Exception {
        Appointment app = confirmedInHours(5);
        LocalDateTime before = app.getDateTime();
        String token = remind(app);
        mvc.perform(post("/cita/" + token + "/confirmar"));

        // El centro la pasa a otro día (de noche: fuera de horario y sin nadie más a esa hora)
        LocalDateTime later = before.plusDays(3).withHour(22).withMinute(0);
        booking.reschedule(center.getId(), app.getId(), later.toString(), null, true);

        Appointment moved = reload(app);
        assertNull(moved.getAttendanceConfirmedAt(), "confirmó la hora de antes");
        assertNull(moved.getReminderSentAt(), "la hora nueva tendrá su recordatorio");
        // El correo que ya tiene sigue llevando a su cita, con la hora nueva y la de antes
        mvc.perform(get("/cita/" + token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("¿Vienes a tu cita?")))
                .andExpect(content().string(containsString("a las 22:00")))
                .andExpect(content().string(containsString("Antes era el")));
        // Hasta que le llegue el recordatorio de la hora nueva, la agenda no dice que esté esperando respuesta
        String day = later.toLocalDate().toString();
        mvc.perform(get("/worker/calendar/data").param("desde", day).param("hasta", later.toLocalDate().plusDays(1).toString())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(jsonPath("$.appointments[?(@.id == " + app.getId() + ")].attendanceAwaited", contains(false)))
                .andExpect(jsonPath("$.appointments[?(@.id == " + app.getId() + ")].attendanceConfirmed", contains(false)));
    }

    @Test
    void aLinkReplacedByANewerReminderExplainsWhatHappened() throws Exception {
        Appointment app = confirmedInHours(5);
        String token = remind(app);
        // Lo que hace el recordatorio de la hora nueva: otro enlace sustituye al del correo anterior
        appointments.setAttendanceToken(app.getId(), SecureTokens.hash(SecureTokens.newToken()));
        forgetLoadedAppointments();

        mvc.perform(get("/cita/" + token).param("respuesta", "no-puedo-ir"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Este enlace ya no vale")))
                .andExpect(content().string(containsString("usa el enlace del último")));
        mvc.perform(post("/cita/" + token + "/anular"))
                .andExpect(redirectedUrl("/cita/" + token));
        assertEquals(AppointmentStatus.CONFIRMED, reload(app).getStatus());
    }

    @Test
    void anUnknownLinkIsNotFound() throws Exception {
        String token = SecureTokens.newToken();
        mvc.perform(get("/cita/" + token))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Este enlace ya no vale")));
        mvc.perform(post("/cita/" + token + "/confirmar")).andExpect(redirectedUrl("/cita/" + token));
        mvc.perform(post("/cita/" + token + "/anular")).andExpect(redirectedUrl("/cita/" + token));
    }

    /** El enlace secreto hace de clave CSRF: la página abierta más de una hora no falla con «Tu sesión había caducado». */
    @Test
    void theAnswersDoNotNeedACsrfKey() throws Exception {
        Appointment app = confirmedInHours(5);
        String token = remind(app);

        mvc.perform(post("/cita/" + token + "/confirmar"))
                .andExpect(redirectedUrl("/cita/" + token))
                .andExpect(flash().attribute("successMessage", "Gracias por confirmar. Te esperamos."));
        assertNotNull(reload(app).getAttendanceConfirmedAt());
    }

    @Test
    void aReminderThatFailsLeavesNoLinkAndTheAgendaDoesNotWaitForAnAnswer() throws Exception {
        Appointment app = confirmedInHours(5);
        Mockito.doThrow(new IllegalStateException("SMTP caído")).when(emailGateway).send(any());

        mail.sendReminders();
        forgetLoadedAppointments();

        assertNull(reload(app).getAttendanceTokenHash(), "el enlace solo se guarda si el correo sale");
        String day = app.getDateTime().toLocalDate().toString();
        mvc.perform(get("/worker/calendar/data").param("desde", day)
                        .param("hasta", app.getDateTime().toLocalDate().plusDays(1).toString())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(jsonPath("$.appointments[?(@.id == " + app.getId() + ")].attendanceAwaited", contains(false)));
    }

    @Test
    void anUnpublishedCenterSendsNoReminderAndLeavesNoLink() {
        Appointment app = confirmedInHours(5);
        center.setPublished(false);
        centers.saveAndFlush(center);

        mail.sendReminders();
        forgetLoadedAppointments();

        assertNull(reload(app).getAttendanceTokenHash());
    }

    /** Entre cargar las citas y enviar el recordatorio el centro puede moverla o anularla: entonces no sale. */
    @Test
    void theReminderIsNotClaimedForAnAppointmentThatChangedMeanwhile() {
        LocalDateTime now = LocalDateTime.now();
        Appointment moved = confirmedInHours(5);
        Appointment cancelled = confirmedInHours(6);
        cancelled.setStatus(AppointmentStatus.CANCELLED);
        appointments.saveAndFlush(cancelled);

        assertEquals(0, appointments.markReminderSent(moved.getId(), now, AppointmentStatus.CONFIRMED,
                moved.getDateTime().minusHours(1)), "se cargó con otra hora: la han movido");
        assertEquals(0, appointments.markReminderSent(cancelled.getId(), now, AppointmentStatus.CONFIRMED,
                cancelled.getDateTime()), "ya no está confirmada");
        assertEquals(1, appointments.markReminderSent(moved.getId(), now, AppointmentStatus.CONFIRMED,
                moved.getDateTime()));
    }
}
