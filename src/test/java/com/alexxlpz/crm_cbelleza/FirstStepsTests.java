package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AccountInvitationRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import com.alexxlpz.crm_cbelleza.services.FirstStepsService;
import com.alexxlpz.crm_cbelleza.services.InvitationService;
import com.alexxlpz.crm_cbelleza.services.FirstStepsService.FirstSteps;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «Primeros pasos» del panel de un centro recién dado de alta: solo salen los pasos que faltan, cada uno se va al
 * hacerlo y la tarjeta entera al completar el último (y ya no vuelve). También el estado vacío de la carta.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FirstStepsTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private FirstStepsService firstSteps;
    @Autowired
    private BookingService bookingService;
    @Autowired
    private InvitationService invitations;
    @Autowired
    private AccountInvitationRepository invitationRepository;

    private record NewCenter(Center center, User owner, User worker) {
    }

    /** Como lo deja el alta: sin publicar, sin tratamientos ni foto, con su dueña y una persona del equipo. */
    private NewCenter newCenter() {
        return newCenter(true);
    }

    private NewCenter newCenter(boolean withTeam) {
        Center center = centers.saveAndFlush(Center.builder().name("Centro " + UUID.randomUUID().toString().substring(0, 8))
                .address("Calle Mayor 1, 28013 Madrid").published(false).build());
        User owner = users.saveAndFlush(worker(center, "Dueña"));
        User worker = withTeam ? users.saveAndFlush(worker(center, "Equipo")) : null;
        center.setOwnerId(owner.getId());
        return new NewCenter(centers.saveAndFlush(center), owner, worker);
    }

    private static User worker(Center center, String name) {
        return User.builder().name(name + " " + UUID.randomUUID()).email(UUID.randomUUID() + "@ejemplo.com")
                .password("{noop}no-se-usa").role(Role.WORKER).center(center).build();
    }

    private Treatment addTreatment(Center center, boolean hidden) {
        Treatment template = treatments.findAll().getFirst();
        return treatments.saveAndFlush(Treatment.builder().name("Manicura").description("Prueba").price(10.0)
                .duration(30).type(template.getType()).center(center).hidden(hidden).build());
    }

    private Center reload(NewCenter c) {
        return centers.findById(c.center().getId()).orElseThrow();
    }

    private Center publish(NewCenter c) {
        Center center = reload(c);
        center.setPublished(true);
        return centers.saveAndFlush(center);
    }

    private String dashboardOf(User worker) throws Exception {
        return mvc.perform(get("/worker/dashboard").with(user(AppUserDetails.from(worker))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void ownerOfANewCenterSeesOnlyWhatIsLeft() throws Exception {
        NewCenter c = newCenter();

        String page = dashboardOf(c.owner());
        assertTrue(page.contains("Primeros pasos"));
        // Ya tiene equipo: ese paso no sale y cuenta como hecho
        assertTrue(page.contains("Te quedan 4 pasos"));
        assertFalse(page.contains("Invita a tu equipo"));
        assertTrue(page.contains("Crea tu carta"));
        assertTrue(page.contains("Pon una foto del centro"));
        // El horario no es un paso: el alta ya lo exige
        assertTrue(page.contains("Comparte tu enlace"));
        assertTrue(page.contains("Haz una reserva de prueba"));
        assertTrue(page.contains("href=\"/worker/center/centro#foto\""));
        // Sin publicar, el enlace no abre nada: ni botón para copiarlo ni para abrirlo
        assertTrue(page.contains("Estamos revisando tu centro"));
        assertTrue(page.contains("Cuando publiquemos tu centro"));
        assertFalse(page.contains("data-copy=\"firstStepsLink\""));
        assertFalse(page.contains("/worker/center/qr.svg"));
    }

    @Test
    void eachStepLeavesTheCardAsSoonAsItIsDone() throws Exception {
        NewCenter c = newCenter();
        addTreatment(c.center(), false);
        Center center = reload(c);
        center.setPhotoUpdatedAt(LocalDateTime.now());
        centers.saveAndFlush(center);

        String page = dashboardOf(c.owner());
        assertTrue(page.contains("Te quedan 2 pasos"));
        assertFalse(page.contains("Crea tu carta"));
        assertFalse(page.contains("Pon una foto del centro"));
        assertTrue(page.contains("Comparte tu enlace"));
    }

    @Test
    void theLastStepIsCountedInSingular() throws Exception {
        NewCenter c = newCenter();
        addTreatment(c.center(), false);
        Center center = publish(c);
        center.setPhotoUpdatedAt(LocalDateTime.now());
        center.setLinkSharedAt(LocalDateTime.now());
        centers.saveAndFlush(center);

        String page = dashboardOf(c.owner());
        assertTrue(page.contains("Te queda 1 paso"));
        assertTrue(page.contains("Haz una reserva de prueba"));
    }

    @Test
    void theTestBookingSaysHowToUndoIt() throws Exception {
        NewCenter c = newCenter();
        addTreatment(c.center(), false);
        publish(c);
        String page = dashboardOf(c.owner());
        assertTrue(page.contains("con un correo distinto del tuyo"));
        assertTrue(page.contains("Después recházala en «Por aprobar»."));

        // Con las citas automáticas nace confirmada: hay que anularla para que no cuente como visita
        Center center = reload(c);
        center.setAutoAcceptBookings(true);
        centers.saveAndFlush(center);
        try {
            page = dashboardOf(c.owner());
            assertFalse(page.contains("recházala"));
            assertTrue(page.contains("anúlala después en la agenda"));
        } finally {
            // Esta clase no deshace sus cambios (no es @Transactional): otros tests comprueban que ningún centro
            // empieza con las citas automáticas
            center.setAutoAcceptBookings(false);
            centers.saveAndFlush(center);
        }
    }

    @Test
    void aPendingInvitationCountsAsTeam() {
        NewCenter c = newCenter(false);
        User former = users.saveAndFlush(User.builder().name("Antes en otro centro " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").password("{noop}no-se-usa").role(Role.WORKER).build());
        assertFalse(firstSteps.stepsFor(c.center().getId()).hasTeam());

        invitations.inviteToTeam(former, reload(c));
        assertTrue(firstSteps.stepsFor(c.center().getId()).hasTeam(), "Aún no ha aceptado, pero ya está invitada");

        // Si la invitación caduca sin aceptarla, el paso vuelve
        invitationRepository.findByUserId(former.getId()).forEach(invitation -> {
            invitation.setExpiresAt(LocalDateTime.now().minusDays(1));
            invitationRepository.saveAndFlush(invitation);
        });
        assertFalse(firstSteps.stepsFor(c.center().getId()).hasTeam());
    }

    @Test
    void hiddenTreatmentsDoNotCountAsAMenu() {
        NewCenter c = newCenter();
        addTreatment(c.center(), true);
        assertFalse(firstSteps.stepsFor(c.center().getId()).hasTreatments());

        addTreatment(c.center(), false);
        FirstSteps steps = firstSteps.stepsFor(c.center().getId());
        assertTrue(steps.hasTreatments());
        assertFalse(steps.hasPhoto());
        assertFalse(steps.done());
    }

    @Test
    void ownerWithoutTeamCanSkipTheTeamStep() throws Exception {
        NewCenter c = newCenter(false);
        assertTrue(dashboardOf(c.owner()).contains("Invita a tu equipo"));

        mvc.perform(post("/worker/center/first-steps/alone").with(user(AppUserDetails.from(c.owner()))).with(csrf()))
                .andExpect(redirectedUrl("/worker/dashboard#primeros-pasos"));

        assertTrue(reload(c).isWorksAlone());
        assertFalse(dashboardOf(c.owner()).contains("Invita a tu equipo"));
    }

    @Test
    void copyingTheLinkCountsOnlyOncePublishedWithAMenu() throws Exception {
        NewCenter c = newCenter();
        mvc.perform(post("/worker/center/link/shared").with(user(AppUserDetails.from(c.owner()))).with(csrf()))
                .andExpect(status().isNoContent());
        assertNull(reload(c).getLinkSharedAt(), "Sin publicar, el enlace aún no abre nada");

        // Publicado pero sin carta: la ficha no tiene nada que reservar
        publish(c);
        String page = dashboardOf(c.owner());
        assertTrue(page.contains("Primero crea tu carta"));
        assertFalse(page.contains("data-copy-notify"));
        assertFalse(page.contains("/worker/center/qr.svg"));
        mvc.perform(post("/worker/center/link/shared").with(user(AppUserDetails.from(c.owner()))).with(csrf()))
                .andExpect(status().isNoContent());
        assertNull(reload(c).getLinkSharedAt(), "Sin carta, compartir el enlace aún no sirve");

        addTreatment(c.center(), false);
        page = dashboardOf(c.owner());
        assertFalse(page.contains("Primero crea tu carta"));
        // Enlace visible (si el portapapeles falla se selecciona) y el paso sale sin recargar con js/pages/first-steps.js
        assertTrue(page.contains("data-step=\"link\""));
        assertTrue(page.contains("id=\"firstStepsLink\" readonly"));
        assertTrue(page.contains("data-copy-notify=\"/worker/center/link/shared\""));
        assertTrue(page.contains("/js/pages/first-steps"));
        // Reserva de prueba: QR para el móvil, no un enlace que se abre con la sesión del centro
        assertTrue(page.contains("/worker/center/qr.svg"));
        assertFalse(page.contains("target=\"_blank\" rel=\"noopener\">Abrir mi enlace"));

        mvc.perform(post("/worker/center/link/shared").with(user(AppUserDetails.from(c.owner()))).with(csrf()))
                .andExpect(status().isNoContent());
        assertNotNull(reload(c).getLinkSharedAt());
        assertFalse(dashboardOf(c.owner()).contains("Comparte tu enlace"));
    }

    @Test
    void onlyTheOwnerMarksTheLinkAsShared() throws Exception {
        NewCenter c = newCenter();
        publish(c);

        mvc.perform(post("/worker/center/link/shared").with(user(AppUserDetails.from(c.worker()))).with(csrf()));
        mvc.perform(post("/worker/center/first-steps/hide").with(user(AppUserDetails.from(c.worker()))).with(csrf()));

        assertNull(reload(c).getLinkSharedAt());
        assertNull(reload(c).getFirstStepsDoneAt());
    }

    @Test
    void theFirstBookingFromAClientIsTheTestBooking() {
        NewCenter c = newCenter();
        Treatment treatment = addTreatment(c.center(), false);
        publish(c);
        User client = users.saveAndFlush(User.builder().name("Clienta " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").password("{noop}no-se-usa").role(Role.CLIENT).build());
        LocalDate tuesday = LocalDate.now().plusWeeks(3).with(TemporalAdjusters.next(DayOfWeek.TUESDAY));
        assertFalse(firstSteps.stepsFor(c.center().getId()).testBooked());

        bookingService.requestBooking(client.getId(), c.center().getId(), treatment.getId(),
                LocalDateTime.of(tuesday, LocalTime.of(11, 0)));

        assertTrue(firstSteps.stepsFor(c.center().getId()).testBooked());
    }

    @Test
    void theCardGoesAwayWhenEverythingIsDoneAndDoesNotComeBack() throws Exception {
        NewCenter c = newCenter();
        Treatment treatment = addTreatment(c.center(), false);
        Center center = publish(c);
        center.setPhotoUpdatedAt(LocalDateTime.now());
        center.setLinkSharedAt(LocalDateTime.now());
        center.setFirstClientBookingAt(LocalDateTime.now());
        centers.saveAndFlush(center);

        assertFalse(dashboardOf(c.owner()).contains("first-steps"));
        assertNotNull(reload(c).getFirstStepsDoneAt());

        // Aunque después falte algo (se quita la foto y la carta), la tarjeta ya no vuelve
        center = reload(c);
        center.setPhotoUpdatedAt(null);
        centers.saveAndFlush(center);
        treatment.setHidden(true);
        treatments.saveAndFlush(treatment);
        assertFalse(dashboardOf(c.owner()).contains("first-steps"));
        assertFalse(dashboardOf(c.worker()).contains("first-steps"));
    }

    @Test
    void ownerCanHideTheCard() throws Exception {
        NewCenter c = newCenter();
        assertTrue(dashboardOf(c.owner()).contains("first-steps"));

        mvc.perform(post("/worker/center/first-steps/hide").with(user(AppUserDetails.from(c.owner()))).with(csrf()))
                .andExpect(redirectedUrl("/worker/dashboard"));

        assertFalse(dashboardOf(c.owner()).contains("first-steps"));
    }

    @Test
    void ownerIsToldThatBookingsCanBeAcceptedAutomatically() throws Exception {
        NewCenter c = newCenter();

        assertTrue(dashboardOf(c.owner()).contains("href=\"/worker/center/reservas#reservas\""));

        Center center = reload(c);
        center.setAutoAcceptBookings(true);
        centers.saveAndFlush(center);
        String page = dashboardOf(c.owner());
        assertTrue(page.contains("Primeros pasos"));
        assertFalse(page.contains("Actívalo en Ajustes"));
        // Lo deja como estaba: otros tests comprueban que ningún centro empieza con las citas automáticas
        center.setAutoAcceptBookings(false);
        centers.saveAndFlush(center);
    }

    @Test
    void theTeamOnlySeesWhetherTheCenterIsPublished() throws Exception {
        NewCenter c = newCenter();

        String page = dashboardOf(c.worker());
        assertTrue(page.contains("Tu centro"));
        assertTrue(page.contains("En revisión"));
        assertFalse(page.contains("Crea tu carta"));
        assertFalse(page.contains("Actívalo en Ajustes"));

        publish(c);
        assertFalse(dashboardOf(c.worker()).contains("first-steps"));
        assertTrue(dashboardOf(c.owner()).contains("first-steps"));
    }

    @Test
    void demoCentersDoNotShowTheCard() throws Exception {
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("first-steps"))));
    }

    @Test
    void bookingSettingsExplainWhereToPutTheLink() throws Exception {
        NewCenter c = newCenter();
        publish(c);

        String ownerPage = mvc.perform(get("/worker/center/reservas").with(user(AppUserDetails.from(c.owner()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(ownerPage.contains("Dónde ponerlo"));
        assertTrue(ownerPage.contains("Añadir enlace externo"));
        assertTrue(ownerPage.contains("<details class=\"share-guide-item\">"));
        assertTrue(ownerPage.contains("value=\"Pide tu cita aquí: http"));
        assertTrue(ownerPage.contains("data-copy-notify=\"/worker/center/link/shared\""));

        // El equipo ve el enlace y la guía, pero copiarlo no cuenta: no es su tarjeta
        String teamPage = mvc.perform(get("/worker/center/reservas").with(user(AppUserDetails.from(c.worker()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(teamPage.contains("Dónde ponerlo"));
        assertFalse(teamPage.contains("data-copy-notify"));
        assertFalse(teamPage.contains("Aceptar las citas automáticamente"));

        Center center = reload(c);
        center.setLinkSharedAt(LocalDateTime.now());
        centers.saveAndFlush(center);
        String afterSharing = mvc.perform(get("/worker/center/reservas").with(user(AppUserDetails.from(c.owner()))))
                .andReturn().getResponse().getContentAsString();
        assertFalse(afterSharing.contains("data-copy-notify"));
    }

    @Test
    void emptyMenuHasADrawingAndAButtonWithText() throws Exception {
        NewCenter c = newCenter();

        mvc.perform(get("/worker/treatments").with(user(AppUserDetails.from(c.owner()))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tu carta está vacía")))
                .andExpect(content().string(containsString("class=\"fs-art\"")))
                .andExpect(content().string(containsString("<i class=\"lucide-plus\" aria-hidden=\"true\"></i> Añadir tratamiento")));
        mvc.perform(get("/worker/treatments").with(user(AppUserDetails.from(c.worker()))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Todavía no hay tratamientos")))
                .andExpect(content().string(not(containsString("Tu carta está vacía"))));
    }
}
