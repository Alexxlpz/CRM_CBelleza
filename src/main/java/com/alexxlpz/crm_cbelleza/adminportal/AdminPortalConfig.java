package com.alexxlpz.crm_cbelleza.adminportal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Lee la configuración del portal una vez y avisa en el log si falta o está a medias (sin escribir la ruta ni la contraseña). */
@Configuration
public class AdminPortalConfig {

    private static final Logger log = LoggerFactory.getLogger(AdminPortalConfig.class);

    @Bean
    public AdminPortalSettings adminPortalSettings(Environment env) {
        AdminPortalSettings settings = AdminPortalSettings.from(env);
        if (settings.enabled()) {
            log.info("Portal del creador activo (ruta y acceso en CRM_ADMIN_PORTAL_*).");
        } else if (settings.anySet()) {
            settings.problems().forEach(problem -> log.warn("Portal del creador apagado: {}", problem));
        } else {
            log.warn("Portal del creador apagado (faltan CRM_ADMIN_PORTAL_*): nadie puede publicar las altas de centros "
                    + "ni revisar las reseñas denunciadas.");
        }
        return settings;
    }
}
