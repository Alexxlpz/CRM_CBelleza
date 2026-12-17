package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.mail.EmailGateway;
import com.alexxlpz.crm_cbelleza.mail.EmailMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import java.util.Locale;
import java.util.Map;

/**
 * Avisos de seguridad del portal del creador al correo del portal (CRM_ADMIN_PORTAL_EMAIL): cuando se cierra a todos
 * por intentos fallidos o cuando se han bloqueado varias IP. Van en segundo plano para no hacer esperar a la petición
 * que los dispara. Sin enlace ni ruta, como el correo del código.
 */
@Service
public class AdminPortalAlerts {

    private static final Logger log = LoggerFactory.getLogger(AdminPortalAlerts.class);

    private final AdminPortalSettings settings;
    private final EmailGateway gateway;
    private final ITemplateEngine templateEngine;

    public AdminPortalAlerts(AdminPortalSettings settings, EmailGateway gateway, ITemplateEngine templateEngine) {
        this.settings = settings;
        this.gateway = gateway;
        this.templateEngine = templateEngine;
    }

    @Async
    public void send(String subject, Map<String, Object> variables) {
        try {
            gateway.send(new EmailMessage(settings.email(), null, null, subject,
                    templateEngine.process("email/admin-portal-alert", new Context(Locale.forLanguageTag("es"), variables))));
        } catch (Exception e) {
            log.error("Portal del creador: no se ha podido enviar el aviso «{}»", subject, e);
        }
    }
}
