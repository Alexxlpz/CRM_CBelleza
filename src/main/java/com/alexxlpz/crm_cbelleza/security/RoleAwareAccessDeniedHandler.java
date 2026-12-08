package com.alexxlpz.crm_cbelleza.security;

import com.alexxlpz.crm_cbelleza.exceptions.GlobalExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.support.SessionFlashMapManager;

import java.io.IOException;

/**
 * Si un usuario entra en una zona de otro rol (un trabajador en /client/** o un cliente en /worker/**),
 * se le redirige a su página de inicio con un aviso en lugar de mostrar un error 403.
 * Las peticiones AJAX/API reciben un 403 normal.
 * <p>
 * Un envío con la clave CSRF caducada (la sesión terminó con la página abierta) no es falta de permiso: se dice que la
 * sesión había caducado, en vez de «No tienes permiso» o el «No message available» de Spring.
 */
@Component
public class RoleAwareAccessDeniedHandler implements AccessDeniedHandler {

    private final SessionFlashMapManager flashMapManager = new SessionFlashMapManager();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        if (accessDeniedException instanceof CsrfException) {
            sessionExpired(request, response);
            return;
        }
        boolean isApiCall = request.getRequestURI().startsWith("/api/")
                || "XMLHttpRequest".equals(request.getHeader("X-Requested-With"))
                || !"GET".equalsIgnoreCase(request.getMethod());
        if (isApiCall) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        AppUserDetails user = auth != null && auth.getPrincipal() instanceof AppUserDetails u ? u : null;
        String target = RoleHomes.homeFor(user);

        FlashMap flashMap = new FlashMap();
        flashMap.put("errorMessage", messageFor(user));
        flashMap.setTargetRequestPath(target);
        flashMapManager.saveOutputFlashMap(flashMap, request, response);

        response.sendRedirect(request.getContextPath() + target);
    }

    /** Aviso tras un formulario enviado con la sesión ya caducada (sale en el login o en la página de vuelta). */
    public static final String SESSION_EXPIRED_MESSAGE = "Tu sesión había caducado y no se ha guardado. Vuelve a hacerlo.";
    /** Lo mismo para un envío por fetch: la página sigue abierta con lo escrito, así que basta con entrar en otra pestaña. */
    public static final String SESSION_EXPIRED_FETCH_MESSAGE =
            "Tu sesión ha caducado y no se ha guardado. Entra de nuevo en otra pestaña y vuelve a intentarlo aquí.";

    private void sessionExpired(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getRequestURI().startsWith("/api/") || GlobalExceptionHandler.isFetch(request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"code\":\"SESSION_EXPIRED\",\"message\":\"" + SESSION_EXPIRED_FETCH_MESSAGE + "\"}");
            return;
        }
        String uri = request.getRequestURI();
        if (uri.equals("/logout")) {
            // Cerrar sesión con la sesión ya terminada: no hay nada que avisar
            response.sendRedirect(request.getContextPath() + "/login?logout");
            return;
        }
        // Sin ruta de destino: si la página de vuelta pide entrar, el aviso sale en el login y, si no, en la propia página
        FlashMap flashMap = new FlashMap();
        flashMap.put("errorMessage", uri.equals("/login")
                ? "La página llevaba mucho rato abierta. Vuelve a escribir tus datos para entrar."
                : SESSION_EXPIRED_MESSAGE);
        flashMapManager.saveOutputFlashMap(flashMap, request, response);
        response.sendRedirect(request.getContextPath() + GlobalExceptionHandler.backTarget(request, "/login"));
    }

    private String messageFor(AppUserDetails user) {
        if (user != null && user.isWorker()) {
            return "Has iniciado sesión como trabajador y un trabajador no puede consultar otros centros ni reservar citas. Entra con una cuenta de cliente para hacerlo.";
        }
        if (user != null && user.isClient()) {
            return "Esa sección es exclusiva para el personal de los centros.";
        }
        return "No tienes permiso para acceder a esa página.";
    }
}
