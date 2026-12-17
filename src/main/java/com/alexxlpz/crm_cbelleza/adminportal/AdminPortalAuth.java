package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import java.io.Serial;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entrar al portal del creador en dos pasos: correo y contraseña del {@code .env} y, después, un código de
 * {@value #CODE_LENGTH} cifras que llega a ese correo. El estado va en la sesión HTTP, aparte de la sesión de Cuquora:
 * tener una cuenta de cliente o de trabajador (aunque sea la del correo de administración) no abre el portal.
 * <p>
 * Frenos: {@value #MAX_IP_FAILURES} fallos (contraseña o código) desde una IP la dejan fuera {@link #LOCK 15 minutos};
 * {@value #MAX_GLOBAL_FAILURES} fallos en total en {@link #GLOBAL_LOCK 30 minutos} cierran el portal a todos durante
 * otros 30 (contra quien prueba desde muchas IPs). Los intentos desde una IP bloqueada o con el portal cerrado no
 * cuentan. Al cerrarse, y tras {@value #IP_LOCKS_FOR_ALERT} bloqueos de IP en un día, llega un aviso al correo del
 * portal (uno por hora como mucho, {@link AdminPortalAlerts}) para cambiar la ruta.
 * <p>
 * Un código vale {@link #CODE_VALIDITY 10 minutos} y se anula tras {@value #MAX_CODE_ATTEMPTS} fallos; como mucho
 * salen {@value #MAX_CODES_PER_HOUR} códigos por hora. La sesión del portal dura {@link #SESSION_LIMIT 8 horas} como
 * mucho y caduca tras {@link #IDLE_LIMIT 30 minutos} sin abrir ninguna página del portal.
 * <p>
 * Comprobar la contraseña o el código y apuntar el intento van seguidos y sin que otra petición se cuele en medio
 * (sincronizado): una ráfaga de peticiones a la vez no puede probar más códigos de los permitidos.
 */
@Service
public class AdminPortalAuth {

    private static final Logger log = LoggerFactory.getLogger(AdminPortalAuth.class);

    static final String SESSION_KEY = AdminPortalAuth.class.getName() + ".state";

    public static final int CODE_LENGTH = 6;
    public static final Duration CODE_VALIDITY = Duration.ofMinutes(10);
    public static final int MAX_CODE_ATTEMPTS = 5;
    public static final int MAX_IP_FAILURES = 5;
    public static final Duration LOCK = Duration.ofMinutes(15);
    public static final int MAX_GLOBAL_FAILURES = 20;
    public static final Duration GLOBAL_LOCK = Duration.ofMinutes(30);
    public static final int IP_LOCKS_FOR_ALERT = 3;
    public static final Duration IP_LOCKS_WINDOW = Duration.ofHours(24);
    public static final Duration ALERT_INTERVAL = Duration.ofHours(1);
    public static final int MAX_CODES_PER_HOUR = 6;
    public static final Duration SESSION_LIMIT = Duration.ofHours(8);
    public static final Duration IDLE_LIMIT = Duration.ofMinutes(30);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final int CLEANUP_SIZE = 10_000;
    private static final int IPS_IN_ALERT = 5;

    private final AdminPortalSettings settings;
    private final PasswordEncoder passwordEncoder;
    private final EmailGateway emailGateway;
    private final ITemplateEngine templateEngine;
    private final AdminPortalAlerts alerts;
    private final AdminActionLog actions;
    private final Clock clock;

    private final Map<String, Failures> ipFailures = new ConcurrentHashMap<>();
    private final Deque<Failure> globalFailures = new ArrayDeque<>();
    private final Deque<Failure> ipLocks = new ArrayDeque<>();
    private final Deque<Instant> codesSent = new ArrayDeque<>();
    private Instant globalLockedUntil;
    private Instant lastAlertAt;

    public AdminPortalAuth(AdminPortalSettings settings, PasswordEncoder passwordEncoder, EmailGateway emailGateway,
                           ITemplateEngine templateEngine, AdminPortalAlerts alerts, AdminActionLog actions, Clock clock) {
        this.settings = settings;
        this.passwordEncoder = passwordEncoder;
        this.emailGateway = emailGateway;
        this.templateEngine = templateEngine;
        this.alerts = alerts;
        this.actions = actions;
        this.clock = clock;
    }

    /** Resultado del primer paso. */
    public enum PasswordOutcome {
        /** Correo y contraseña bien: código enviado, falta escribirlo. */
        CODE_SENT,
        /** Correo o contraseña mal (no se dice cuál). */
        WRONG,
        /** Demasiados fallos: no se comprueba nada hasta que pase el bloqueo. */
        BLOCKED,
        /** Ya se han enviado muchos códigos esta hora, o el correo no salió. */
        CODE_NOT_SENT
    }

    /** Resultado del segundo paso. */
    public enum CodeOutcome {
        /** Dentro del portal. */
        SIGNED_IN,
        /** Código mal; quedan intentos. */
        WRONG,
        /** No hay código vigente (caducado, anulado por fallos o nunca pedido): vuelta a la contraseña. */
        EXPIRED,
        /** Demasiados fallos desde esta IP o portal cerrado. */
        BLOCKED
    }

    /** ¿Puede usar el portal esta sesión? */
    public enum Access {
        /** Sí (y cuenta como actividad: la caducidad por inactividad vuelve a empezar). */
        SIGNED_IN,
        /** Entró, pero han pasado 8 horas o 30 minutos sin actividad: tiene que volver a entrar. */
        EXPIRED,
        /** Nunca entró con esta sesión (o salió). */
        NONE
    }

    /**
     * Comprueba la sesión del portal y, si sigue dentro, apunta la actividad. Si ha caducado, la olvida: la siguiente
     * vez ya es {@link Access#NONE}.
     */
    public Access access(HttpSession session) {
        State state = state(session);
        if (state == null || state.signedInAt() == null) {
            return Access.NONE;
        }
        Instant now = clock.instant();
        if (!state.signedInAt().plus(SESSION_LIMIT).isAfter(now) || !state.lastSeenAt().plus(IDLE_LIMIT).isAfter(now)) {
            session.removeAttribute(SESSION_KEY);
            log.info("Portal del creador: sesión caducada");
            return Access.EXPIRED;
        }
        session.setAttribute(SESSION_KEY, state.seenAt(now));
        return Access.SIGNED_IN;
    }

    /** ¿Hay un código enviado y vigente esperando? */
    public boolean awaitingCode(HttpSession session) {
        State state = state(session);
        return state != null && state.signedInAt() == null && state.codeExpiresAt() != null
                && state.codeExpiresAt().isAfter(clock.instant());
    }

    public PasswordOutcome checkPassword(String email, String password, String ip, HttpSession session) {
        Instant now = clock.instant();
        synchronized (this) {
            if (isBlocked(ip, now)) {
                log.warn("Portal del creador: intento bloqueado desde {}", ip);
                return PasswordOutcome.BLOCKED;
            }
            boolean emailOk = equalsConstantTime(normalize(email), settings.email());
            boolean passwordOk = equalsConstantTime(password == null ? "" : password, settings.password());
            if (!emailOk || !passwordOk) {
                recordFailure(ip, now);
                log.warn("Portal del creador: contraseña o correo incorrectos desde {}", ip);
                return PasswordOutcome.WRONG;
            }
            ipFailures.remove(key(ip));
            if (!reserveCode(now)) {
                log.warn("Portal del creador: tope de {} códigos por hora alcanzado", MAX_CODES_PER_HOUR);
                return PasswordOutcome.CODE_NOT_SENT;
            }
        }
        // El correo sale fuera del bloque sincronizado: no hace esperar a las demás peticiones
        String code = newCode();
        try {
            emailGateway.send(new EmailMessage(settings.email(), null, null,
                    code + " es tu código del portal",
                    templateEngine.process("email/admin-portal-code", new Context(Locale.forLanguageTag("es"), Map.of(
                            "code", code,
                            "validityMinutes", CODE_VALIDITY.toMinutes(),
                            "ip", ip == null ? "desconocida" : ip,
                            "when", LocalDateTime.now(clock).format(WHEN))))));
        } catch (Exception e) {
            log.error("Portal del creador: no se pudo enviar el código", e);
            return PasswordOutcome.CODE_NOT_SENT;
        }
        session.setAttribute(SESSION_KEY, State.awaiting(passwordEncoder.encode(code), now.plus(CODE_VALIDITY)));
        log.info("Portal del creador: contraseña correcta desde {}, código enviado", ip);
        return PasswordOutcome.CODE_SENT;
    }

    /** Comprueba el código. Con {@link CodeOutcome#SIGNED_IN} el controlador cambia el id de la sesión. */
    public CodeOutcome checkCode(String code, String ip, HttpSession session) {
        Instant now = clock.instant();
        synchronized (this) {
            if (isBlocked(ip, now)) {
                return CodeOutcome.BLOCKED;
            }
            if (!awaitingCode(session)) {
                session.removeAttribute(SESSION_KEY);
                return CodeOutcome.EXPIRED;
            }
            State state = state(session);
            // El intento se apunta antes de comprobar: si algo falla a medias, ya ha contado
            int attempts = state.codeAttempts() + 1;
            session.setAttribute(SESSION_KEY, state.withAttempts(attempts));
            String digits = code == null ? "" : code.replaceAll("\\s", "");
            if (digits.matches("\\d{" + CODE_LENGTH + "}") && passwordEncoder.matches(digits, state.codeHash())) {
                session.setAttribute(SESSION_KEY, State.signedIn(now));
                log.info("Portal del creador: sesión iniciada desde {}", ip);
                actions.record(AdminActionLog.Action.SIGNED_IN, null, null, ip);
                return CodeOutcome.SIGNED_IN;
            }
            recordFailure(ip, now);
            if (attempts >= MAX_CODE_ATTEMPTS) {
                session.removeAttribute(SESSION_KEY);
                log.warn("Portal del creador: código anulado tras {} fallos desde {}", attempts, ip);
                return CodeOutcome.EXPIRED;
            }
            return CodeOutcome.WRONG;
        }
    }

    public int codeAttemptsLeft(HttpSession session) {
        State state = state(session);
        return state == null ? MAX_CODE_ATTEMPTS : MAX_CODE_ATTEMPTS - state.codeAttempts();
    }

    public void signOut(HttpSession session) {
        session.removeAttribute(SESSION_KEY);
    }

    /** Hasta cuándo está cerrado el portal para todos (nulo si no lo está). */
    public synchronized Instant globalLockedUntil() {
        return globalLockedUntil != null && globalLockedUntil.isAfter(clock.instant()) ? globalLockedUntil : null;
    }

    private static State state(HttpSession session) {
        return session == null ? null : session.getAttribute(SESSION_KEY) instanceof State s ? s : null;
    }

    // ---- Frenos (siempre dentro de synchronized) ----

    private boolean isBlocked(String ip, Instant now) {
        if (globalLockedUntil != null) {
            if (globalLockedUntil.isAfter(now)) {
                return true;
            }
            globalLockedUntil = null;
        }
        Failures f = ipFailures.get(key(ip));
        return f != null && !f.expired(now) && f.count() >= MAX_IP_FAILURES;
    }

    private void recordFailure(String ip, Instant now) {
        if (ipFailures.size() > CLEANUP_SIZE) {
            ipFailures.values().removeIf(f -> f.expired(now));
        }
        Failures f = ipFailures.compute(key(ip), (k, old) -> old == null || old.expired(now)
                ? new Failures(1, now) : new Failures(old.count() + 1, now));
        if (f.count() == MAX_IP_FAILURES) {
            ipLockedNow(ip, now);
        }
        globalFailures.addLast(new Failure(now, key(ip)));
        while (!globalFailures.isEmpty() && !globalFailures.peekFirst().at().plus(GLOBAL_LOCK).isAfter(now)) {
            globalFailures.pollFirst();
        }
        if (globalFailures.size() >= MAX_GLOBAL_FAILURES) {
            lockEverybody(now);
        }
    }

    private void ipLockedNow(String ip, Instant now) {
        ipLocks.addLast(new Failure(now, key(ip)));
        while (!ipLocks.isEmpty() && !ipLocks.peekFirst().at().plus(IP_LOCKS_WINDOW).isAfter(now)) {
            ipLocks.pollFirst();
        }
        log.warn("Portal del creador: IP {} bloqueada {} minutos ({} bloqueos en 24 h)", ip, LOCK.toMinutes(), ipLocks.size());
        if (ipLocks.size() >= IP_LOCKS_FOR_ALERT && alertAllowed(now)) {
            alerts.send("Intentos fallidos en tu portal", Map.of(
                    "globalLock", false,
                    "locks", ipLocks.size(),
                    "windowHours", IP_LOCKS_WINDOW.toHours(),
                    "ips", lastIps(ipLocks),
                    "when", LocalDateTime.now(clock).format(WHEN)));
            ipLocks.clear();
        }
    }

    private void lockEverybody(Instant now) {
        globalLockedUntil = now.plus(GLOBAL_LOCK);
        int failures = globalFailures.size();
        String ips = lastIps(globalFailures);
        String lastIp = globalFailures.peekLast().ip();
        globalFailures.clear();
        log.warn("Portal del creador: {} fallos en {} minutos; cerrado para todos hasta {}", failures,
                GLOBAL_LOCK.toMinutes(), globalLockedUntil);
        actions.record(AdminActionLog.Action.PORTAL_LOCKED, null, failures + " intentos fallidos; IP: " + ips, lastIp);
        if (alertAllowed(now)) {
            alerts.send("Tu portal se ha cerrado 30 minutos por intentos fallidos", Map.of(
                    "globalLock", true,
                    "failures", failures,
                    "windowMinutes", GLOBAL_LOCK.toMinutes(),
                    "until", LocalDateTime.ofInstant(globalLockedUntil, clock.getZone()).format(HOUR),
                    "ips", ips,
                    "when", LocalDateTime.now(clock).format(WHEN)));
        }
    }

    private boolean alertAllowed(Instant now) {
        if (lastAlertAt != null && lastAlertAt.plus(ALERT_INTERVAL).isAfter(now)) {
            return false;
        }
        lastAlertAt = now;
        return true;
    }

    /** Las últimas IP distintas, de la más reciente a la más antigua. */
    private static String lastIps(Deque<Failure> failures) {
        Set<String> ips = new LinkedHashSet<>();
        var it = failures.descendingIterator();
        while (it.hasNext() && ips.size() < IPS_IN_ALERT) {
            ips.add(it.next().ip());
        }
        return String.join(", ", ips);
    }

    private boolean reserveCode(Instant now) {
        while (!codesSent.isEmpty() && !codesSent.peekFirst().plus(Duration.ofHours(1)).isAfter(now)) {
            codesSent.pollFirst();
        }
        if (codesSent.size() >= MAX_CODES_PER_HOUR) {
            return false;
        }
        codesSent.addLast(now);
        return true;
    }

    private static String key(String ip) {
        return ip == null ? "?" : ip;
    }

    private static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    /** Compara sin delatar por el tiempo cuántos caracteres coinciden. */
    private static boolean equalsConstantTime(String given, String expected) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] a = sha.digest(given.getBytes(StandardCharsets.UTF_8));
            byte[] b = sha.digest(expected.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(a, b) && !expected.isEmpty();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String newCode() {
        return String.format("%0" + CODE_LENGTH + "d", RANDOM.nextInt((int) Math.pow(10, CODE_LENGTH)));
    }

    /**
     * Lo que se guarda en la sesión: el código (cifrado), cuándo caduca y los fallos; y, ya dentro, cuándo se entró y
     * la última página del portal que se abrió.
     */
    record State(String codeHash, Instant codeExpiresAt, int codeAttempts, Instant signedInAt, Instant lastSeenAt)
            implements Serializable {
        @Serial
        private static final long serialVersionUID = 2L;

        static State awaiting(String codeHash, Instant expiresAt) {
            return new State(codeHash, expiresAt, 0, null, null);
        }

        static State signedIn(Instant now) {
            return new State(null, null, 0, now, now);
        }

        State withAttempts(int attempts) {
            return new State(codeHash, codeExpiresAt, attempts, signedInAt, lastSeenAt);
        }

        State seenAt(Instant now) {
            return new State(codeHash, codeExpiresAt, codeAttempts, signedInAt, now);
        }
    }

    private record Failures(int count, Instant last) {
        boolean expired(Instant now) {
            return !last.plus(LOCK).isAfter(now);
        }
    }

    private record Failure(Instant at, String ip) {
    }

    /** Solo para los tests: olvida los fallos, los bloqueos, los avisos y los códigos enviados. */
    public synchronized void resetLimits() {
        ipFailures.clear();
        globalFailures.clear();
        ipLocks.clear();
        codesSent.clear();
        globalLockedUntil = null;
        lastAlertAt = null;
    }
}
