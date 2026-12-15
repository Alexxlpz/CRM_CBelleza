package com.alexxlpz.crm_cbelleza.mail;

import com.alexxlpz.crm_cbelleza.entities.LoyaltyMode;
import com.alexxlpz.crm_cbelleza.forms.CenterRegistrationForm;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import com.alexxlpz.crm_cbelleza.forms.TaxIds;
import com.alexxlpz.crm_cbelleza.services.CenterRegistrationService;
import com.alexxlpz.crm_cbelleza.services.CenterRegistrationService.Invitee;
import com.alexxlpz.crm_cbelleza.services.CenterRegistrationService.Registration;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService;
import com.alexxlpz.crm_cbelleza.services.InvitationService;
import com.alexxlpz.crm_cbelleza.services.PasswordResetService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Correos del alta de centros: la solicitud a administración (con el enlace para publicar el centro),
 * la bienvenida al responsable, las invitaciones al equipo y el aviso de centro publicado.
 * Se envían en segundo plano; {@code siteUrl} lo pasa el controlador porque aquí ya no hay petición.
 */
@Service
public class CenterOnboardingMailService {

    private static final Logger log = LoggerFactory.getLogger(CenterOnboardingMailService.class);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final EmailGateway gateway;
    private final ITemplateEngine templateEngine;
    private final String adminEmail;

    public CenterOnboardingMailService(EmailGateway gateway, ITemplateEngine templateEngine,
                                       @Value("${crm.mail.admin-email}") String adminEmail) {
        this.gateway = gateway;
        this.templateEngine = templateEngine;
        this.adminEmail = adminEmail;
    }

    @Async
    public void sendRegistration(CenterRegistrationForm form, Registration registration, String siteUrl) {
        Invitee owner = registration.owner();
        List<Invitee> team = registration.invitees();
        Map<String, Object> admin = new HashMap<>();
        admin.put("form", form);
        admin.put("taxId", TaxIds.compact(form.cif()));
        admin.put("phone", PhoneNumbers.tryNormalize(form.phoneCountry(), form.phone()).orElse(form.phone()));
        admin.put("owner", owner);
        admin.put("team", team);
        admin.put("specialties", form.specialtiesOrEmpty().isEmpty() ? "No especificadas" : String.join(", ", form.specialtiesOrEmpty()));
        admin.put("loyalty", loyaltySummary(form));
        admin.put("mapUrl", "https://www.openstreetmap.org/?mlat=%s&mlon=%s#map=18/%s/%s"
                .formatted(form.latitude(), form.longitude(), form.latitude(), form.longitude()));
        admin.put("publishUrl", siteUrl + "/register-center/approve/" + registration.approvalToken());
        admin.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        sendSafely(new EmailMessage(adminEmail, owner.email(), owner.name(),
                "Nuevo centro para revisar: " + registration.centerName() + " (" + admin.get("taxId") + ")",
                render("email/center-registration-admin", admin)));

        sendSafely(new EmailMessage(owner.email(), null, null,
                "Tu centro " + registration.centerName() + " ya está en Cuquora: crea tu contraseña",
                render("email/center-registration-ack", Map.of(
                        "name", owner.name(),
                        "centerName", registration.centerName(),
                        "teamSize", team.size() - 1,
                        "invitationUrl", invitationUrl(siteUrl, owner.invitationToken()),
                        "validityDays", InvitationService.VALIDITY_DAYS))));
        // El resto del equipo recibe su invitación al publicar el centro (CenterRegistrationController.approve): el alta
        // es pública y, si no, serviría para mandar correos de Cuquora con el texto que se quiera a cualquier dirección.
    }

    /**
     * Invitación a unirse a un equipo para quien ya tiene cuenta de trabajador sin centro: entra cuando la acepta
     * (también la que se pide de nuevo cuando caduca).
     */
    @Async
    public void sendTeamInvitationAsync(String name, String email, String centerName, String token, String siteUrl) {
        sendSafely(new EmailMessage(email, null, null,
                centerName + " te invita a su equipo - Cuquora",
                render("email/team-invitation", Map.of(
                        "name", name,
                        "centerName", centerName,
                        "invitationUrl", invitationUrl(siteUrl, token),
                        "validityDays", InvitationService.VALIDITY_DAYS))));
    }

