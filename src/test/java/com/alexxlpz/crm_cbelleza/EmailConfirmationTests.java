package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.EmailConfirmation;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.EmailNotConfirmedException;
import com.alexxlpz.crm_cbelleza.exceptions.FieldException;
import com.alexxlpz.crm_cbelleza.forms.RegistrationForm;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.EmailConfirmationRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AccountPrivacyService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.CodeCheck;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.Outcome;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.Sent;
import com.alexxlpz.crm_cbelleza.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Confirmar el correo al registrarse: quien se registra con correo y contraseña ve «Revisa tu correo» y escribe el
 * código de 6 cifras que le llega (o pulsa el botón del correo). Hasta entonces no puede pedir cita, para que nadie
 * reserve con el correo de otra persona. Centro Histórico (Carlos) y su carta.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EmailConfirmationTests {

    private static final Pattern LINK = Pattern.compile("/confirmar-correo/([A-Za-z0-9_-]+)");
    private static final Pattern SUBJECT = Pattern.compile("(\\d{6}) es tu código de Cuquora");
    private static final String SCREEN = "/client/verificar-correo";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserService userService;
    @Autowired
    private UserRepository users;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private EmailConfirmationRepository confirmations;
    @Autowired
    private EmailConfirmationService confirmationService;
    @Autowired
    private BookingService bookingService;
    @Autowired
    private CenterService centerService;
    @Autowired
    private AccountPrivacyService accountPrivacy;

    @MockitoBean
    private EmailGateway emailGateway;

    private Center center;
    private Treatment treatment;
    private String bookingPage;

    @BeforeEach
    void setUp() {
        center = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter();
        treatment = treatments.findByCenterId(center.getId()).stream().filter(t -> !t.isHidden()).findFirst().orElseThrow();
        bookingPage = "/client/centers/" + centerService.shortSlug(center);
    }

    /* ---------- Tarea 1: al registrarse, el código y la pantalla ---------- */

    @Test
    void registeringSendsACodeAndOpensTheVerifyScreen() throws Exception {
        register("nueva@gmail.com", new MockHttpSession()).andExpect(redirectedUrl(SCREEN));

        User created = users.findByEmailIgnoreCase("nueva@gmail.com").orElseThrow();
        assertFalse(created.isEmailVerified());
        EmailMessage mail = sentMail();
        assertEquals("nueva@gmail.com", mail.to());
        Matcher subject = SUBJECT.matcher(mail.subject());
        assertTrue(subject.matches(), "el código va en el asunto, para verlo en la notificación: " + mail.subject());
        assertTrue(mail.htmlBody().contains(subject.group(1)), "y en grande en el correo");
        assertTrue(LINK.matcher(mail.htmlBody()).find(), "con el botón de un clic");
        EmailConfirmation saved = confirmations.findByUserId(created.getId()).getFirst();
        assertFalse(saved.getCodeHash().contains(subject.group(1)), "el código no se guarda tal cual");
    }

    @Test
    void theVerifyScreenAsksForTheSixDigits() throws Exception {
        User client = registerInService("pantalla.codigo@gmail.com");
        confirmationService.start(client, null);

        mvc.perform(get(SCREEN).with(as(client)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Revisa tu correo")))
                .andExpect(content().string(containsString("pantalla.codigo@gmail.com")))
                .andExpect(content().string(containsString("autocomplete=\"one-time-code\"")))
                .andExpect(content().string(containsString("inputmode=\"numeric\"")))
                .andExpect(content().string(containsString("Hacerlo más tarde")));
    }

    @Test
    void registeringFromTheBookingPageComesBackToItOnceConfirmed() throws Exception {
        MockHttpSession session = new MockHttpSession();
        // Sin sesión, pedir cita lleva a entrar; desde ahí se crea la cuenta
        mvc.perform(get(bookingPage).session(session)).andExpect(status().is3xxRedirection());

        register("vuelve@gmail.com", session).andExpect(redirectedUrl(SCREEN + "?volver=" + bookingPage));

        String code = code(sentMail());
        User created = users.findByEmailIgnoreCase("vuelve@gmail.com").orElseThrow();
        mvc.perform(post(SCREEN).with(csrf()).with(as(created)).param("code", code))
                .andExpect(redirectedUrl(bookingPage))
                .andExpect(flash().attribute("successMessage", containsString("Ya puedes pedir cita")));
        assertTrue(users.findById(created.getId()).orElseThrow().isEmailVerified());
    }

    /* ---------- Tarea 2: escribir el código, reenviar, corregir el correo ---------- */

    @Test
    void aWrongCodeTellsHowManyTriesAreLeftAndFiveFailuresBurnIt() {
        User client = registerInService("intentos@gmail.com");
        String code = confirmationService.start(client, null).orElseThrow().code();
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int left = EmailConfirmationService.MAX_ATTEMPTS - 1; left > 0; left--) {
            CodeCheck check = confirmationService.checkCode(client.getId(), wrong);
            assertEquals(Outcome.WRONG, check.outcome());
            assertEquals(left, check.remaining());
        }
        assertEquals(Outcome.TOO_MANY, confirmationService.checkCode(client.getId(), wrong).outcome());
        // Ni el bueno vale ya: hay que pedir otro
        assertEquals(Outcome.TOO_MANY, confirmationService.checkCode(client.getId(), code).outcome());
        assertFalse(users.findById(client.getId()).orElseThrow().isEmailVerified());
    }

    @Test
    void aWrongCodeOnTheScreenSaysSoAndKeepsTheScreen() throws Exception {
        User client = registerInService("pantalla.mal@gmail.com");
        String code = confirmationService.start(client, null).orElseThrow().code();
        String wrong = code.equals("000000") ? "111111" : "000000";

        mvc.perform(post(SCREEN).with(csrf()).with(as(client)).param("code", wrong))
                .andExpect(redirectedUrl(SCREEN))
                .andExpect(flash().attribute("codeError", "Código incorrecto. Te quedan 4 intentos."));
    }

    @Test
    void spacesAndDashesInAPastedCodeAreIgnored() {
        User client = registerInService("pegado@gmail.com");
        String code = confirmationService.start(client, null).orElseThrow().code();
        String pasted = " " + code.substring(0, 3) + "-" + code.substring(3) + " ";
        assertEquals(Outcome.CONFIRMED, confirmationService.checkCode(client.getId(), pasted).outcome());
        assertEquals(Outcome.ALREADY, confirmationService.checkCode(client.getId(), code).outcome());
    }

    @Test
    void anIncompleteCodeDoesNotCountAsAFailure() {
        User client = registerInService("incompleto@gmail.com");
        confirmationService.start(client, null);
        assertEquals(Outcome.INCOMPLETE, confirmationService.checkCode(client.getId(), "123").outcome());
        assertEquals(0, confirmations.findByUserId(client.getId()).getFirst().getFailedAttempts());
    }

    @Test
    void theCodeLastsTenMinutes() {
        User client = registerInService("caduca@gmail.com");
        String code = confirmationService.start(client, null).orElseThrow().code();
        EmailConfirmation link = confirmations.findByUserId(client.getId()).getFirst();
        assertEquals(EmailConfirmationService.VALIDITY, Duration.between(link.getCreatedAt(), link.getExpiresAt()));
        link.setExpiresAt(LocalDateTime.now().minusSeconds(1));

        assertEquals(Outcome.EXPIRED, confirmationService.checkCode(client.getId(), code).outcome());
        assertFalse(users.findById(client.getId()).orElseThrow().isEmailVerified());
    }

    @Test
    void onlyTheLastCodeSentWorks() {
        User client = registerInService("dos.codigos@gmail.com");
        Sent first = confirmationService.start(client, null).orElseThrow();
        Sent second = confirmationService.start(client, null).orElseThrow();

        assertEquals(EmailConfirmationService.State.EXPIRED, confirmationService.confirm(first.token()).state());
        if (!first.code().equals(second.code())) {
            assertEquals(Outcome.WRONG, confirmationService.checkCode(client.getId(), first.code()).outcome());
        }
        assertEquals(Outcome.CONFIRMED, confirmationService.checkCode(client.getId(), second.code()).outcome());
    }

    @Test
    void resendingWaitsAMinuteAndStopsAtThreeAnHour() throws Exception {
        User client = registerInService("reenviar@gmail.com");
        confirmationService.start(client, null);
        // Recién enviado: hay que esperar
        resend(client, null)
                .andExpect(redirectedUrl(SCREEN))
                .andExpect(flash().attribute("errorMessage", containsString("Espera un minuto")));

        for (int sent = 1; sent < EmailConfirmationService.MAX_PER_HOUR; sent++) {
            ageLastCode(client, 2);
            resend(client, bookingPage)
                    .andExpect(redirectedUrl(SCREEN + "?volver=" + bookingPage))
                    .andExpect(flash().attribute("successMessage", containsString("reenviar@gmail.com")));
        }
        ageLastCode(client, 2);
        resend(client, null).andExpect(flash().attribute("errorMessage", containsString("Ya te hemos enviado 3 códigos")));
        assertEquals(EmailConfirmationService.MAX_PER_HOUR, confirmations.findByUserId(client.getId()).size());
    }

    @Test
    void aTypoInTheEmailIsFixedFromTheScreen() throws Exception {
        User client = registerInService("errata@gmial.com");
        confirmationService.start(client, null);
        ageLastCode(client, 2);

        mvc.perform(post(SCREEN + "/cambiar-correo").with(csrf()).with(as(client)).param("email", " Errata@Gmail.com "))
                .andExpect(redirectedUrl(SCREEN))
                .andExpect(flash().attribute("successMessage", containsString("errata@gmail.com")));

        User fixed = users.findById(client.getId()).orElseThrow();
        assertEquals("errata@gmail.com", fixed.getEmail());
        assertFalse(fixed.isEmailVerified());
        assertEquals("errata@gmail.com", sentMail().to());
    }

    @Test
    void theEmailCannotBeChangedToAnotherAccountsOrOnceConfirmed() {
        User client = registerInService("otra.cuenta@gmail.com");
        FieldException taken = assertThrows(FieldException.class,
                () -> confirmationService.changeEmail(client.getId(), TestUsers.WORKER_CENTER_1, null));
        assertEquals("Ya hay una cuenta con ese correo. Si es tuya, entra con ella.", taken.getMessage());
        assertThrows(FieldException.class, () -> confirmationService.changeEmail(client.getId(), "no-es-correo", null));

        User sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        assertThrows(BusinessRuleException.class, () -> confirmationService.changeEmail(sofia.getId(), "sofia2@gmail.com", null));
        assertEquals("otra.cuenta@gmail.com", users.findById(client.getId()).orElseThrow().getEmail());
    }

    @Test
    void theButtonInTheMailAlsoConfirmsEvenWithoutSession() throws Exception {
        User client = registerInService("sin.sesion@gmail.com");
        String token = confirmationService.start(client, null).orElseThrow().token();

        mvc.perform(get("/confirmar-correo/" + token))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("successMessage", containsString("Correo confirmado")));
        assertTrue(users.findById(client.getId()).orElseThrow().isEmailVerified());

        mvc.perform(get("/confirmar-correo/" + token))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("successMessage", containsString("ya estaba confirmado")));
    }

    @Test
    void anUnknownLinkIsNotFound() throws Exception {
        mvc.perform(get("/confirmar-correo/no-existe")).andExpect(status().isNotFound());
    }

    @Test
    void theScreenNeverRedirectsOutsideTheSite() throws Exception {
        User client = registerInService("fuera@gmail.com");
        assertNull(EmailConfirmationService.safeReturnPath("https://otra-web.com/client/centers/x"));
        assertNull(EmailConfirmationService.safeReturnPath("//otra-web.com"));
        assertNull(EmailConfirmationService.safeReturnPath("/client/centers/x/../../worker"));
        mvc.perform(get(SCREEN).with(as(client)).param("volver", "https://otra-web.com"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("otra-web.com"))));
    }

    @Test
    void confirmedAccountsGetNoCodeAndTheScreenSendsThemOn() throws Exception {
        User sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        assertTrue(confirmationService.start(sofia, null).isEmpty());
        mvc.perform(get(SCREEN).with(as(sofia))).andExpect(redirectedUrl("/centers"));
    }

    /* ---------- Tarea 3: sin confirmar no se pide cita ---------- */

    @Test
    void anUnconfirmedClientCannotRequestAnAppointment() {
        User client = registerInService("sin.confirmar@gmail.com");

        BusinessRuleException error = assertThrows(EmailNotConfirmedException.class,
                () -> bookingService.requestBooking(client.getId(), center.getId(), treatment.getId(), tuesday(10)));
        assertEquals("Antes de pedir cita, confirma tu correo con el código que te enviamos a sin.confirmar@gmail.com.",
                error.getMessage());
    }

    @Test
    void onceConfirmedSheBooksAsUsual() {
        User client = registerInService("ya.confirmada@gmail.com");
        String code = confirmationService.start(client, null).orElseThrow().code();
        confirmationService.checkCode(client.getId(), code);

        assertNotNull(bookingService.requestBooking(client.getId(), center.getId(), treatment.getId(), tuesday(11)).getId());
    }

    @Test
    void deletingTheAccountRemovesItsCodes() {
        User client = registerInService("se.va@gmail.com");
        confirmationService.start(client, null);
        accountPrivacy.deleteClientAccount(client.getId(), "secreto1");
        assertTrue(confirmations.findByUserId(client.getId()).isEmpty());
    }

    /* ---------- Tarea 4: los avisos ---------- */

    @Test
    void theBookingPageAsksToConfirmInsteadOfShowingTheBookButton() throws Exception {
        User client = registerInService("aviso.reserva@gmail.com");
        mvc.perform(get(bookingPage).with(as(client)))
                .andExpect(content().string(containsString("Confirma tu correo para pedir cita")))
                .andExpect(content().string(containsString("aviso.reserva@gmail.com")))
                .andExpect(content().string(containsString("href=\"" + SCREEN + "?volver=" + bookingPage + "\"")))
                .andExpect(content().string(not(containsString("Solicitar cita</span>"))));

        User sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        mvc.perform(get(bookingPage).with(as(sofia)))
                .andExpect(content().string(not(containsString("Confirma tu correo para pedir cita"))));
    }

    @Test
    void myAppointmentsRemindsToConfirm() throws Exception {
        User client = registerInService("mis.citas@gmail.com");
        mvc.perform(get("/client/appointments").with(as(client)))
                .andExpect(content().string(containsString("Confirma tu correo para pedir cita")));
    }

    /* ---------- Ayudas ---------- */

    private ResultActions register(String email, MockHttpSession session) throws Exception {
        return mvc.perform(post("/register").with(csrf()).session(session)
                .param("name", "Clienta Nueva")
                .param("email", email)
                .param("phone", "699123456")
                .param("password", "secreto1")
                .param("confirmPassword", "secreto1"));
    }

    private ResultActions resend(User client, String back) throws Exception {
        var request = post(SCREEN + "/reenviar").with(csrf()).with(as(client));
        if (back != null) {
            request.param("volver", back);
        }
        return mvc.perform(request);
    }

    private User registerInService(String email) {
        return userService.registerClient(new RegistrationForm("Clienta Nueva", email, null, "699123456",
                "secreto1", "secreto1")).user();
    }

    private static RequestPostProcessor as(User client) {
        return user(AppUserDetails.from(client));
    }

    /** Como si el último código se hubiera mandado hace unos minutos (para poder pedir otro). */
    private void ageLastCode(User client, int minutes) {
        confirmations.findByUserId(client.getId()).forEach(c -> c.setCreatedAt(c.getCreatedAt().minusMinutes(minutes)));
        confirmations.flush();
    }

    private EmailMessage sentMail() {
        ArgumentCaptor<EmailMessage> sent = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailGateway, timeout(5000).atLeastOnce()).send(sent.capture());
        return sent.getValue();
    }

    private static String code(EmailMessage mail) {
        Matcher subject = SUBJECT.matcher(mail.subject());
        assertTrue(subject.matches());
        return subject.group(1);
    }

    private static LocalDateTime tuesday(int hour) {
        LocalDate day = LocalDate.now().plusWeeks(2).with(TemporalAdjusters.next(DayOfWeek.TUESDAY));
        return LocalDateTime.of(day, LocalTime.of(hour, 0));
    }
}
