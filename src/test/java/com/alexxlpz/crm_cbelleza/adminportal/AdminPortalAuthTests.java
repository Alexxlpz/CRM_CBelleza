package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalAuth.Access;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalAuth.CodeOutcome;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalAuth.PasswordOutcome;
import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.UserActivityInterceptor;
import com.alexxlpz.crm_cbelleza.services.UserActivityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.IContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Frenos y caducidades del portal del creador con un reloj de mentira (sin Spring): bloqueo global y avisos al correo
 * del portal (E1), intentos atómicos (E2), código de 10 minutos, sesión de 8 horas y 30 minutos sin actividad (M1), y
 * que un fallo al apuntar el día de uso no rompe la página (E9).
 */
class AdminPortalAuthTests {

    private static final String EMAIL = "yo@cuquora.test";
    private static final String PASSWORD = "ContrasenaLarga2026";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-17T10:00:00Z"));
    private final EmailGateway gateway = mock(EmailGateway.class);
    private final AdminPortalAlerts alerts = mock(AdminPortalAlerts.class);
    private final AdminActionLog actions = mock(AdminActionLog.class);
    private final CountingEncoder encoder = new CountingEncoder();
    private AdminPortalAuth auth;

    @BeforeEach
    void setUp() {
        ITemplateEngine templates = mock(ITemplateEngine.class);
        when(templates.process(anyString(), any(IContext.class))).thenReturn("<p>correo</p>");
        auth = new AdminPortalAuth(new AdminPortalSettings("/portal-unidad-1234", EMAIL, PASSWORD), encoder, gateway,
                templates, alerts, actions, clock);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // ---- Código y sesión (M1) ----

    @Test
    void theCodeExpiresAfterTenMinutes() {
        MockHttpSession session = new MockHttpSession();
        assertEquals(PasswordOutcome.CODE_SENT, auth.checkPassword(EMAIL, PASSWORD, "10.0.0.1", session));
        String code = lastCode();
        clock.advance(AdminPortalAuth.CODE_VALIDITY);
        assertEquals(CodeOutcome.EXPIRED, auth.checkCode(code, "10.0.0.1", session));
        assertEquals(Access.NONE, auth.access(session));
    }

    @Test
    void theSessionEndsAfterEightHoursEvenWithActivity() {
        MockHttpSession session = signIn();
        for (int i = 0; i < 8 * 3 - 1; i++) {
            clock.advance(Duration.ofMinutes(20));
            assertEquals(Access.SIGNED_IN, auth.access(session), "a las " + (i + 1) * 20 + " minutos");
        }
        clock.advance(Duration.ofMinutes(20));
        assertEquals(Access.EXPIRED, auth.access(session));
        assertEquals(Access.NONE, auth.access(session), "caducada una vez, se olvida");
    }

    @Test
    void theSessionEndsAfterThirtyMinutesWithoutOpeningThePortal() {
        MockHttpSession session = signIn();
        clock.advance(AdminPortalAuth.IDLE_LIMIT.minusMinutes(1));
        assertEquals(Access.SIGNED_IN, auth.access(session));
        // Abrir una página del portal vuelve a contar los 30 minutos
        clock.advance(AdminPortalAuth.IDLE_LIMIT.minusMinutes(1));
        assertEquals(Access.SIGNED_IN, auth.access(session));
        clock.advance(AdminPortalAuth.IDLE_LIMIT);
        assertEquals(Access.EXPIRED, auth.access(session));
        verify(actions).record(eq(AdminActionLog.Action.SIGNED_IN), isNull(), isNull(), eq("10.0.0.1"));
    }

    // ---- Frenos (E1) ----

    @Test
    void manyFailuresFromManyIpsCloseThePortalForThirtyMinutesAndWarnByEmail() {
        failFromIps(AdminPortalAuth.MAX_GLOBAL_FAILURES);
        verify(alerts).send(argThat(subject -> subject.contains("cerrado")), argThat(vars -> Boolean.TRUE.equals(vars.get("globalLock"))));
        verify(actions).record(eq(AdminActionLog.Action.PORTAL_LOCKED), isNull(), anyString(), anyString());
        assertTrue(auth.globalLockedUntil() != null);

        // Cerrado para todos, también con la contraseña buena desde otra IP
        assertEquals(PasswordOutcome.BLOCKED, auth.checkPassword(EMAIL, PASSWORD, "192.168.1.1", new MockHttpSession()));
        clock.advance(AdminPortalAuth.GLOBAL_LOCK.minusSeconds(1));
        assertEquals(PasswordOutcome.BLOCKED, auth.checkPassword(EMAIL, PASSWORD, "192.168.1.1", new MockHttpSession()));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(PasswordOutcome.CODE_SENT, auth.checkPassword(EMAIL, PASSWORD, "192.168.1.1", new MockHttpSession()));

        // Otra vez antes de una hora: se cierra, pero sin otro correo
        failFromIps(AdminPortalAuth.MAX_GLOBAL_FAILURES);
        verify(alerts, times(1)).send(anyString(), anyMap());
        clock.advance(AdminPortalAuth.GLOBAL_LOCK);
        clock.advance(AdminPortalAuth.ALERT_INTERVAL);
        failFromIps(AdminPortalAuth.MAX_GLOBAL_FAILURES);
        verify(alerts, times(2)).send(anyString(), anyMap());
    }

    @Test
    void attemptsFromABlockedIpDoNotCountTowardsClosingThePortal() {
        MockHttpSession session = new MockHttpSession();
        for (int i = 0; i < AdminPortalAuth.MAX_IP_FAILURES; i++) {
            assertEquals(PasswordOutcome.WRONG, auth.checkPassword(EMAIL, "mala-" + i, "10.9.9.9", session));
        }
        for (int i = 0; i < 100; i++) {
            assertEquals(PasswordOutcome.BLOCKED, auth.checkPassword(EMAIL, "mala-" + i, "10.9.9.9", session));
        }
        assertEquals(PasswordOutcome.CODE_SENT, auth.checkPassword(EMAIL, PASSWORD, "10.1.1.1", new MockHttpSession()));
        verify(alerts, never()).send(anyString(), anyMap());
    }

    @Test
    void threeLockedIpsInADayWarnByEmail() {
        for (int ip = 1; ip <= AdminPortalAuth.IP_LOCKS_FOR_ALERT; ip++) {
            for (int i = 0; i < AdminPortalAuth.MAX_IP_FAILURES; i++) {
                auth.checkPassword(EMAIL, "mala", "10.7.0." + ip, new MockHttpSession());
            }
            if (ip < AdminPortalAuth.IP_LOCKS_FOR_ALERT) {
                verify(alerts, never()).send(anyString(), anyMap());
            }
        }
        verify(alerts).send(anyString(), argThat(vars -> Boolean.FALSE.equals(vars.get("globalLock"))
                && String.valueOf(vars.get("ips")).contains("10.7.0.3")));
    }

    // ---- Intentos atómicos (E2) ----

    @Test
    void aBurstOfWrongCodesAtOnceCannotTryMoreThanFive() throws Exception {
        MockHttpSession session = new MockHttpSession();
        auth.checkPassword(EMAIL, PASSWORD, "10.0.0.1", session);
        String code = lastCode();
        String wrong = code.equals("000000") ? "111111" : "000000";
        encoder.matches.set(0);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CodeOutcome>> results = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String ip = "10.5." + (i / 4) + "." + i; // IPs distintas: que no lo pare el freno por IP
            results.add(pool.submit(() -> {
                start.await();
                return auth.checkCode(wrong, ip, session);
            }));
        }
        start.countDown();
        for (Future<CodeOutcome> result : results) {
            result.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(AdminPortalAuth.MAX_CODE_ATTEMPTS, encoder.matches.get(), "solo se comprueban 5 códigos");
        assertEquals(CodeOutcome.EXPIRED, auth.checkCode(code, "10.0.0.1", session), "y el bueno ya no vale");
    }

    // ---- Días de uso (E9) ----

    @Test
    void aDatabaseFailureWhileRecordingTheDayDoesNotBreakThePage() {
        JdbcTemplate failing = mock(JdbcTemplate.class);
        when(failing.update(anyString(), any(Object[].class))).thenThrow(new QueryTimeoutException("tiempo agotado"));
        UserActivityService activity = new UserActivityService(failing, clock);
        assertDoesNotThrow(() -> activity.recordVisit(7L));

        AppUserDetails user = mock(AppUserDetails.class);
        when(user.getId()).thenReturn(7L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        UserActivityInterceptor interceptor = new UserActivityInterceptor(activity);
        assertTrue(assertDoesNotThrow(() -> interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object())));
        // No se da por apuntado: lo vuelve a intentar en la siguiente página
        verify(failing, atLeastOnce()).update(anyString(), any(Object[].class));
        assertDoesNotThrow(() -> activity.recordVisit(7L));
        verify(failing, times(3)).update(anyString(), any(Object[].class));
    }

    // ---- Ayudas ----

    private MockHttpSession signIn() {
        MockHttpSession session = new MockHttpSession();
        assertEquals(PasswordOutcome.CODE_SENT, auth.checkPassword(EMAIL, PASSWORD, "10.0.0.1", session));
        assertEquals(CodeOutcome.SIGNED_IN, auth.checkCode(lastCode(), "10.0.0.1", session));
        assertEquals(Access.SIGNED_IN, auth.access(session));
        return session;
    }

    /** Tantos fallos de contraseña, repartidos en IPs distintas (4 por IP: ninguna llega a bloquearse). */
    private void failFromIps(int failures) {
        for (int i = 0; i < failures; i++) {
            auth.checkPassword(EMAIL, "mala-" + i, "10.3." + clock.instant().getEpochSecond() % 1000 + "." + (i / 4),
                    new MockHttpSession());
        }
    }

    private String lastCode() {
        ArgumentCaptor<EmailMessage> sent = ArgumentCaptor.forClass(EmailMessage.class);
        verify(gateway, atLeastOnce()).send(sent.capture());
        return sent.getValue().subject().substring(0, AdminPortalAuth.CODE_LENGTH);
    }

    /** Cifra «de mentira» que cuenta cuántas veces se compara un código. */
    private static final class CountingEncoder implements PasswordEncoder {
        final AtomicInteger matches = new AtomicInteger();

        @Override
        public String encode(CharSequence raw) {
            return "x" + raw;
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            matches.incrementAndGet();
            return encoded.equals("x" + raw);
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Europe/Madrid");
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
}
