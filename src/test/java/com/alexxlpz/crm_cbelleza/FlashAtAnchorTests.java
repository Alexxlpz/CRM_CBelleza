package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tras guardar en una sección, el formulario vuelve a ella con un ancla (/worker/center/centro#redes, la ficha
 * #productos…). app.js pone el aviso [data-flash] encima de esa sección para que se vea sin subir (UI2 del análisis
 * del 25 dic 2026): aquí se comprueba que cada página de destino lleva la sección y el aviso marcado.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FlashAtAnchorTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;

    @ParameterizedTest
    @CsvSource({
            "/worker/center/centro, redes, successMessage",
            "/worker/center/centro, horario, successMessage",
            "/worker/center/centro, horario-especial, errorMessage",
            "/worker/center/centro, foto, successMessage",
            "/worker/center/reservas, puntos, successMessage",
            "/worker/center/reservas, normas, errorMessage",
            "/worker/center/cuenta, mi-foto, successMessage",
            "CLIENT, productos, errorMessage",
            "CLIENT, puntos, successMessage"
    })
    void savedMessageCanBeShownAboveTheSection(String path, String section, String kind) throws Exception {
        String url = "CLIENT".equals(path)
                ? "/worker/clients/" + users.findByNameIgnoreCase(TestUsers.CLIENT).orElseThrow().getId()
                : path;
        mvc.perform(get(url).flashAttr(kind, "Guardado de prueba.")
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"" + section + "\"")))
                .andExpect(content().string(matchesPattern(
                        "(?s).*<div class=\"alert alert-[a-z]+\"[^>]*data-flash[^>]*>\\s*<i[^>]*></i>\\s*<span[^>]*>Guardado de prueba\\..*")));
    }
}