    /** Enlace nuevo para revisar un centro cuyo enlace de «Publicar» caducó: siempre a administración, nunca a otro. */
    @Async
    public void sendApprovalRenewed(String centerName, String approvalToken, String siteUrl) {
        sendSafely(new EmailMessage(adminEmail, null, null,
                "Nuevo enlace para revisar: " + centerName,
                render("email/center-approval-renewed", Map.of(
                        "centerName", centerName,
                        "publishUrl", siteUrl + "/register-center/approve/" + approvalToken,
                        "validityDays", CenterRegistrationService.APPROVAL_VALIDITY_DAYS))));
    }

    /** Invitación de un trabajador (también la que se pide de nuevo cuando caduca). */
    @Async
    public void sendInvitationAsync(String name, String email, String centerName, String token, String siteUrl) {
        sendInvitation(name, email, centerName, token, siteUrl);
    }

    @Async
    public void sendPublished(String centerName, String email, String siteUrl) {
        sendSafely(new EmailMessage(email, null, null,
                centerName + " ya aparece en Cuquora",
                render("email/center-published", Map.of(
                        "centerName", centerName,
                        "loginUrl", siteUrl + "/login"))));
    }

    /**
     * Enlace para que un cliente que un centro dio de alta a mano active su cuenta. Se manda cuando alguien se registra
     * con ese correo: solo quien lo lee puede poner la contraseña (y quedarse con sus citas).
     */
    @Async
    public void sendAccountActivation(String name, String email, String token, String siteUrl) {
        sendSafely(new EmailMessage(email, null, null,
                "Activa tu cuenta de Cuquora",
                render("email/account-activation", Map.of(
                        "name", name,
                        "invitationUrl", invitationUrl(siteUrl, token),
                        "validityDays", InvitationService.VALIDITY_DAYS))));
    }

    /**
     * Código para confirmar el correo, al registrarse, al pulsar «Reenviar código» o al corregir el correo
     * (EmailConfirmationService). El código va también en el asunto: se lee en la notificación sin abrir el correo.
     */
    @Async
    public void sendEmailConfirmation(String name, String email, EmailConfirmationService.Sent sent, String siteUrl) {
        sendSafely(new EmailMessage(email, null, null,
                sent.code() + " es tu código de Cuquora",
                render("email/email-confirmation", Map.of(
                        "name", name,
                        "code", sent.code(),
                        "confirmUrl", siteUrl + "/confirmar-correo/" + sent.token(),
                        "validityMinutes", EmailConfirmationService.VALIDITY.toMinutes()))));
    }

    /** Enlace de «¿Olvidaste tu contraseña?» (PasswordResetService). */
    @Async
    public void sendPasswordReset(String name, String email, String token, String siteUrl) {
        sendSafely(new EmailMessage(email, null, null,
                "Cambia tu contraseña de Cuquora",
                render("email/password-reset", Map.of(
                        "name", name,
                        "resetUrl", siteUrl + "/reset-password/" + token,
                        "validityMinutes", PasswordResetService.VALIDITY.toMinutes()))));
    }

    private void sendInvitation(String name, String email, String centerName, String token, String siteUrl) {
        if (centerName == null) {
            // Clientes sin centro: el enlace nuevo de una activación de cuenta
            sendAccountActivation(name, email, token, siteUrl);
            return;
        }
        sendSafely(new EmailMessage(email, null, null,
                "Te han dado de alta en " + centerName + " - Cuquora",
                render("email/worker-invitation", Map.of(
                        "name", name,
                        "centerName", centerName,
                        "invitationUrl", invitationUrl(siteUrl, token),
                        "validityDays", InvitationService.VALIDITY_DAYS))));
    }

    private static String invitationUrl(String siteUrl, String token) {
        return siteUrl + "/invitation/" + token;
    }

    private static String loyaltySummary(CenterRegistrationForm form) {
        if (form.mode() == null || LoyaltyMode.OFF.name().equals(form.mode())) {
            return "Sin tarjeta de puntos";
        }
        String perUnit = "PER_ITEM".equals(form.mode()) ? "por tratamiento o producto" : "por euro";
        return "%d puntos %s; %d puntos: %s".formatted(form.pointsPerUnit(), perUnit, form.rewardPoints(), form.rewardText().trim());
    }

    private String render(String template, Map<String, Object> variables) {
        return templateEngine.process(template, new Context(Locale.forLanguageTag("es"), variables));
    }

    /** Un fallo de envío no debe impedir el siguiente correo ni llegar al usuario. */
    private void sendSafely(EmailMessage message) {
        try {
            gateway.send(message);
            log.info("Correo enviado a {}: {}", message.to(), message.subject());
        } catch (Exception e) {
            log.error("Fallo al enviar el correo '{}' a {}", message.subject(), message.to(), e);
        }
    }
}
