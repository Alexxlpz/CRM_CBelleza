package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.PublicApiLimiter;
import com.alexxlpz.crm_cbelleza.security.PublicApiLimiter.Api;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Freno por IP de la API pública de centros ({@link PublicApiLimiter}): cada IP tiene su cupo por minuto para el
 * buscador y otro para las horas libres; pasado el cupo, 429 con un JSON en español y {@code Retry-After}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicApiLimitTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PublicApiLimiter limiter;
    @Autowired
    private UserRepository users;

    /** Reloj que avanza a mano. */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void eachIpHasItsOwnAllowancePerMinute() {
        TestClock clock = new TestClock();
        PublicApiLimiter small = new PublicApiLimiter(clock, 3, 2);
        for (int i = 0; i < 3; i++) {
            assertEquals(0, small.acquire(Api.SEARCH, "203.0.113.1"));
        }
        assertEquals(60, small.acquire(Api.SEARCH, "203.0.113.1"), "la cuarta búsqueda del minuto espera");
        assertEquals(0, small.acquire(Api.SEARCH, "203.0.113.2"), "otra IP no se ve afectada");
        assertEquals(0, small.acquire(Api.AVAILABILITY, "203.0.113.1"), "las horas libres tienen su propio cupo");
        assertEquals(0, small.acquire(Api.AVAILABILITY, "203.0.113.1"));
        assertTrue(small.acquire(Api.AVAILABILITY, "203.0.113.1") > 0);

        clock.now = clock.now.plusSeconds(45);
        assertEquals(15, small.acquire(Api.SEARCH, "203.0.113.1"), "Retry-After: lo que queda del minuto");
        clock.now = clock.now.plus(Duration.ofSeconds(15));
        assertEquals(0, small.acquire(Api.SEARCH, "203.0.113.1"), "pasado el minuto vuelve a tener cupo");
    }

    @Test
    void pastTheLimitTheApiAnswers429InSpanish() throws Exception {
        String ip = "198.51.100.23";
        exhaust(Api.SEARCH, ip);
        mvc.perform(get("/api/centers").with(from(ip)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(jsonPath("$.message", containsString("Espera un minuto")));
        // El cupo de las horas libres es otro, y otra IP sigue buscando
        Long centerId = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getCenter().getId();
        mvc.perform(get("/api/centers/" + centerId + "/availability").with(from(ip))).andExpect(status().isOk());
        mvc.perform(get("/api/centers").with(from("198.51.100.24"))).andExpect(status().isOk());

        exhaust(Api.AVAILABILITY, ip);
        mvc.perform(get("/api/centers/" + centerId + "/availability").with(from(ip)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message", containsString("muchas horas seguidas")));
        // Las páginas no cuentan para la API
        mvc.perform(get("/centers").with(from(ip))).andExpect(status().isOk());
    }

    /** Gasta el cupo de esa IP sin hacer las peticiones (el de los tests es muy alto para no frenar a los demás). */
    private void exhaust(Api api, String ip) {
        for (int i = 0; i < limiter.limit(api); i++) {
            limiter.acquire(api, ip);
        }
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
