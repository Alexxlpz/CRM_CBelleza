package com.alexxlpz.crm_cbelleza;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import java.util.List;
import com.alexxlpz.crm_cbelleza.services.InventoryService;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.Inventory;
import com.alexxlpz.crm_cbelleza.forms.NewClientForm;
import com.alexxlpz.crm_cbelleza.services.ClientCardService;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.InventoryRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Un trabajador no puede ver ni modificar datos de otro centro (antes bastaba con cambiar el id en la URL). */
@SpringBootTest
@AutoConfigureMockMvc
class CenterIsolationTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private InventoryRepository inventory;
    @Autowired
    private ClientCardService clientCards;
    @Autowired
    private com.alexxlpz.crm_cbelleza.repositories.CenterRepository centers;
    @Autowired
    private com.alexxlpz.crm_cbelleza.repositories.CenterPhotoRepository centerPhotos;
    @Autowired
    private com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository treatments;
    @Autowired
    private com.alexxlpz.crm_cbelleza.repositories.ReviewRepository reviews;

    private Long centerOf(String email) {
        return users.findByEmailIgnoreCase(email).orElseThrow().getCenter().getId();
    }

    @Test
    void workerCannotApproveAppointmentOfAnotherCenter() throws Exception {
        Appointment foreign = appointments.findByCenterIdOrderByDateTimeDesc(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        var statusBefore = appointments.findById(foreign.getId()).orElseThrow().getStatus();

        mvc.perform(post("/worker/appointments/" + foreign.getId() + "/approve").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());

        assertEquals(statusBefore, appointments.findById(foreign.getId()).orElseThrow().getStatus());
    }

    @Test
    void workerCannotWriteTreatmentSummaryOfAnotherCenter() throws Exception {
        Appointment foreign = appointments.findByCenterIdOrderByDateTimeDesc(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();

        mvc.perform(post("/worker/appointments/" + foreign.getId() + "/summary").param("summary", "Intruso").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());

        assertEquals(null, appointments.findById(foreign.getId()).orElseThrow().getTreatmentSummary());
    }

    @Test
    void workerCannotSellProductsOrRedeemPointsInAnotherCenter() throws Exception {
        // Un cliente del centro 1 que no es cliente del centro 2
        Long otherCenter = centerOf(TestUsers.WORKER_CENTER_2);
        Long clientId = appointments.findByCenterIdOrderByDateTimeDesc(centerOf(TestUsers.WORKER_CENTER_1)).stream()
                .map(app -> app.getClient().getId())
                .filter(id -> {
                    try {
                        clientCards.requireClientOfCenter(otherCenter, id);
                        return false;
                    } catch (com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException e) {
                        return true;
                    }
                })
                .findFirst().orElseThrow();
        Inventory foreignItem = inventory.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        int stockBefore = foreignItem.getStock();

        mvc.perform(post("/worker/clients/" + clientId + "/sales").param("inventoryId", foreignItem.getId().toString())
                        .param("quantity", "1").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/worker/clients/" + clientId + "/loyalty/redeem").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        // «Anular» un canje: la tarjeta de un cliente de otro centro no existe para él
        mvc.perform(post("/worker/clients/" + clientId + "/loyalty/1/undo").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());

        assertEquals(stockBefore, inventory.findById(foreignItem.getId()).orElseThrow().getStock());
    }

    @Test
    void ownerCannotReportAReviewOfAnotherCenter() throws Exception {
        // Esta clase no deshace sus cambios: la cita y la reseña se borran al terminar
        Long center1 = centerOf(TestUsers.WORKER_CENTER_1);
        var sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        var treatment = treatments.findByCenterId(center1).getFirst();
        java.time.LocalDateTime at = java.time.LocalDateTime.now().minusDays(5).withHour(10).withMinute(0).withSecond(0).withNano(0);
        Appointment done = appointments.save(Appointment.builder()
                .dateTime(at).treatment(treatment).center(centers.getReferenceById(center1)).client(sofia)
                .status(com.alexxlpz.crm_cbelleza.entities.AppointmentStatus.COMPLETED).price(treatment.getPrice())
                .createdAt(at.minusDays(3)).build());
        var review = reviews.save(com.alexxlpz.crm_cbelleza.entities.Review.builder()
                .appointment(done).center(done.getCenter()).client(sofia).rating(2).comment("Reseña del centro 1")
                .createdAt(at.plusDays(1)).build());
        try {
            mvc.perform(post("/worker/reviews/" + review.getId() + "/report")
                            .param("reason", "Intento de denunciar una reseña ajena").with(csrf())
                            .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                    .andExpect(status().isNotFound());

            assertEquals(null, reviews.findById(review.getId()).orElseThrow().getReportedAt());
        } finally {
            reviews.deleteById(review.getId());
            appointments.deleteById(done.getId());
        }
    }

    @Test
    void centerRulesOnlyChangeTheOwnCenter() throws Exception {
        Long own = centerOf(TestUsers.WORKER_CENTER_2);
        Long other = centerOf(TestUsers.WORKER_CENTER_1);
        String otherBefore = centers.findById(other).orElseThrow().getBookingRules();
        try {
            mvc.perform(post("/worker/center/rules").param("rules", "Llega 5 minutos antes.").with(csrf())
                            .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                    .andExpect(status().is3xxRedirection());
            assertEquals("Llega 5 minutos antes.", centers.findById(own).orElseThrow().getBookingRules());
            assertEquals(otherBefore, centers.findById(other).orElseThrow().getBookingRules());
        } finally {
            var center = centers.findById(own).orElseThrow();
            center.setBookingRules(null);
            centers.save(center);
        }
    }

    @Test
    void workerCannotPutOnOfferATreatmentOfAnotherCenter() throws Exception {
        var foreign = treatments.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();

        mvc.perform(post("/worker/treatments/" + foreign.getId() + "/offer").param("offerPrice", "1").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/worker/treatments/" + foreign.getId() + "/offer/delete").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());

        assertEquals(foreign.getOfferPrice(), treatments.findById(foreign.getId()).orElseThrow().getOfferPrice());
    }

    @Test
    void workerCannotChangeStockOfAnotherCenter() throws Exception {
        Inventory foreign = inventory.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        int stockBefore = foreign.getStock();

        mvc.perform(post("/worker/inventory/" + foreign.getId() + "/adjust-stock").param("change", "5").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/worker/inventory/" + foreign.getId() + "/delete").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());

        assertEquals(stockBefore, inventory.findById(foreign.getId()).orElseThrow().getStock());
    }

    @Test
    void workerCannotOpenClientCardOfAnotherCenter() throws Exception {
        Long clientOfCenter1 = clientCards.createClientManually(centerOf(TestUsers.WORKER_CENTER_1),
                new NewClientForm("Cliente Aislado", "+34 699 000 111", null, "Solo en el centro 1"), null).clientId();
        mvc.perform(get("/worker/clients/" + clientOfCenter1).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk());
        mvc.perform(get("/worker/clients/" + clientOfCenter1).with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
    }

    /** «Añadir al calendario»: el .ics de una cita solo se lo descarga su clienta (otra cuenta cliente, 404). */
    @Test
    void clientCannotDownloadTheCalendarFileOfAnotherClient() throws Exception {
        var sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        Appointment hers = appointments.findAll().stream()
                .filter(a -> a.getClient() != null && a.getClient().getId().equals(sofia.getId()))
                .filter(a -> a.getStatus() == com.alexxlpz.crm_cbelleza.entities.AppointmentStatus.CONFIRMED)
                .findFirst().orElseThrow();
        var other = users.findAll().stream()
                .filter(u -> u.getRole() == com.alexxlpz.crm_cbelleza.entities.Role.CLIENT && !u.getId().equals(sofia.getId()))
                .findFirst().orElseThrow();

        mvc.perform(get("/client/appointments/" + hers.getId() + "/calendario.ics").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk());
        mvc.perform(get("/client/appointments/" + hers.getId() + "/calendario.ics")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(
                                com.alexxlpz.crm_cbelleza.security.AppUserDetails.from(other))))
                .andExpect(status().isNotFound());
    }

    /** Fallo #3: dar de alta un cliente con el teléfono o correo de un cliente de otro centro no enlaza su cuenta. */
    @Test
    void manualClientNeverLinksAccountsOfOtherCenters() {
        var sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        // Un centro en el que Sofía no es clienta (ni ficha ni citas)
        Long center2 = Stream.of(TestUsers.WORKER_CENTER_2, "marco@cbelleza.com", "ana@cbelleza.com")
                .map(this::centerOf)
                .filter(center -> appointments.findByCenterIdOrderByDateTimeDesc(center).stream()
                        .noneMatch(a -> a.getClient() != null && a.getClient().getId().equals(sofia.getId())))
                .findFirst()
                .orElseThrow();

        var created = clientCards.createClientManually(center2,
                new NewClientForm("Otra Persona", sofia.getPhone(), sofia.getEmail(), null), null);

        org.junit.jupiter.api.Assertions.assertNotEquals(sofia.getId(), created.clientId(), "se crea un cliente local");
        org.junit.jupiter.api.Assertions.assertTrue(created.emailSkipped(), "el correo en uso no se guarda");
        assertEquals("Otra Persona", users.findById(created.clientId()).orElseThrow().getName());
    }

    @Test
    void workerCannotSellStockOfAnotherCenterFromInventory() throws Exception {
        Inventory foreign = inventory.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        var sofia = users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow();
        mvc.perform(post("/worker/inventory/sales").with(csrf())
                        .param("clientId", String.valueOf(sofia.getId()))
                        .param("inventoryId", String.valueOf(foreign.getId()))
                        .param("quantity", "1")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isNotFound());
        assertEquals(foreign.getStock(), inventory.findById(foreign.getId()).orElseThrow().getStock());
    }

    @Test
    void workerCanAdjustOwnStock() throws Exception {
        Inventory own = inventory.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", "1").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk());
        assertEquals(own.getStock() + 1, inventory.findById(own.getId()).orElseThrow().getStock());
    }

    @Test
    void stockAdjustmentsHaveLimitsAndNeverOverflow() throws Exception {
        Inventory own = inventory.findByCenterId(centerOf(TestUsers.WORKER_CENTER_1)).getFirst();
        int before = own.getStock();
        // Más de 10 de una vez, 0 o un número que no cabe: no se toca el stock
        for (String change : List.of("11", "-11", "0")) {
            mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", change).with(csrf())
                            .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                    .andExpect(status().isConflict());
        }
        mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", "3000000000").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().is4xxClientError());
        assertEquals(before, inventory.findById(own.getId()).orElseThrow().getStock());

        // Nunca pasa de 999 ni baja de 0
        own.setStock(InventoryService.MAX_STOCK - 2);
        inventory.save(own);
        mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", "10").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(InventoryService.MAX_STOCK));
        mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", "1").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isConflict());
        own.setStock(5);
        inventory.save(own);
        mvc.perform(post("/worker/inventory/" + own.getId() + "/adjust-stock").param("change", "-10").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(jsonPath("$.stock").value(0));
    }

    @Test
    void availabilityOfACenterUnderReviewIsNotPublic() throws Exception {
        var center = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter();
        mvc.perform(get("/api/centers/" + center.getId() + "/availability")).andExpect(status().isOk());
        center.setPublished(false);
        centers.save(center);
        try {
            mvc.perform(get("/api/centers/" + center.getId() + "/availability")).andExpect(status().isNotFound());
            mvc.perform(get("/api/centers/" + center.getId() + "/availability").with(TestUsers.as(users, TestUsers.CLIENT)))
                    .andExpect(status().isNotFound());
        } finally {
            // Esta clase no es @Transactional: se deja el centro como estaba para los demás tests
            center.setPublished(true);
            centers.save(center);
        }
    }

    @Test
    void workerCannotSeePhotoOfAnotherCenterStillUnderReview() throws Exception {
        var center = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter();
        center.setPublished(false);
        center.setPhotoUpdatedAt(LocalDateTime.now());
        centers.save(center);
        centerPhotos.save(new com.alexxlpz.crm_cbelleza.entities.CenterPhoto(center.getId(), "image/jpeg", new byte[]{1, 2, 3}));
        try {
            mvc.perform(get("/centers/" + center.getId() + "/photo").with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/centers/" + center.getId() + "/photo").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                    .andExpect(status().isOk());
        } finally {
            // Esta clase no es @Transactional: se deja el centro como estaba para los demás tests
            centerPhotos.deleteById(center.getId());
            center.setPublished(true);
            center.setPhotoUpdatedAt(null);
            centers.save(center);
        }
    }

    @Test
    void analyticsOnlyShowClientsOfOwnCenter() throws Exception {
        // Carmen Morales solo ha venido al centro 1
        mvc.perform(get("/worker/analytics").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Carmen Morales")));
        mvc.perform(get("/worker/analytics").with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Carmen Morales"))));
        mvc.perform(get("/worker/analytics").param("anio", "").with(TestUsers.as(users, TestUsers.WORKER_CENTER_2)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Carmen Morales"))));
    }
}
