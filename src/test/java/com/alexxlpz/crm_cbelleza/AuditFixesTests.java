package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.adminportal.PortalTestSessions;
import com.alexxlpz.crm_cbelleza.dto.ClientSummaryDTO;
import com.alexxlpz.crm_cbelleza.dto.PageOf;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Review;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.GlobalExceptionHandler;
import com.alexxlpz.crm_cbelleza.forms.CenterForm;
import com.alexxlpz.crm_cbelleza.forms.NewClientForm;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.ReviewRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.RoleAwareAccessDeniedHandler;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.ClientCardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Arreglos de la auditoría del 7 dic 2026: sesión caducada (E1), errores 500 (D1, E4, E6, E7), tope de antelación (E9),
 * páginas (R3) y denuncias de reseñas (P3). Lo que depende de dos transacciones a la vez (E3, E8) está en
 * {@link ConcurrentChangesTests}; el reparto de solicitudes (E2) y el recordatorio fallido (E10), en {@link AgendaTests}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuditFixesTests {

    private static final Pattern PATH_VARIABLE = Pattern.compile("\\{([^}:]+)(?::([^}]+))?}");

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
    private ReviewRepository reviews;
    @Autowired
    private BookingService booking;
    @Autowired
    private CenterService centerService;
    @Autowired
    private ClientCardService clientCards;
    @Autowired
    private Environment environment;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @MockitoBean
    private EmailGateway emailGateway;

    private User carlos;
    private User sofia;
    private Center center;
    private Treatment treatment;

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> !t.isHidden() && t.getDuration() <= 60)
                .findFirst().orElseThrow();
    }

    /* ---------- E1 · Sesión caducada ---------- */

    @Test
    void keepAliveSaysWhetherTheSessionIsStillThere() throws Exception {
        mvc.perform(get("/session/keep-alive"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(jsonPath("$.csrf").doesNotExist());

        mvc.perform(get("/session/keep-alive").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.csrf").isString());
    }

    @Test
    void aFormSentWithTheSessionGoneGoesBackToItsPageAndSaysWhy() throws Exception {
        String page = "/worker/clients/" + sofia.getId();
        // La clave CSRF era de la sesión que ya no está: no se guarda nada, vuelve a la ficha y lo dice
        var session = (MockHttpSession) mvc.perform(post(page + "/card").param("data[alergias]", "Látex")
                        .header("Referer", "http://localhost" + page + "?tab=ficha")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(page + "?tab=ficha"))
                .andReturn().getRequest().getSession();
        mvc.perform(get(page).param("tab", "ficha").session(session).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tu sesión había caducado y no se ha guardado")));

        // Nunca a otra web, aunque lo diga el Referer
        mvc.perform(post(page + "/card").header("Referer", "https://otra-web.example/phishing")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(redirectedUrl("/login"));

        // Desde la agenda (fetch): JSON en español, no el «No message available» de Spring
        mvc.perform(post("/worker/appointments/1/cancel").header("X-Requested-With", "XMLHttpRequest")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"))
                .andExpect(jsonPath("$.message").value(RoleAwareAccessDeniedHandler.SESSION_EXPIRED_FETCH_MESSAGE));

        // Cerrar sesión con la sesión ya terminada: al login, sin aviso
        mvc.perform(post("/logout")).andExpect(redirectedUrl("/login?logout"));
    }

    @Test
    void theSessionLastsAnHourWithoutActivity() {
        // Lo decidió Alex: una hora, y app.js la mantiene viva mientras se usa la página
        assertEquals("60m", environment.getProperty("server.servlet.session.timeout"));
    }

    /* ---------- D1 · Red de seguridad ---------- */

    @Test
    void goingBackOnlyFollowsPagesOfThisSite() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/worker/inventory/add");
        assertEquals("/fallback", GlobalExceptionHandler.backTarget(request, "/fallback"));

        request.addHeader("Referer", "http://localhost/worker/inventory?vista=lista");
        assertEquals("/worker/inventory?vista=lista", GlobalExceptionHandler.backTarget(request, "/fallback"));

        for (String referer : List.of("https://otra-web.example/worker", "http://localhost//otra-web.example/x",
                "javascript:alert(1)", "no es una url")) {
            MockHttpServletRequest other = new MockHttpServletRequest("POST", "/worker/inventory/add");
            other.addHeader("Referer", referer);
            assertEquals("/fallback", GlobalExceptionHandler.backTarget(other, "/fallback"), referer);
        }
    }

    @Test
    void noPostOfTheWorkerOrClientAreaEndsInAServerError() throws Exception {
        List<String> broken = new ArrayList<>();
        int checked = 0;
        for (String endpoint : postEndpoints()) {
            boolean worker = endpoint.startsWith("/worker/");
            // Sin ningún dato, o con datos que no encajan: tiene que contestar con un aviso, nunca con un 500
            for (boolean junk : List.of(false, true)) {
                var post = post(example(endpoint)).with(csrf())
                        .with(TestUsers.as(users, worker ? TestUsers.WORKER_CENTER_1 : TestUsers.CLIENT));
                if (junk) {
                    for (String name : List.of("name", "price", "dateTime", "workerId", "rating", "quantity", "stock",
                            "cabins", "hours", "points", "reason", "message", "email", "phone", "treatmentId")) {
                        post.param(name, "x".repeat(5000));
                    }
                }
                int status = mvc.perform(post).andReturn().getResponse().getStatus();
                if (status >= 500) {
                    broken.add(endpoint + (junk ? " (datos raros)" : " (vacío)") + " → " + status);
                }
                checked++;
            }
        }
        assertTrue(checked > 60, "Se esperaban más envíos (" + checked + ")");
        assertTrue(broken.isEmpty(), "Envíos que acaban en error 500: " + broken);
    }

    /** Los POST de /worker/** y /client/**. */
    private Set<String> postEndpoints() {
        Set<String> endpoints = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, method) -> {
            if (!info.getMethodsCondition().getMethods().contains(RequestMethod.POST)) {
                return;
            }
            for (String pattern : info.getPatternValues()) {
                if (pattern.startsWith("/worker/") || pattern.startsWith("/client/")) {
                    endpoints.add(pattern);
                }
            }
        });
        return endpoints;
    }

    /** Una URL que encaja con el patrón: {@code {id}} → 1 y {@code {section:a|b}} → a. */
    private static String example(String pattern) {
        Matcher m = PATH_VARIABLE.matcher(pattern);
        StringBuilder url = new StringBuilder();
        while (m.find()) {
            String value = m.group(2) != null ? m.group(2).split("\\|")[0] : "1";
            m.appendReplacement(url, Matcher.quoteReplacement(value));
        }
        m.appendTail(url);
        return url.toString();
    }

    /* ---------- E4 · Producto nuevo ---------- */

    @Test
    void aNewProductWithWrongDataGetsAMessageInsteadOfAnError() throws Exception {
        assertProductRejected("a".repeat(300), "Rostro", "10", null, "nombre");
        assertProductRejected("Sérum", "Rostro", "10", "d".repeat(1001), "descripción");
        assertProductRejected("Sérum", "Rostro", "99999999", null, "precio");
        assertProductRejected("Sérum", "Inventada", "10", null, "categoría");
        assertProductRejected("Sérum", null, "10", null, "categoría");
    }

    private void assertProductRejected(String name, String category, String price, String description, String about)
            throws Exception {
        var request = post("/worker/inventory/add").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                .param("mode", "new").param("name", name).param("price", price).param("stock", "1");
        if (category != null) {
            request.param("category", category);
        }
        if (description != null) {
            request.param("description", description);
        }
        mvc.perform(request)
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", containsString(about)));
    }

    /* ---------- E6 · Correos internos ---------- */

    @Test
    void clientsWithoutEmailDoNotShowTheInternalAddress() throws Exception {
        clientCards.createClientManually(center.getId(), new NewClientForm("Remedios Sincorreo", "+34 612 345 671", null, null),
                carlos.getId(), true);

        mvc.perform(get("/worker/clients").param("search", "Remedios").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Remedios Sincorreo")))
                .andExpect(content().string(not(containsString("@cbelleza.local"))));
        List<ClientSummaryDTO> found = clientCards.getClientsForCenter(center.getId(), "cbelleza.local");
        assertTrue(found.stream().noneMatch(c -> c.getName().equals("Remedios Sincorreo")),
                "no se la encuentra buscando por el correo inventado");
    }

    /* ---------- E7 · Mi Centro en blanco ---------- */

    @Test
    void blankCenterNameOrAddressGetsAMessage() {
        BusinessRuleException name = assertThrows(BusinessRuleException.class,
                () -> centerService.updateCenter(center.getId(), new CenterForm("   ", null, null, null, null, null, null, null)));
        assertTrue(name.getMessage().contains("nombre del centro"));
        BusinessRuleException address = assertThrows(BusinessRuleException.class,
                () -> centerService.updateCenter(center.getId(), new CenterForm(null, "   ", null, null, null, null, null, null)));
        assertTrue(address.getMessage().contains("dirección"));
    }

    /* ---------- E9 · Reservas a años vista ---------- */

    @Test
    void clientsCannotBookBeyondTheLimit() {
        // En los tests el tope es de 36 meses (src/test/resources/config/application.properties)
        LocalDate farDay = LocalDate.now().plusMonths(38).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        BusinessRuleException error = assertThrows(BusinessRuleException.class,
                () -> booking.requestBooking(sofia.getId(), center.getId(), treatment.getId(), farDay.atTime(10, 0)));
        assertTrue(error.getMessage().contains("36 meses de antelación"), error.getMessage());

        LocalDate inRange = LocalDate.now().plusMonths(30).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        Appointment ok = booking.requestBooking(sofia.getId(), center.getId(), treatment.getId(), inRange.atTime(10, 0));
        assertEquals(AppointmentStatus.PENDING, ok.getStatus());
    }

    /* ---------- R3 · Páginas ---------- */

    @Test
    void pagesCutLongListsAndKeepPagesInRange() {
        List<Integer> fifty = IntStream.rangeClosed(1, 50).boxed().toList();
        PageOf<Integer> third = PageOf.of(fifty, 3, 20);
        assertEquals(List.of(41, 42, 43, 44, 45, 46, 47, 48, 49, 50), third.items());
        assertEquals(41, third.first());
        assertEquals(50, third.last());
        assertTrue(third.hasPrevious());
        assertFalse(third.hasNext());

        assertEquals(3, PageOf.of(fifty, 99, 20).page());
        assertEquals(1, PageOf.of(fifty, -4, 20).page());
        assertEquals(1, PageOf.of(fifty, null, 20).page());

        PageOf<Integer> empty = PageOf.of(List.of(), 2, 20);
        assertEquals(1, empty.page());
        assertEquals(1, empty.totalPages());
        assertEquals(0, empty.first());
        assertTrue(empty.items().isEmpty());
    }

    @Test
    void reviewsAndClientsPagesOpenWithAnyPageNumber() throws Exception {
        for (String url : List.of("/worker/reviews?pagina=999", "/worker/reviews?pagina=-1&filtro=sin-responder",
                "/worker/clients?pagina=999", "/worker/clients?pagina=2&search=a")) {
            mvc.perform(get(url).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                    .andExpect(status().isOk());
        }
    }

    /* ---------- P3 · Denunciar reseñas ---------- */

    private Review review(String comment) {
        LocalDateTime at = LocalDateTime.now().minusDays(4).withHour(10).withMinute(0).withSecond(0).withNano(0);
        Appointment done = appointments.saveAndFlush(Appointment.builder()
                .dateTime(at).treatment(treatment).center(center).client(sofia).worker(carlos)
                .status(AppointmentStatus.COMPLETED).price(treatment.getPrice()).createdAt(at.minusDays(5))
                .build());
        return reviews.saveAndFlush(Review.builder()
                .appointment(done).center(center).client(sofia).rating(1).comment(comment)
                .createdAt(at.plusDays(1))
                .build());
    }

    @Test
    void theOwnerReportsAReviewAndAdministrationHidesIt() throws Exception {
        Review review = review("Una opinión con el teléfono 600 000 000 de otra clienta");
        int publicBefore = reviews.findByCenterIdAndHiddenAtIsNullOrderByCreatedAtDesc(center.getId()).size();

        // Un motivo de dos palabras no vale
        mvc.perform(post("/worker/reviews/" + review.getId() + "/report").param("reason", "Mala")
                        .with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(flash().attribute("errorMessage", containsString("al menos 10 caracteres")));

        mvc.perform(post("/worker/reviews/" + review.getId() + "/report")
                        .param("reason", "Publica el teléfono de otra clienta")
                        .with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/worker/reviews#resena-" + review.getId()))
                .andExpect(flash().attribute("successMessage", containsString("Denuncia enviada")));
        Review reported = reviews.findById(review.getId()).orElseThrow();
        assertTrue(reported.isReportPending());
        assertFalse(reported.isHidden(), "sigue publicada hasta que administración decida");
        assertEquals("Publica el teléfono de otra clienta", reported.getReportReason());
        // El correo avisa sin enlace: se revisa en el portal del creador, cuya ruta no viaja en ningún correo
        verify(emailGateway, timeout(5000)).send(argThat((EmailMessage m) -> TestUsers.ADMIN_EMAIL.equals(m.to())
                && m.subject().contains("Reseña denunciada")
                && m.htmlBody().contains("portal del creador")
                && !m.htmlBody().contains("/admin/resenas")
                && !m.htmlBody().contains(PortalTestSessions.PATH)));

        // Dos veces no
        mvc.perform(post("/worker/reviews/" + review.getId() + "/report").param("reason", "Otra vez lo mismo, por favor")
                        .with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(flash().attribute("errorMessage", containsString("Ya la has denunciado")));

        // Solo el portal del creador decide: ninguna cuenta de Cuquora, y la página vieja ya no existe
        String portal = PortalTestSessions.PATH + "/resenas/" + review.getId();
        mvc.perform(post(portal + "/ocultar").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/resenas/" + review.getId()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isNotFound());
        var session = PortalTestSessions.signedIn();
        mvc.perform(get(PortalTestSessions.PATH).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Publica el teléfono de otra clienta")))
                .andExpect(content().string(containsString(portal + "/ocultar")));

        mvc.perform(post(portal + "/ocultar").param("periodo", "12m").session(session).with(csrf()))
                .andExpect(redirectedUrl(PortalTestSessions.PATH + "?periodo=12m#resenas"));
        Review hidden = reviews.findById(review.getId()).orElseThrow();
        assertTrue(hidden.isHidden());
        assertFalse(hidden.isReportPending());
        assertEquals(publicBefore - 1, reviews.findByCenterIdAndHiddenAtIsNullOrderByCreatedAtDesc(center.getId()).size());

        // Fuera de la ficha pública; el equipo la sigue viendo, marcada
        mvc.perform(get("/c/" + centerService.shortSlug(center) + "/opiniones"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("600 000 000"))));
        mvc.perform(get("/worker/reviews").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(content().string(containsString("600 000 000")))
                .andExpect(content().string(containsString("Oculta por Cuquora")));

        // Ya revisada: no sale en el portal; se puede volver a publicar
        mvc.perform(get(PortalTestSessions.PATH).session(session))
                .andExpect(content().string(not(containsString(portal + "/ocultar"))));
        mvc.perform(post(portal + "/mantener").session(session).with(csrf()))
                .andExpect(flash().attribute("successMessage", containsString("sigue publicada")));
        assertFalse(reviews.findById(review.getId()).orElseThrow().isHidden());
    }

    @Test
    void onlyTheOwnerCanReportAndOnlyReviewsOfTheirCenter() throws Exception {
        Review review = review("Muy mal todo, no vuelvo");

        // Lucía es del equipo pero no es la dueña
        mvc.perform(post("/worker/reviews/" + review.getId() + "/report").param("reason", "No es verdad lo que cuenta")
                        .with(csrf()).with(TestUsers.as(users, "lucia.romero@cbelleza.com")))
                .andExpect(flash().attribute("errorMessage", containsString(carlos.getName())));
        // Elena, dueña de otro centro
        mvc.perform(post("/worker/reviews/" + review.getId() + "/report").param("reason", "No es verdad lo que cuenta")
                        .with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        assertFalse(reviews.findById(review.getId()).orElseThrow().isReportPending());

        // El equipo ve la reseña sin el botón de denunciar
        mvc.perform(get("/worker/reviews").with(TestUsers.as(users, "lucia.romero@cbelleza.com")))
                .andExpect(content().string(containsString("Muy mal todo, no vuelvo")))
                .andExpect(content().string(not(containsString("/report"))));
    }
}
