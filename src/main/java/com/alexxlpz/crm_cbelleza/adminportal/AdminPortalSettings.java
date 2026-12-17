package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.forms.Emails;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Configuración del portal del creador, solo desde el {@code .env}: la ruta secreta ({@code CRM_ADMIN_PORTAL_PATH}), el
 * correo que recibe el código de acceso ({@code CRM_ADMIN_PORTAL_EMAIL}) y la contraseña
 * ({@code CRM_ADMIN_PORTAL_PASSWORD}). La cuenta del portal no es una cuenta de Cuquora: no está en la tabla users.
 * <p>
 * Si falta alguno de los tres o no vale, el portal no existe (su controlador no se crea y la ruta da 404 como cualquier
 * dirección que no existe). Docker local y el perfil dev traen unos de prueba (docker-compose.local.yml,
 * application-dev.properties).
 */
public record AdminPortalSettings(String path, String email, String password) {

    public static final String PATH = "crm.admin-portal.path";
    public static final String EMAIL = "crm.admin-portal.email";
    public static final String PASSWORD = "crm.admin-portal.password";

    public static final int MIN_PATH_LENGTH = 12;
    public static final int MIN_PASSWORD_LENGTH = 12;

    /** Una sola parte, con letras sin tilde, cifras y guiones: nada de barras, puntos ni espacios. */
    private static final Pattern PATH_FORMAT = Pattern.compile("/[A-Za-z0-9_-]+");

    /**
     * Primera parte de las rutas de la app con {@value #MIN_PATH_LENGTH} letras o más: el portal no puede llamarse igual
     * (pisaría esa página o la app no arrancaría). Las más cortas ya las descarta el largo mínimo. Un test
     * (AdminPortalTests#everyLongAppRouteIsReserved) recorre las rutas reales y falla si aquí falta alguna.
     */
    static final List<String> RESERVED = List.of("/cambiar-correo", "/confirmar-correo", "/forgot-password",
            "/funcionalidades", "/login-selector", "/politica-cookies", "/register-center", "/reset-password",
            "/select-session");

    public static AdminPortalSettings from(Environment env) {
        String path = env.getProperty(PATH, "").strip();
        String email = env.getProperty(EMAIL, "").strip();
        String password = env.getProperty(PASSWORD, "");
        if (!path.isEmpty() && !path.startsWith("/")) {
            path = "/" + path;
        }
        return new AdminPortalSettings(path, email.toLowerCase(Locale.ROOT), password);
    }

    /** ¿Se ha configurado algo? (para avisar si está a medias). */
    public boolean anySet() {
        return !path.isEmpty() || !email.isEmpty() || !password.isEmpty();
    }

    public boolean enabled() {
        return problems().isEmpty();
    }

    /** Qué falla en la configuración, en frases para el log de arranque. Vacía si el portal está listo. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (path.isEmpty()) {
            problems.add("falta CRM_ADMIN_PORTAL_PATH (la ruta secreta del portal, p. ej. /x7k2-mi-panel-9q).");
        } else if (!PATH_FORMAT.matcher(path).matches() || path.length() - 1 < MIN_PATH_LENGTH) {
            problems.add("CRM_ADMIN_PORTAL_PATH tiene que ser una sola parte de al menos " + MIN_PATH_LENGTH
                    + " letras sin tilde, cifras o guiones (p. ej. /x7k2-mi-panel-9q).");
        } else if (RESERVED.stream().anyMatch(path::equalsIgnoreCase)) {
            problems.add("CRM_ADMIN_PORTAL_PATH es una ruta que ya usa la app: elige otra.");
        }
        if (email.isEmpty() || !Emails.isValid(email)) {
            problems.add("CRM_ADMIN_PORTAL_EMAIL falta o no es un correo válido (ahí llega el código de acceso).");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            problems.add("CRM_ADMIN_PORTAL_PASSWORD falta o es corta (mínimo " + MIN_PASSWORD_LENGTH + " caracteres).");
        }
        return problems;
    }

    /** No se escribe la contraseña en ningún log. */
    @Override
    public String toString() {
        return "AdminPortalSettings[path=" + path + ", email=" + email + "]";
    }
}
