package com.alexxlpz.crm_cbelleza.exceptions;

import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.RoleHomes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.support.RequestContextUtils;

import java.net.URI;
import java.util.Map;

/**
 * Errores de las pantallas (no de las llamadas JSON, que trata {@link ApiExceptionHandler}): los recursos inexistentes
 * van a la página 404 propia y una regla de negocio que ningún controlador ha capturado vuelve a la pantalla anterior
 * con su mensaje, en vez de acabar en un error 500.
 */
@ControllerAdvice(annotations = Controller.class)
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(ResourceNotFoundException ex, Model model) {
        model.addAttribute("status", 404);
        model.addAttribute("error", "No encontrado");
        model.addAttribute("message", ex.getMessage());
        return "error/404";
    }

    /**
     * Red de seguridad: lo normal es que cada controlador capture la {@link BusinessRuleException} y devuelva el
     * formulario relleno. Si alguno no lo hace, un envío vuelve a la página de la que venía (solo si es de esta misma
     * web) con el mensaje; una página que no se puede abrir enseña el mensaje en la página de error.
     */
    @ExceptionHandler(BusinessRuleException.class)
    public Object handleBusinessRule(BusinessRuleException ex, HttpServletRequest request, HttpServletResponse response,
                                     Model model) {
        log.warn("Regla de negocio sin capturar en {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getMessage());
        if (isFetch(request)) {
            // Un fetch no sigue bien una redirección a una página: recibe el mensaje como las llamadas @ApiEndpoint
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
        }
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            // Volver atrás desde un GET podría repetir el mismo error sin fin: se enseña aquí
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            model.addAttribute("status", 400);
            model.addAttribute("businessMessage", ex.getMessage());
            return "error";
        }
        RequestContextUtils.getOutputFlashMap(request).put("errorMessage", ex.getMessage());
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        AppUserDetails user = auth != null && auth.getPrincipal() instanceof AppUserDetails details ? details : null;
        return "redirect:" + backTarget(request, RoleHomes.homeFor(user));
    }

    /** Petición hecha desde JavaScript: app.js añade X-Requested-With a los envíos; las lecturas piden JSON. */
    public static boolean isFetch(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return "XMLHttpRequest".equals(request.getHeader("X-Requested-With"))
                || (accept != null && accept.contains("application/json") && !accept.contains("text/html"));
    }

    /** La página de la que venía el envío (ruta y consulta), solo si es de esta web; si no, {@code fallback}. */
    public static String backTarget(HttpServletRequest request, String fallback) {
        String referer = request.getHeader("Referer");
        if (referer == null || referer.isBlank()) {
            return fallback;
        }
        try {
            URI uri = URI.create(referer.strip());
            boolean sameSite = uri.getHost() == null || uri.getHost().equalsIgnoreCase(request.getServerName());
            String path = uri.getRawPath();
            if (!sameSite || path == null || !path.startsWith("/") || path.startsWith("//")) {
                return fallback;
            }
            return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
