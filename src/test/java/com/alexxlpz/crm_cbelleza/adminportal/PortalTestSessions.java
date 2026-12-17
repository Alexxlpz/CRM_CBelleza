package com.alexxlpz.crm_cbelleza.adminportal;

import org.springframework.mock.web.MockHttpSession;

import java.time.Instant;

/**
 * Sesiones del portal del creador para los tests de otras pantallas (altas, reseñas): como si ya se hubiera entrado
 * con la contraseña y el código, sin pasar por el correo. AdminPortalTests prueba el acceso de verdad.
 * La ruta, el correo y la contraseña de los tests están en src/test/resources/config/application.properties.
 */
public final class PortalTestSessions {

    public static final String PATH = "/portal-de-pruebas-1234";
    public static final String EMAIL = "creador@cuquora.test";
    public static final String PASSWORD = "ContrasenaPortal2026!";

    private PortalTestSessions() {
    }

    public static MockHttpSession signedIn() {
        return signedInAt(Instant.now());
    }

    /** Dentro del portal desde {@code when} (para probar la caducidad con un reloj de mentira). */
    public static MockHttpSession signedInAt(Instant when) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(AdminPortalAuth.SESSION_KEY, AdminPortalAuth.State.signedIn(when));
        return session;
    }
}
