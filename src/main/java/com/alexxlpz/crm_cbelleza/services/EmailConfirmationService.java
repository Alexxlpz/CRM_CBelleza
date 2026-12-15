package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.EmailConfirmation;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.FieldException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.forms.Emails;
import com.alexxlpz.crm_cbelleza.repositories.EmailConfirmationRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Confirmar el correo al registrarse. Quien crea la cuenta con correo y contraseña recibe un código de 6 cifras (y un
 * botón para confirmar con un clic) que vale {@link #VALIDITY 10 minutos}; hasta confirmarlo no puede pedir cita
 * (BookingService), para que nadie reserve con el correo de otra persona. Google, las invitaciones y «¿Olvidaste tu
 * contraseña?» ya dejan el correo confirmado.
 * <p>
 * Frenos: un código deja de valer tras {@link #MAX_ATTEMPTS} fallos, se puede pedir otro cada
 * {@link #RESEND_AFTER 60 segundos} y una cuenta recibe como mucho {@link #MAX_PER_HOUR} correos por hora (también al
 * corregir el correo), para que nadie adivine el código ni llene de correos el buzón de otra persona.
 */
@Service
@Transactional
public class EmailConfirmationService {

    public static final Duration VALIDITY = Duration.ofMinutes(10);
    public static final Duration RESEND_AFTER = Duration.ofSeconds(60);
    public static final int MAX_PER_HOUR = 3;
    public static final int MAX_ATTEMPTS = 5;
    public static final int CODE_LENGTH = 6;

    /** Solo se vuelve a la reserva de un centro de Cuquora (nunca a otra web ni a otra parte de la app). */
    private static final Pattern RETURN_PATH = Pattern.compile("/client/centers/[a-z0-9-]{1,120}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailConfirmationRepository confirmations;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final PersistentTokenRepository rememberMeTokens;
    private final Clock clock;

    public EmailConfirmationService(EmailConfirmationRepository confirmations, UserRepository users,
                                    PasswordEncoder passwordEncoder, PersistentTokenRepository rememberMeTokens,
                                    Clock clock) {
        this.confirmations = confirmations;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.rememberMeTokens = rememberMeTokens;
        this.clock = clock;
    }

    /** Lo que va en el correo: el código y el secreto del botón de un clic. */
    public record Sent(String code, String token) {
    }

    /**
     * Código nuevo para una cuenta sin confirmar (los anteriores dejan de valer). Vacío si ya está confirmada o si ya
     * se le han mandado {@link #MAX_PER_HOUR} en la última hora.
     *
     * @param returnPath página a la que volver al confirmar; si no es la reserva de un centro, se ignora
     */
    public Optional<Sent> start(User user, String returnPath) {
        if (user.isEmailVerified() || user.getDeletedAt() != null) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (sentInLastHour(user.getId(), now) >= MAX_PER_HOUR) {
            return Optional.empty();
        }
        expirePending(user.getId(), now);
        String code = newCode();
        String token = SecureTokens.newToken();
        confirmations.save(EmailConfirmation.builder()
                .user(user)
                .tokenHash(SecureTokens.hash(token))
                .codeHash(passwordEncoder.encode(code))
                .returnPath(safeReturnPath(returnPath))
                .createdAt(now)
                .expiresAt(now.plus(VALIDITY))
                .build());
        return Optional.of(new Sent(code, token));
    }

    /**
     * «Reenviar código»: como {@link #start}, pero a quien lo pide se le explica por qué no sale otro. Lanza
     * {@link BusinessRuleException} si ya está confirmado, si no han pasado {@link #RESEND_AFTER 60 segundos} desde el
     * último o si ha llegado al tope de la hora.
     */
    public Sent resend(Long userId, String returnPath) {
        User user = activeUser(userId);
        if (user.isEmailVerified()) {
            throw new BusinessRuleException("Tu correo ya está confirmado. Ya puedes pedir cita.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<EmailConfirmation> last = confirmations.findFirstByUserIdOrderByCreatedAtDescIdDesc(userId);
        if (last.isPresent() && last.get().getCreatedAt().plus(RESEND_AFTER).isAfter(now)) {
            throw new BusinessRuleException("Te acabamos de enviar un código. Espera un minuto antes de pedir otro.");
        }
        checkHourlyLimit(userId, now);
        return start(user, returnPath).orElseThrow();
    }

    /**
     * «¿No es tu correo? Cámbialo»: corrige el correo de una cuenta que aún no lo ha confirmado y le manda un código
     * nuevo allí. Cuenta para el tope de la hora (así no sirve para mandar correos a cualquiera). Se olvidan los
     * dispositivos con «Recordar mi sesión», que van por el correo anterior. Lanza {@link FieldException} (campo
     * «email») si el correo no vale o ya es de otra cuenta.
     */
    public Sent changeEmail(Long userId, String rawEmail, String returnPath) {
        User user = activeUser(userId);
        if (user.isEmailVerified()) {
            throw new BusinessRuleException("Tu correo ya está confirmado. Para cambiarlo, escríbenos desde «Contacto».");
        }
        String email = Emails.normalize(rawEmail);
        if (!Emails.isValid(email) || email.endsWith(User.PLACEHOLDER_EMAIL_DOMAIN)) {
            throw new FieldException("email", "Revisa el correo: tiene que ser como usuario@gmail.com.");
        }
        if (email.equalsIgnoreCase(user.getEmail())) {
            throw new FieldException("email", "Es el mismo correo. Si no te llega el código, pulsa «Reenviar código».");
        }
        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw new FieldException("email", "Ya hay una cuenta con ese correo. Si es tuya, entra con ella.");
        }
        checkHourlyLimit(userId, LocalDateTime.now(clock));
        rememberMeTokens.removeUserTokens(AppUserDetails.usernameOf(user));
        user.setEmail(email);
        users.save(user);
        return start(user, returnPath).orElseThrow();
    }

    /** Qué pasa al escribir el código. */
    public enum Outcome {
        /** Correcto: el correo queda confirmado. */
        CONFIRMED,
        /** El correo ya estaba confirmado. */
        ALREADY,
        /** No son 6 cifras: no cuenta como fallo. */
        INCOMPLETE,
        /** No coincide: queda {@link CodeCheck#remaining()} intentos. */
        WRONG,
        /** Con este fallo (o antes) ha llegado a {@link #MAX_ATTEMPTS}: hay que pedir otro. */
        TOO_MANY,
        /** Caducado, usado o sustituido por otro más nuevo; o nunca se mandó ninguno. */
        EXPIRED
    }

    public record CodeCheck(Outcome outcome, int remaining, String returnPath) {
    }

    /**
     * Comprueba el código del último correo. No lanza excepciones: así se guarda el fallo aunque el código esté mal.
     */
    public CodeCheck checkCode(Long userId, String rawCode) {
        User user = activeUser(userId);
        Optional<EmailConfirmation> last = confirmations.findFirstByUserIdOrderByCreatedAtDescIdDesc(userId);
        String back = last.map(EmailConfirmation::getReturnPath).orElse(null);
        if (user.isEmailVerified()) {
            return new CodeCheck(Outcome.ALREADY, 0, back);
        }
        String code = rawCode == null ? "" : rawCode.replaceAll("\\D", "");
        if (code.length() != CODE_LENGTH) {
            return new CodeCheck(Outcome.INCOMPLETE, 0, back);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (last.isEmpty() || !last.get().isUsable(now)) {
            return new CodeCheck(Outcome.EXPIRED, 0, back);
        }
        EmailConfirmation confirmation = last.get();
        if (confirmation.getFailedAttempts() >= MAX_ATTEMPTS) {
            return new CodeCheck(Outcome.TOO_MANY, 0, back);
        }
        if (!passwordEncoder.matches(code, confirmation.getCodeHash())) {
            confirmation.setFailedAttempts(confirmation.getFailedAttempts() + 1);
            int remaining = MAX_ATTEMPTS - confirmation.getFailedAttempts();
            return new CodeCheck(remaining > 0 ? Outcome.WRONG : Outcome.TOO_MANY, remaining, back);
        }
        markConfirmed(confirmation, now);
        return new CodeCheck(Outcome.CONFIRMED, 0, back);
    }

    /** VALID: se acaba de confirmar. USED: ya estaba confirmado. EXPIRED: caducó o se mandó otro después. */
    public enum State { VALID, USED, EXPIRED }

    public record Result(State state, Long userId, String returnPath) {
    }

    /** Botón «Confirmar mi correo» del correo: si vale, el correo queda confirmado. */
    public Result confirm(String token) {
        EmailConfirmation confirmation = find(token);
        User user = confirmation.getUser();
        LocalDateTime now = LocalDateTime.now(clock);
        if (!confirmation.isUsable(now) || confirmation.getFailedAttempts() >= MAX_ATTEMPTS) {
            // Gastado, caducado o sustituido por otro: si el correo ya está confirmado, no hay nada que hacer
            return new Result(user.isEmailVerified() ? State.USED : State.EXPIRED, user.getId(), confirmation.getReturnPath());
        }
        markConfirmed(confirmation, now);
        return new Result(State.VALID, user.getId(), confirmation.getReturnPath());
    }

    /** Lo que enseña la pantalla «Revisa tu correo»: si hay un código vivo y cuándo se puede pedir otro. */
    @Transactional(readOnly = true)
    public Status status(Long userId) {
        User user = activeUser(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<EmailConfirmation> last = confirmations.findFirstByUserIdOrderByCreatedAtDescIdDesc(userId);
        boolean pending = last.isPresent() && last.get().isUsable(now) && last.get().getFailedAttempts() < MAX_ATTEMPTS;
        long wait = last.map(c -> Math.max(0, Duration.between(now, c.getCreatedAt().plus(RESEND_AFTER)).toSeconds()))
                .orElse(0L);
        return new Status(user.getEmail(), user.isEmailVerified(), pending, wait);
    }

    /**
     * @param codePending hay un código sin caducar que aún se puede escribir
     * @param resendInSeconds segundos que faltan para poder pedir otro (0 = ya)
     */
    public record Status(String email, boolean confirmed, boolean codePending, long resendInSeconds) {
    }

    /** La página de reserva a la que se puede volver, o nula si {@code path} no es una. */
    public static String safeReturnPath(String path) {
        return path != null && RETURN_PATH.matcher(path).matches() ? path : null;
    }

    private void markConfirmed(EmailConfirmation confirmation, LocalDateTime now) {
        User user = confirmation.getUser();
        confirmation.setUsedAt(now);
        user.setEmailVerified(true);
        expirePending(user.getId(), now);
        users.save(user);
    }

    private void checkHourlyLimit(Long userId, LocalDateTime now) {
        if (sentInLastHour(userId, now) >= MAX_PER_HOUR) {
            throw new BusinessRuleException("Ya te hemos enviado " + MAX_PER_HOUR + " códigos en la última hora. "
                    + "Mira en la carpeta de spam o espera un rato para pedir otro.");
        }
    }

    private long sentInLastHour(Long userId, LocalDateTime now) {
        return confirmations.countByUserIdAndCreatedAtAfter(userId, now.minusHours(1));
    }

    private User activeUser(Long userId) {
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("Cuenta no encontrada."));
        if (user.getDeletedAt() != null) {
            throw new ResourceNotFoundException("Cuenta no encontrada.");
        }
        return user;
    }

    /** El último correo es el único que sirve. */
    private void expirePending(Long userId, LocalDateTime now) {
        confirmations.findByUserIdAndUsedAtIsNull(userId).forEach(link -> {
            if (link.getExpiresAt().isAfter(now)) {
                link.setExpiresAt(now);
            }
        });
    }

    private EmailConfirmation find(String token) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("El enlace no existe.");
        }
        return confirmations.findByTokenHash(SecureTokens.hash(token))
                .orElseThrow(() -> new ResourceNotFoundException("El enlace no existe."));
    }

    /** 6 cifras al azar, con ceros a la izquierda («004217»). */
    private static String newCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }
}
