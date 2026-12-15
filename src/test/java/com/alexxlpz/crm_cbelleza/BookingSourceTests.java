package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.BookingSource;
import com.alexxlpz.crm_cbelleza.booking.BookingSourceTracker;
import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService.AnalyticsReport;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService.SourceRow;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * De dónde vienen las reservas: cada cita pedida por internet guarda por dónde llegó la clienta (Instagram, Google,
 * WhatsApp, el cartel QR, el buscador de Cuquora, «Volver a reservar» o un enlace sin etiqueta) y «Análisis» lo cuenta.
 * Centro Histórico (Carlos) y su carta.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BookingSourceTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private CenterService centerService;
    @Autowired
    private BookingSourceTracker tracker;
    @Autowired
    private AnalyticsService analytics;
    @Autowired
    private Clock clock;

    @MockitoBean
    private EmailGateway emailGateway;

    private Center center;
    private Treatment treatment;
    private String slug;
    private String bookingPage;

    @BeforeEach
    void setUp() {
        center = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter();
        treatment = treatments.findByCenterId(center.getId()).stream().filter(t -> !t.isHidden()).findFirst().orElseThrow();
        slug = centerService.shortSlug(center);
        bookingPage = "/client/centers/" + slug;
    }

    /* ---------- Tarea 1: reconocer el origen ---------- */

    @Test
    void theTagOfTheLinkNamesTheSource() {
        assertEquals(Optional.of(BookingSource.INSTAGRAM), BookingSource.fromParam("instagram"));
        assertEquals(Optional.of(BookingSource.QR), BookingSource.fromParam("QR"));
        assertEquals(Optional.of(BookingSource.REPEAT), BookingSource.fromParam("repetir"));
        assertEquals(Optional.of(BookingSource.CUQUORA), BookingSource.fromParam("cuquora"));
        // Lo que no conocemos no se apunta (ni se repite en la página)
        assertEquals(Optional.empty(), BookingSource.fromParam("<script>"));
        assertEquals(Optional.empty(), BookingSource.fromParam("directo"));
        assertEquals(Optional.empty(), BookingSource.fromParam(""));
        assertEquals(Optional.empty(), BookingSource.fromParam(null));
    }

    @Test
    void withoutATagTheWebItComesFromNamesTheSource() {
        assertEquals(Optional.of(BookingSource.INSTAGRAM), BookingSource.fromReferer("https://l.instagram.com/"));
        assertEquals(Optional.of(BookingSource.INSTAGRAM), BookingSource.fromReferer("android-app://com.instagram.android/"));
        assertEquals(Optional.of(BookingSource.GOOGLE), BookingSource.fromReferer("https://www.google.es/"));
        assertEquals(Optional.of(BookingSource.GOOGLE), BookingSource.fromReferer("https://www.google.com.mx/maps"));
        assertEquals(Optional.of(BookingSource.FACEBOOK), BookingSource.fromReferer("https://lm.facebook.com/l.php?u=x"));
        assertEquals(Optional.of(BookingSource.WHATSAPP), BookingSource.fromReferer("https://wa.me/34600000000"));
        assertEquals(Optional.of(BookingSource.TIKTOK), BookingSource.fromReferer("https://www.tiktok.com/@centro"));
        // Ni la propia web ni otras que se parecen
        assertEquals(Optional.empty(), BookingSource.fromReferer("https://cuquora.com/centers"));
        assertEquals(Optional.empty(), BookingSource.fromReferer("https://notinstagram.com/"));
        assertEquals(Optional.empty(), BookingSource.fromReferer("https://google.evil.example/"));
        assertEquals(Optional.empty(), BookingSource.fromReferer("no es una dirección"));
        assertEquals(Optional.empty(), BookingSource.fromReferer(null));
    }

    @Test
    void eachCenterKeepsItsOwnSource() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(new MockHttpSession());
        tracker.remember(request, center.getId(), "instagram");

        assertEquals(BookingSource.INSTAGRAM, tracker.sourceFor(request, center.getId()));
        assertEquals(BookingSource.DIRECT, tracker.sourceFor(request, center.getId() + 1000));
    }

    @Test
    void theLastKnownSourceWinsAndALinkWithoutTagDoesNotEraseIt() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(new MockHttpSession());
        tracker.remember(request, center.getId(), "instagram");
        tracker.remember(request, center.getId(), "repetir");
        tracker.remember(request, center.getId(), null);

        assertEquals(BookingSource.REPEAT, tracker.sourceFor(request, center.getId()));
    }

    /* ---------- Tarea 2: la cita guarda su origen ---------- */

    @Test
    void aBookingFromTheInstagramLinkIsSavedAsInstagram() throws Exception {
        User client = newClient("insta");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get(bookingPage).param("desde", "instagram").session(session).with(as(client)))
                .andExpect(status().isOk());

        Appointment booked = book(client, session, tuesday(10));

        assertEquals(BookingSource.INSTAGRAM, booked.getBookingSource());
    }

    @Test
    void aBookingWithoutAnyClueIsADirectLink() throws Exception {
        User client = newClient("directo");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get(bookingPage).session(session).with(as(client))).andExpect(status().isOk());

        assertEquals(BookingSource.DIRECT, book(client, session, tuesday(10)).getBookingSource());
    }

    @Test
    void comingFromGoogleWithoutTagIsGoogle() throws Exception {
        User client = newClient("google");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get(bookingPage).header("Referer", "https://www.google.es/").session(session).with(as(client)))
                .andExpect(status().isOk());
        // Elegir la hora recarga la ficha desde la propia web: no borra el origen
        mvc.perform(get(bookingPage).header("Referer", "http://localhost" + bookingPage).session(session).with(as(client)))
                .andExpect(status().isOk());

        assertEquals(BookingSource.GOOGLE, book(client, session, tuesday(10)).getBookingSource());
    }

    @Test
    void anUnknownTagIsIgnoredAndNotShownOnThePage() throws Exception {
        User client = newClient("raro");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get(bookingPage).param("desde", "<b>x</b>").session(session).with(as(client)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<b>x</b>"))));

        assertEquals(BookingSource.DIRECT, book(client, session, tuesday(10)).getBookingSource());
    }

    @Test
    void thePublicPagePassesTheSourceToTheBookButton() throws Exception {
        mvc.perform(get("/c/" + slug).param("desde", "qr"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + bookingPage + "?desde=qr\"")))
                .andExpect(content().string(containsString(bookingPage + "?desde=qr&amp;tratamiento=" + treatment.getId())));
    }

    @Test
    void rememberingNeverOpensASessionByItself() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Referer", "https://l.instagram.com/");

        assertEquals(Optional.of(BookingSource.INSTAGRAM), tracker.remember(request, center.getId(), null));
        assertNull(request.getSession(false), "sin cookies nuevas: solo usa la sesión si ya la hay");
    }

    @Test
    void thePublicPageReadsTheWebItComesFrom() throws Exception {
        mvc.perform(get("/c/" + slug).header("Referer", "https://l.instagram.com/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + bookingPage + "?desde=instagram\"")));
    }

    @Test
    void theSourceSurvivesCreatingAnAccountOnTheWay() throws Exception {
        MockHttpSession session = new MockHttpSession();
        // Desde la ficha pública con la etiqueta de WhatsApp: «Reservar» pide entrar y desde ahí se crea la cuenta
        mvc.perform(get(bookingPage).param("desde", "whatsapp").param("tratamiento", treatment.getId().toString())
                        .session(session))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/register").with(csrf()).session(session)
                        .param("name", "Clienta de WhatsApp")
                        .param("email", "desde.whatsapp@gmail.com")
                        .param("phone", "699123457")
                        .param("password", "secreto1")
                        .param("confirmPassword", "secreto1"))
                .andExpect(status().is3xxRedirection());
        User client = users.findByEmailIgnoreCase("desde.whatsapp@gmail.com").orElseThrow();
        client.setEmailVerified(true);
        users.saveAndFlush(client);

        // Ya con la cuenta (y el correo confirmado) vuelve a la ficha sin la etiqueta: sigue contando como WhatsApp
        mvc.perform(get(bookingPage).session(session).with(as(client))).andExpect(status().isOk());

        assertEquals(BookingSource.WHATSAPP, book(client, session, tuesday(10)).getBookingSource());
    }

    @Test
    void theCenterAgendaDoesNotSetASource() {
        Appointment fromAgenda = appointments.save(Appointment.builder().center(center).client(newClient("agenda"))
                .treatment(treatment).dateTime(tuesday(12)).status(AppointmentStatus.CONFIRMED).build());

        assertNull(fromAgenda.getBookingSource());
    }

    /* ---------- Tarea 3: los enlaces con etiqueta ---------- */

    @Test
    void rebookingFromMyAppointmentsIsTaggedAsRepeat() throws Exception {
        User client = newClient("repite");
        appointments.save(Appointment.builder().center(center).client(client).treatment(treatment)
                .dateTime(now().minusDays(10).withHour(11).withMinute(0).withSecond(0).withNano(0))
                .status(AppointmentStatus.COMPLETED).build());

        mvc.perform(get("/client/appointments").with(as(client)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(bookingPage + "?tratamiento=" + treatment.getId() + "&amp;desde=repetir")));
    }

    @Test
    void theSearchOpensCentersTaggedAsCuquora() throws Exception {
        mvc.perform(get("/js/pages/centers.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("?desde=cuquora")));
    }

    @Test
    void settingsKeepOneLinkAndOnlyTheWhatsAppMessageIsTagged() throws Exception {
        String link = "http://localhost/c/" + slug;
        // Un solo enlace para copiar (Instagram o Google se reconocen solos); WhatsApp no dice de dónde viene
        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"" + link + "\"")))
                .andExpect(content().string(containsString("Pide tu cita aquí: " + link + "?desde=whatsapp")))
                .andExpect(content().string(not(containsString("?desde=google"))))
                .andExpect(content().string(not(containsString("?desde=instagram"))));
    }

    /* ---------- Tarea 4: «De dónde vienen tus reservas» en «Análisis» ---------- */

    @Test
    void analyticsCountsTheBookingsOfEachSource() {
        LocalDateTime now = now();
        booked(BookingSource.INSTAGRAM, now.minusDays(1), AppointmentStatus.PENDING);
        booked(BookingSource.INSTAGRAM, now.minusDays(2), AppointmentStatus.COMPLETED);
        booked(BookingSource.INSTAGRAM, now.minusDays(3), AppointmentStatus.CANCELLED);
        booked(BookingSource.QR, now.minusDays(1), AppointmentStatus.CONFIRMED);
        // Ni las de la agenda ni las de antes de guardar el origen
        booked(null, now.minusDays(1), AppointmentStatus.CONFIRMED);

        AnalyticsReport report = analytics.reportFor(center.getId(), 12);

        List<SourceRow> sources = report.sources();
        assertEquals(2, sources.size());
        assertEquals(BookingSource.INSTAGRAM, sources.get(0).source());
        assertEquals(3, sources.get(0).count());
        assertEquals(75, sources.get(0).percent());
        assertEquals(100, sources.get(0).share());
        assertEquals(BookingSource.QR, sources.get(1).source());
        assertEquals(1, sources.get(1).count());
        assertEquals(25, sources.get(1).percent());
        assertEquals(4, report.sourcedBookings());
        assertNotNull(report.sourcesSinceLabel(), "dice desde cuándo se apunta");
    }

    @Test
    void analyticsWithoutSourcesYetExplainsIt() throws Exception {
        assertTrue(analytics.reportFor(center.getId(), 12).sources().isEmpty());

        mvc.perform(get("/worker/analytics").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("De dónde vienen tus reservas")))
                .andExpect(content().string(containsString("Aún no hay reservas con origen")));
    }

    @Test
    void analyticsPageAndCsvShowTheSources() throws Exception {
        booked(BookingSource.WHATSAPP, now().minusDays(1), AppointmentStatus.PENDING);

        mvc.perform(get("/worker/analytics").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("De dónde vienen tus reservas")))
                .andExpect(content().string(containsString("WhatsApp")));
        mvc.perform(get("/worker/analytics/export").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Origen de las reservas")))
                .andExpect(content().string(containsString("WhatsApp;1;100")));
    }

    /* ---------- Ayudas ---------- */

    private Appointment book(User client, MockHttpSession session, LocalDateTime at) throws Exception {
        mvc.perform(post("/client/booking").with(csrf()).with(as(client)).session(session)
                        .param("centerId", center.getId().toString())
                        .param("treatmentId", treatment.getId().toString())
                        .param("dateTime", at.toString()))
                .andExpect(redirectedUrl("/client/appointments"));
        return appointments.findByCenterIdOrderByDateTimeDesc(center.getId()).stream()
                .filter(a -> a.getClient() != null && a.getClient().getId().equals(client.getId()))
                .filter(a -> a.getDateTime().equals(at))
                .findFirst().orElseThrow();
    }

    private void booked(BookingSource source, LocalDateTime createdAt, AppointmentStatus status) {
        appointments.save(Appointment.builder().center(center).client(newClient("a" + System.nanoTime()))
                .treatment(treatment).dateTime(createdAt.plusDays(7).withHour(11).withMinute(0).withSecond(0).withNano(0))
                .status(status).createdAt(createdAt).bookingSource(source).build());
    }

    private User newClient(String tag) {
        String unique = tag + System.nanoTime();
        return users.save(User.builder().name("Clienta " + tag).email(unique + "@gmail.com").password("{noop}x")
                .phone("6" + String.valueOf(System.nanoTime()).substring(0, 8)).role(Role.CLIENT).build());
    }

    private static RequestPostProcessor as(User client) {
        return user(AppUserDetails.from(client));
    }

    private LocalDateTime now() {
        return CenterClock.now(clock, center);
    }

    private static LocalDateTime tuesday(int hour) {
        LocalDate day = LocalDate.now().plusWeeks(2).with(TemporalAdjusters.next(DayOfWeek.TUESDAY));
        return LocalDateTime.of(day, LocalTime.of(hour, 0));
    }
}
