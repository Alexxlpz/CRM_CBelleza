package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Normas del centro: las escribe el dueño en «Mi Centro» > Reservas y la clienta las lee en la ficha pública y antes
 * de pedir cita. Centro Histórico: Carlos (dueño) y Lucía (trabajadora estándar).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CenterRulesTests {

    private static final String LUCIA = "lucia.romero@cbelleza.com";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private CenterService centerService;

    private Center center;

    @BeforeEach
    void setUp() {
        center = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter();
    }

    private String savedRules() {
        return centers.findById(center.getId()).orElseThrow().getBookingRules();
    }

    @Test
    void ownerWritesRulesAndClientsReadThemBeforeBooking() throws Exception {
        mvc.perform(post("/worker/center/rules").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("rules", "  Si no puedes venir, avísanos con 24 h.   \r\n\r\n\r\n\r\nVen sin esmalte.  \n"))
                .andExpect(redirectedUrl("/worker/center/reservas#normas"))
                .andExpect(flash().attribute("rulesMessage", containsString("Normas guardadas")));
        // Sin espacios sobrantes y con una sola línea en blanco entre párrafos
        assertEquals("Si no puedes venir, avísanos con 24 h.\n\nVen sin esmalte.", savedRules());

        String slug = centerService.shortSlug(center);
        mvc.perform(get("/c/" + slug))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Normas del centro")))
                .andExpect(content().string(containsString("avísanos con 24 h")));
        mvc.perform(get("/client/centers/" + slug).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("booking-rules")))
                .andExpect(content().string(containsString("Ven sin esmalte.")));
        // El dueño ve lo guardado en el formulario
        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(content().string(containsString("action=\"/worker/center/rules\"")))
                .andExpect(content().string(containsString("Ven sin esmalte.")));
    }

    @Test
    void emptyRulesAreRemovedAndNotShown() throws Exception {
        centerService.setBookingRules(center.getId(), "Llega 5 minutos antes.");
        mvc.perform(post("/worker/center/rules").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("rules", "   \n  "))
                .andExpect(flash().attribute("rulesMessage", containsString("Normas quitadas")));
        assertNull(savedRules());

        String slug = centerService.shortSlug(center);
        mvc.perform(get("/c/" + slug))
                .andExpect(content().string(not(containsString("Normas del centro"))));
        mvc.perform(get("/client/centers/" + slug).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(content().string(not(containsString("booking-rules"))));
    }

    @Test
    void tooLongRulesAreNotSavedAndTheTextComesBack() throws Exception {
        centerService.setBookingRules(center.getId(), "Llega 5 minutos antes.");
        String tooLong = "a".repeat(CenterService.BOOKING_RULES_MAX_LENGTH + 1);
        mvc.perform(post("/worker/center/rules").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("rules", tooLong))
                .andExpect(redirectedUrl("/worker/center/reservas#normas"))
                .andExpect(flash().attribute("rulesError", containsString("hasta 500 caracteres")))
                .andExpect(flash().attribute("rulesDraft", tooLong));
        assertEquals("Llega 5 minutos antes.", savedRules());
    }

    @Test
    void onlyTheOwnerChangesTheRulesButTheTeamCanReadThem() throws Exception {
        centerService.setBookingRules(center.getId(), "Llega 5 minutos antes.");
        mvc.perform(post("/worker/center/rules").with(csrf()).with(TestUsers.as(users, LUCIA))
                        .param("rules", "Otra cosa"))
                .andExpect(redirectedUrl("/worker/center"))
                .andExpect(flash().attribute("errorMessage", containsString("Carlos Mendoza")));
        assertEquals("Llega 5 minutos antes.", savedRules());

        mvc.perform(get("/worker/center/reservas").with(TestUsers.as(users, LUCIA)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Llega 5 minutos antes.")))
                .andExpect(content().string(not(containsString("action=\"/worker/center/rules\""))));
    }
}
