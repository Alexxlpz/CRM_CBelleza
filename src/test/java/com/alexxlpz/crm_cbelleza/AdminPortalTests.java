package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.adminportal.AdminActionLog;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalAuth;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalSettings;
import com.alexxlpz.crm_cbelleza.adminportal.PortalTestSessions;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.CenterRow;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Span;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.forms.CenterRegistrationForm;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AccountPrivacyService;
import com.alexxlpz.crm_cbelleza.services.CenterRegistrationService;
import com.alexxlpz.crm_cbelleza.services.UserActivityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesRegex;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Portal del creador: ruta secreta del .env, contraseña + código al correo, solo esa cuenta (ninguna de Cuquora lo
 * abre), altas pendientes, registro de lo hecho, CSV y estadísticas (clientes nuevos, activos, clientes que trae cada
 * centro, embudo, centros sin citas). Los frenos y la caducidad con reloj de mentira: AdminPortalAuthTests.
 * La configuración de los tests está en src/test/resources/config/application.properties.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminPortalTests {

    private static final String PATH = PortalTestSessions.PATH;
    private static final String EMAIL = PortalTestSessions.EMAIL;
    private static final String PASSWORD = PortalTestSessions.PASSWORD;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminPortalAuth auth;

    @Autowired
    private AdminStatsService stats;

    @Autowired
    private UserActivityService activity;

    @Autowired
    private CenterRegistrationService registrationService;

    @Autowired
    private CenterRepository centers;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccountPrivacyService privacy;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AdminActionLog actions;

    @Autowired
    private jakarta.persistence.EntityManager entityManager;

    @Autowired
    private RequestMappingHandlerMapping mappings;

    @MockitoBean
    private EmailGateway emailGateway;

    @BeforeEach
    void freshLimits() {
        auth.resetLimits();
        activity.forgetRecorded();
    }

    // ---- Configuración ----

    @Test
    void portalOnlyExistsWithTheThreeSettings() {
        assertFalse(settings("", "", "").enabled());
        assertFalse(settings("", "", "").anySet());
        assertTrue(settings("/x7k2-mi-panel-9q", "yo@gmail.com", "unaclavelarga12").enabled());
        // Sin barra delante también vale
        assertTrue(settings("x7k2-mi-panel-9q", "yo@gmail.com", "unaclavelarga12").enabled());
        assertFalse(settings("/corta", "yo@gmail.com", "unaclavelarga12").enabled(), "ruta demasiado corta");
        assertFalse(settings("/x7k2/mi-panel-9q", "yo@gmail.com", "unaclavelarga12").enabled(), "dos partes");
        assertFalse(settings("/x7k2-mi-panel-9q", "no-es-correo", "unaclavelarga12").enabled());
        assertFalse(settings("/x7k2-mi-panel-9q", "yo@gmail.com", "corta").enabled());
        assertTrue(settings("/x7k2-mi-panel-9q", "", "").anySet());
        assertFalse(settings("/x7k2-mi-panel-9q", "yo@gmail.com", "unaclavelarga12").toString().contains("unaclavelarga12"),
                "la contraseña no sale en los logs");
        // Una ruta que ya usa la app no vale, aunque tenga el largo y el formato
        assertFalse(settings("/funcionalidades", "yo@gmail.com", "unaclavelarga12").enabled());
        assertFalse(settings("/Register-Center", "yo@gmail.com", "unaclavelarga12").enabled());
    }

    /** E10: la primera parte de cada ruta de la app con el largo de una ruta del portal está en la lista de reservadas. */
    @Test
    void everyLongAppRouteIsReserved() {
        Set<String> firstSegments = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().forEach(pattern -> {
            String first = "/" + pattern.replaceFirst("^/", "").split("/")[0];
            if (!first.equals(PATH) && first.length() - 1 >= AdminPortalSettings.MIN_PATH_LENGTH
                    && first.matches("/[A-Za-z0-9_-]+")) {
                firstSegments.add(first);
            }
        }));
        assertFalse(firstSegments.isEmpty());
        for (String route : firstSegments) {
            assertFalse(settings(route, "yo@gmail.com", "unaclavelarga12").enabled(), route + " tiene que estar reservada");
        }
    }

    // ---- Acceso ----

    @Test
    void anyoneWithThePathSeesOnlyANeutralLogin() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", containsString("noindex")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString(PATH + "/entrar")))
                .andExpect(content().string(not(containsString("Portal del creador"))));
    }

    @Test
    void noPageLinksToThePortal() throws Exception {
        for (String page : List.of("/", "/home", "/login", "/register", "/register-center", "/centers")) {
            mvc.perform(get(page)).andExpect(content().string(not(containsString(PATH))));
        }
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(content().string(not(containsString(PATH))));
        mvc.perform(get("/robots.txt")).andExpect(content().string(not(containsString(PATH))));
    }

    @Test
    void wrongPasswordOrEmailSendsNoCode() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signIn(session, EMAIL, "otra-contrasena-mala").andExpect(redirectedUrl(PATH));
        signIn(session, "otro@cuquora.test", PASSWORD).andExpect(redirectedUrl(PATH));
        verify(emailGateway, never()).send(any());
        mvc.perform(get(PATH).session(session))
                .andExpect(content().string(not(containsString("Portal del creador"))))
                .andExpect(content().string(not(containsString(PATH + "/codigo"))));
    }

    @Test
    void passwordThenEmailedCodeOpensThePortal() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String before = session.getId();
        signIn(session, " Creador@Cuquora.test ", PASSWORD).andExpect(redirectedUrl(PATH));

        EmailMessage mail = lastMail();
        assertEquals(EMAIL, mail.to(), "el código va al correo del portal, no al de administración");
        assertFalse(mail.htmlBody().contains(PATH), "la ruta no viaja en el correo");
        String code = codeOf(mail);

        // Con la contraseña bien pero sin el código, aún no se ve nada
        mvc.perform(get(PATH).session(session))
                .andExpect(content().string(containsString(PATH + "/codigo")))
                .andExpect(content().string(not(containsString("Portal del creador"))));

        mvc.perform(post(PATH + "/codigo").session(session).with(csrf()).param("code", code))
                .andExpect(redirectedUrl(PATH));
        assertNotEquals(before, session.getId(), "la sesión cambia de id al entrar");
        mvc.perform(get(PATH).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Portal del creador")))
                .andExpect(content().string(containsString("Clientes que trae cada centro")))
                .andExpect(content().string(containsString("Altas de centros pendientes")));

        // Salir cierra el portal
        mvc.perform(post(PATH + "/salir").session(session).with(csrf())).andExpect(redirectedUrl(PATH));
        mvc.perform(get(PATH).session(session)).andExpect(content().string(not(containsString("Portal del creador"))));
    }

    @Test
    void cuquoraAccountsDoNotOpenThePortal() throws Exception {
        Long pendingId = register("Estudio Pendiente", "pendiente@estudio.es").centerId();
        // También la cuenta con el correo de administración (CRM_ADMIN_EMAIL) ya comprobado
        User admin = users.save(User.builder().name("Administración").email(TestUsers.ADMIN_EMAIL)
                .password("{noop}no-se-usa").role(Role.CLIENT).build());
        for (var account : List.of(user(AppUserDetails.from(admin)), TestUsers.as(users, TestUsers.WORKER_CENTER_1),
                TestUsers.as(users, TestUsers.CLIENT))) {
            mvc.perform(get(PATH).with(account))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("Portal del creador"))));
            mvc.perform(post(PATH + "/altas/" + pendingId + "/publicar").with(account).with(csrf()))
                    .andExpect(status().isNotFound());
            mvc.perform(post(PATH + "/altas/" + pendingId + "/rechazar").with(account).with(csrf()))
                    .andExpect(status().isNotFound());
            mvc.perform(get(PATH + "/csv").with(account)).andExpect(status().isNotFound());
            mvc.perform(post(PATH + "/resenas/1/ocultar").with(account).with(csrf())).andExpect(status().isNotFound());
        }
        assertFalse(centers.findById(pendingId).orElseThrow().isPublished());
    }

    @Test
    void codeStopsWorkingAfterFiveMistakes() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signIn(session, EMAIL, PASSWORD);
        String code = codeOf(lastMail());
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < AdminPortalAuth.MAX_CODE_ATTEMPTS; i++) {
            mvc.perform(post(PATH + "/codigo").session(session).with(csrf()).param("code", wrong));
        }
        auth.resetLimits(); // que el freno por IP no tape lo que se comprueba: el código ya no vale
        mvc.perform(post(PATH + "/codigo").session(session).with(csrf()).param("code", code));
        mvc.perform(get(PATH).session(session)).andExpect(content().string(not(containsString("Portal del creador"))));
    }

    @Test
    void tooManyWrongPasswordsLockTheIpEvenWithTheRightOne() throws Exception {
        MockHttpSession session = new MockHttpSession();
        for (int i = 0; i < AdminPortalAuth.MAX_IP_FAILURES; i++) {
            signIn(session, EMAIL, "mala-" + i + "-contrasena");
        }
        signIn(session, EMAIL, PASSWORD);
        verify(emailGateway, never()).send(any());
    }

    // ---- Altas pendientes ----

    @Test
    void publishAndRejectPendingCentersFromThePortal() throws Exception {
        MockHttpSession session = signedIn();
        Long toPublish = register("Estudio Publicable", "dueno@publicable.es").centerId();
        Long toReject = register("Estudio Rechazable", "dueno@rechazable.es").centerId();

        mvc.perform(get(PATH).session(session))
                .andExpect(content().string(containsString("Estudio Publicable")))
                .andExpect(content().string(containsString(PATH + "/altas/" + toReject + "/rechazar")));

        // Publicar mirando 12 meses vuelve a 12 meses (E8)
        mvc.perform(post(PATH + "/altas/" + toPublish + "/publicar").param("periodo", "12m").session(session).with(csrf()))
                .andExpect(redirectedUrl(PATH + "?periodo=12m#altas"));
        var published = centers.findById(toPublish).orElseThrow();
        assertTrue(published.isPublished());
        assertNull(published.getApprovalTokenHash(), "ya no está pendiente");
        // Se avisa al centro (y a su equipo, que hasta ahora no tenía su invitación)
        verify(emailGateway, timeout(5000)).send(argThat((EmailMessage m) -> "dueno@publicable.es".equals(m.to())
                && m.subject().contains("ya aparece en Cuquora")));
        verify(emailGateway, timeout(5000)).send(argThat((EmailMessage m) -> "nerea@publicable.es".equals(m.to())
                && m.subject().startsWith("Te han dado de alta en Estudio Publicable")));

        // Un periodo que no existe vuelve al de 30 días, sin llevarse lo escrito
        mvc.perform(post(PATH + "/altas/" + toReject + "/rechazar").param("periodo", "javascript:alert(1)").session(session).with(csrf()))
                .andExpect(redirectedUrl(PATH + "#altas"));
        assertFalse(centers.existsById(toReject));
        assertTrue(users.findByEmailIgnoreCase("dueno@rechazable.es").isEmpty());

        // Un centro que ya no está pendiente: aviso, no error
        mvc.perform(post(PATH + "/altas/" + toPublish + "/publicar").session(session).with(csrf()))
                .andExpect(redirectedUrl(PATH + "#altas"));
        mvc.perform(post(PATH + "/altas/" + toReject + "/rechazar").session(session).with(csrf()))
                .andExpect(redirectedUrl(PATH + "#altas"));

        // M2: queda en el registro del portal, con la entrada
        List<AdminActionLog.Entry> log = actions.latest();
        assertTrue(log.stream().anyMatch(e -> e.action() == AdminActionLog.Action.CENTER_PUBLISHED && "Estudio Publicable".equals(e.target())));
        assertTrue(log.stream().anyMatch(e -> e.action() == AdminActionLog.Action.CENTER_REJECTED && "Estudio Rechazable".equals(e.target())));
        assertTrue(log.stream().anyMatch(e -> e.action() == AdminActionLog.Action.SIGNED_IN));
        mvc.perform(get(PATH).session(session))
                .andExpect(content().string(containsString("Registro del portal")))
                .andExpect(content().string(containsString("Alta rechazada")));
    }

    /** M1: con la sesión del portal caducada, una acción no hace nada y vuelve al acceso con un aviso (no un 404). */
    @Test
    void anExpiredPortalSessionAsksToSignInAgainWithoutActing() throws Exception {
        Long pendingId = register("Estudio Caducado", "dueno@caducado.es").centerId();
        MockHttpSession idle = PortalTestSessions.signedInAt(Instant.now().minus(AdminPortalAuth.IDLE_LIMIT).minusSeconds(5));
        mvc.perform(post(PATH + "/altas/" + pendingId + "/publicar").session(idle).with(csrf()))
                .andExpect(redirectedUrl(PATH))
                .andExpect(flash().attribute("errorMessage", containsString("caducado")));
        assertFalse(centers.findById(pendingId).orElseThrow().isPublished());
        // La sesión ya no vale: la siguiente vez, como si nunca hubiera entrado
        mvc.perform(post(PATH + "/altas/" + pendingId + "/publicar").session(idle).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get(PATH).session(PortalTestSessions.signedInAt(Instant.now().minus(AdminPortalAuth.SESSION_LIMIT))))
                .andExpect(content().string(containsString("ha caducado")))
                .andExpect(content().string(not(containsString("Portal del creador"))));
    }

    @Test
    void theCsvHasEveryBlockAndOnlyOpensInsideThePortal() throws Exception {
        mvc.perform(get(PATH + "/csv")).andExpect(status().isNotFound());
        var response = mvc.perform(get(PATH + "/csv").param("periodo", "7").session(PortalTestSessions.signedIn()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(header().string("Content-Disposition", containsString("cuquora-portal-7-")))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse();
        String csv = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF"), "marca UTF-8 para Excel");
        for (String block : List.of("Clientes nuevos", "Usuarios activos hoy", "Embudo de las cuentas nuevas",
                "Traídos en el periodo", "Centros sin citas", "Estado de las citas pedidas", "Origen de las reservas web")) {
            assertTrue(csv.contains(block), block);
        }
        assertEquals(7, csv.lines().filter(line -> line.matches("^[a-záéíóú]+ \\d+ de .*")).count(), "una fila por día");
    }

    // ---- Estadísticas ----

    @Test
    void newAccountsGetTheirCreationDate() {
        User user = users.save(User.builder().name("Cuenta Nueva").email("nueva@cuquora.test").password("{noop}x")
                .role(Role.CLIENT).build());
        assertNotNull(user.getCreatedAt());
        assertEquals(user.getCreatedAt(), user.getRegisteredAt(), "se registró sola: la misma fecha");
    }

    /** E6: un cliente apuntado a mano cuenta como apuntado ese día y como nuevo el día que activa su cuenta. */
    @Test
    void aManualClientCountsAsNewWhenTheyActivateTheirAccount() {
        var before = stats.stats(Span.MONTH);
        User manual = users.saveAndFlush(User.builder().name("Lola Apuntada").email("lola@apuntada.test").role(Role.CLIENT).build());
        assertNull(manual.getRegisteredAt());
        var apuntada = stats.stats(Span.MONTH);
        assertEquals(before.manualClients().value() + 1, apuntada.manualClients().value());
        assertEquals(before.newClients().value(), apuntada.newClients().value());

        // Pone su contraseña (invitación o Google): ahora es clienta nueva, y sigue contando como apuntada por el centro
        entityManager.clear();
        User loaded = users.findById(manual.getId()).orElseThrow();
        loaded.setPassword(passwordEncoder.encode("Lola-Activa-2026"));
        users.saveAndFlush(loaded);
        assertNotNull(users.findById(manual.getId()).orElseThrow().getRegisteredAt());
        var activada = stats.stats(Span.MONTH);
        assertEquals(before.newClients().value() + 1, activada.newClients().value());
        assertEquals(before.newFromManual() + 1, activada.newFromManual());
        assertEquals(before.manualClients().value() + 1, activada.manualClients().value());

        // Una cuenta de antes de V45 (sin fechas) que cambia algo no pasa a ser nueva
        User old = users.saveAndFlush(User.builder().name("Vieja Cuenta").email("vieja@cuenta.test").password("{noop}x").role(Role.CLIENT).build());
        jdbc.update("UPDATE users SET created_at = NULL, registered_at = NULL WHERE id = ?", old.getId());
        entityManager.clear();
        User oldLoaded = users.findById(old.getId()).orElseThrow();
        oldLoaded.setPhone("+34 600 111 222");
        users.saveAndFlush(oldLoaded);
        assertNull(users.findById(old.getId()).orElseThrow().getRegisteredAt());
    }

    /** E7: solo el equipo que ya puede entrar y en un centro publicado. */
    @Test
    void workersCountOnlyAcceptedAccountsInPublishedCenters() {
        long before = stats.stats(Span.MONTH).workerAccounts();
        register("Estudio Oculto", "duena@oculto.es"); // dueña y equipo sin contraseña, centro sin publicar
        assertEquals(before, stats.stats(Span.MONTH).workerAccounts());
        Long published = TestUsers.details(users, TestUsers.WORKER_CENTER_1).getCenterId();
        users.save(User.builder().name("Invitada Sin Aceptar").email("invitada@cbelleza.test").role(Role.WORKER)
                .center(centers.findById(published).orElseThrow()).build());
        assertEquals(before, stats.stats(Span.MONTH).workerAccounts());
    }

    @Test
    void activityIsRecordedOncePerAccountAndDay() throws Exception {
        Long sofia = TestUsers.details(users, TestUsers.CLIENT).getId();
        jdbc.update("DELETE FROM user_activity_days WHERE user_id = ?", sofia);
        mvc.perform(get("/client/centers").with(TestUsers.as(users, TestUsers.CLIENT)));
        mvc.perform(get("/client/centers").with(TestUsers.as(users, TestUsers.CLIENT)));
        activity.forgetRecorded();
        mvc.perform(get("/client/centers").with(TestUsers.as(users, TestUsers.CLIENT)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_activity_days WHERE user_id = ? AND day = ?",
                Integer.class, sofia, LocalDate.now()));
        // Sin sesión no se apunta nada
        long rows = jdbc.queryForObject("SELECT COUNT(*) FROM user_activity_days", Long.class);
        mvc.perform(get("/centers"));
        assertEquals(rows, jdbc.queryForObject("SELECT COUNT(*) FROM user_activity_days", Long.class));
    }

    @Test
    void aCenterBringsTheClientsWhoseFirstCompletedVisitWasThere() {
        Long center1 = TestUsers.details(users, TestUsers.WORKER_CENTER_1).getCenterId();
        Long center2 = TestUsers.details(users, TestUsers.WORKER_CENTER_2).getCenterId();
        var before = stats.stats(Span.MONTH);
        Map<Long, CenterRow> rowsBefore = byCenter(before.centers());

        Long ana = users.save(User.builder().name("Ana Traída").email("ana@traida.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        Long bea = users.save(User.builder().name("Bea Traída").email("bea@traida.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        // Apuntada a mano por el centro: no es una clienta de la app, no cuenta como traída ni como nueva
        Long manual = users.save(User.builder().name("Carla Apuntada").email("carla@cbelleza.local").role(Role.CLIENT).build()).getId();

        LocalDateTime now = LocalDateTime.now();
        visit(ana, center1, now.minusDays(5), "COMPLETED");  // primera visita de Ana: la trae el centro 1
        visit(ana, center2, now.minusDays(2), "COMPLETED");  // la segunda, en otro centro, no cuenta
        visit(bea, center2, now.minusDays(9), "CANCELLED");  // una anulada no es visita
        visit(bea, center2, now.minusDays(1), "COMPLETED");  // primera visita de Bea: centro 2
        visit(manual, center1, now.minusDays(3), "COMPLETED");

        var after = stats.stats(Span.MONTH);
        Map<Long, CenterRow> rowsAfter = byCenter(after.centers());
        assertEquals(rowsBefore.get(center1).broughtInSpan() + 1, rowsAfter.get(center1).broughtInSpan());
        assertEquals(rowsBefore.get(center1).broughtTotal() + 1, rowsAfter.get(center1).broughtTotal());
        assertEquals(rowsBefore.get(center2).broughtInSpan() + 1, rowsAfter.get(center2).broughtInSpan());
        assertEquals(before.newClients().value() + 2, after.newClients().value());
        assertEquals(before.manualClients().value() + 1, after.manualClients().value());
        assertEquals(before.appointments().value() + 5, after.appointments().value());
        assertEquals(before.completedVisits().value() + 4, after.completedVisits().value());
    }

    @Test
    void activeUsersCountDistinctAccountsPerDay() {
        Long worker = TestUsers.details(users, TestUsers.WORKER_CENTER_2).getId();
        jdbc.update("DELETE FROM user_activity_days WHERE user_id = ? AND day = ?", worker, LocalDate.now());
        var before = stats.stats(Span.WEEK);
        Long ana = users.save(User.builder().name("Ana Activa").email("ana@activa.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        activity.recordVisit(ana);
        activity.recordVisit(ana);
        activity.recordVisit(worker);
        var after = stats.stats(Span.WEEK);
        // E4: clientes y equipo por separado
        assertEquals(before.activeToday() + 2, after.activeToday());
        assertEquals(before.activeTodayClients() + 1, after.activeTodayClients());
        assertEquals(before.activeTodayWorkers() + 1, after.activeTodayWorkers());
        assertTrue(after.weeklyActive() >= 2 && after.monthlyActive() >= after.weeklyActive());
        assertEquals(7, after.activeSeries().points().size());
        var todayPoint = after.activeSeries().points().getLast();
        assertTrue(todayPoint.part() >= 1, "la parte del equipo");

        // E3: 12 barras; los meses de antes de medir salen sin datos y no bajan la media
        var year = stats.stats(Span.YEAR);
        assertEquals(12, year.activeSeries().points().size());
        long tracked = year.activeSeries().points().stream().filter(AdminStatsService.Point::tracked).count();
        assertTrue(tracked >= 1);
        long sumTracked = year.activeSeries().points().stream().filter(AdminStatsService.Point::tracked)
                .mapToLong(AdminStatsService.Point::value).sum();
        assertEquals(Math.round((double) sumTracked / tracked), year.activeSeries().average());
        // Sin un periodo anterior medido, no se dice que ha subido
        assertFalse(year.newClients().comparable());
        assertFalse(year.newClients().up());
    }

    /** P3: de las cuentas nuevas, cuántas confirman el correo, piden cita y vienen. */
    @Test
    void theFunnelFollowsNewAccounts() {
        var before = stats.stats(Span.WEEK).funnel();
        Long center1 = TestUsers.details(users, TestUsers.WORKER_CENTER_1).getCenterId();
        users.save(User.builder().name("Sin Confirmar").email("sin@confirmar.test").password("{noop}x").role(Role.CLIENT)
                .emailVerified(false).build());
        Long booked = users.save(User.builder().name("Con Cita").email("con@cita.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        Long came = users.save(User.builder().name("Vino Ya").email("vino@ya.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        visit(booked, center1, LocalDateTime.now().plusDays(3), "CONFIRMED");
        visit(came, center1, LocalDateTime.now().minusDays(1), "COMPLETED");
        var after = stats.stats(Span.WEEK);
        assertEquals(before.registered() + 3, after.funnel().registered());
        assertEquals(before.confirmed() + 2, after.funnel().confirmed());
        assertEquals(before.booked() + 2, after.funnel().booked());
        assertEquals(before.visited() + 1, after.funnel().visited());
        assertTrue(after.unconfirmedAccounts() >= 1);
    }

    /** P4 y P5: centros publicados sin citas en 14 días, y clientes que repiten en cada centro. */
    @Test
    void centersWithoutAppointmentsAndRepeatClients() {
        Long center1 = TestUsers.details(users, TestUsers.WORKER_CENTER_1).getCenterId();
        Long quiet = register("Estudio Tranquilo", "duena@tranquilo.es").centerId();
        registrationService.publishPending(quiet);
        Long sofia = TestUsers.details(users, TestUsers.CLIENT).getId();
        visit(sofia, center1, LocalDateTime.now().plusDays(2), "CONFIRMED"); // el centro 1 tiene trabajo
        var risk = stats.stats(Span.MONTH).atRisk();
        var row = risk.stream().filter(r -> r.id().equals(quiet)).findFirst().orElseThrow();
        assertNull(row.lastAppointmentAt());
        assertTrue(row.recent(), "alta de estos días");
        assertTrue(risk.stream().noneMatch(r -> r.id().equals(center1)), "el centro 1 tiene citas");

        Map<Long, CenterRow> before = byCenter(stats.stats(Span.MONTH).centers());
        Long eva = users.save(User.builder().name("Eva Repite").email("eva@repite.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        Long ivan = users.save(User.builder().name("Ivan Una").email("ivan@una.test").password("{noop}x").role(Role.CLIENT).build()).getId();
        visit(eva, center1, LocalDateTime.now().minusDays(20), "COMPLETED");
        visit(eva, center1, LocalDateTime.now().minusDays(4), "COMPLETED");
        visit(ivan, center1, LocalDateTime.now().minusDays(2), "COMPLETED");
        CenterRow after = byCenter(stats.stats(Span.MONTH).centers()).get(center1);
        assertEquals(before.get(center1).visitedClients() + 2, after.visitedClients());
        assertEquals(before.get(center1).repeatClients() + 1, after.repeatClients());
    }

    @Test
    void anUnknownPeriodShowsThirtyDays() throws Exception {
        assertEquals(Span.MONTH, Span.fromParam("<script>"));
        assertEquals(Span.MONTH, Span.fromParam(null));
        MockHttpSession session = PortalTestSessions.signedIn();
        mvc.perform(get(PATH).param("periodo", "<script>").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(currentTab("30 días")));
        mvc.perform(get(PATH).param("periodo", "7").session(session))
                .andExpect(content().string(currentTab("7 días")));
        mvc.perform(get(PATH).param("periodo", "12m").session(session))
                .andExpect(content().string(currentTab("12 meses")));
    }

    /** E5: los días de uso salen en «Descargar mis datos» y se borran con la cuenta. */
    @Test
    void activityDaysAreExportedAndDeletedWithTheAccount() throws Exception {
        User ana = users.save(User.builder().name("Ana Borra").email("ana@borra.test")
                .password(passwordEncoder.encode("Ana-Borra-2026")).role(Role.CLIENT).build());
        activity.recordVisit(ana.getId());
        JsonNode data = new ObjectMapper().readTree(privacy.export(ana.getId()));
        assertEquals(LocalDate.now().toString(), data.get("diasDeUso").get(0).asText());
        assertFalse(data.get("cuenta").get("creadaEl").isNull());
        assertFalse(data.get("cuenta").get("cuentaActivadaEl").isNull());

        privacy.deleteClientAccount(ana.getId(), "Ana-Borra-2026");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_activity_days WHERE user_id = ?", Integer.class, ana.getId()));
        // Y ya no se vuelve a apuntar
        entityManager.flush();
        activity.forgetRecorded();
        activity.recordVisit(ana.getId());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_activity_days WHERE user_id = ?", Integer.class, ana.getId()));
    }

    // ---- Ayudas ----

    private org.springframework.test.web.servlet.ResultActions signIn(MockHttpSession session, String email, String password)
            throws Exception {
        return mvc.perform(post(PATH + "/entrar").session(session).with(csrf())
                .param("email", email).param("password", password));
    }

    private MockHttpSession signedIn() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signIn(session, EMAIL, PASSWORD);
        mvc.perform(post(PATH + "/codigo").session(session).with(csrf()).param("code", codeOf(lastMail())));
        clearInvocations(emailGateway);
        return session;
    }

    private EmailMessage lastMail() {
        ArgumentCaptor<EmailMessage> sent = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailGateway, atLeastOnce()).send(sent.capture());
        return sent.getAllValues().stream().filter(m -> m.subject().contains("código del portal"))
                .reduce((first, second) -> second).orElseThrow();
    }

    private static String codeOf(EmailMessage mail) {
        return mail.subject().substring(0, AdminPortalAuth.CODE_LENGTH);
    }

    private void visit(Long clientId, Long centerId, LocalDateTime when, String status) {
        Long treatment = jdbc.queryForObject("SELECT MIN(id) FROM treatments WHERE center_id = ?", Long.class, centerId);
        jdbc.update("INSERT INTO appointments (date_time, treatment_id, center_id, client_id, status, price, created_at) "
                + "VALUES (?, ?, ?, ?, ?, 30.0, ?)", when, treatment, centerId, clientId, status, when.minusDays(1));
    }

    private static Map<Long, CenterRow> byCenter(List<CenterRow> rows) {
        return rows.stream().collect(Collectors.toMap(CenterRow::id, Function.identity()));
    }

    private CenterRegistrationService.Registration register(String name, String ownerEmail) {
        return registrationService.register(new CenterRegistrationForm(name, "B12345674", "34", "611 223 344",
                "Calle Mayor 12, 28013 Madrid", 40.4155, -3.7074, "Europe/Madrid", 1,
                TestHours.DAYS, TestHours.FROM, TestHours.TO, "Dueña Prueba", ownerEmail,
                List.of("Nerea Gil"), List.of("nerea@" + ownerEmail.substring(ownerEmail.indexOf('@') + 1)),
                "OFF", 1, 100, null, List.of(), null, true));
    }

    private static AdminPortalSettings settings(String path, String email, String password) {
        return AdminPortalSettings.from(new MockEnvironment()
                .withProperty(AdminPortalSettings.PATH, path)
                .withProperty(AdminPortalSettings.EMAIL, email)
                .withProperty(AdminPortalSettings.PASSWORD, password));
    }

    /** La pestaña del periodo elegido lleva aria-current="page" (Thymeleaf pone la clase después del atributo). */
    private static org.hamcrest.Matcher<String> currentTab(String label) {
        return matchesRegex("(?s).*aria-current=\"page\"[^>]*>" + label + "<.*");
    }
}
