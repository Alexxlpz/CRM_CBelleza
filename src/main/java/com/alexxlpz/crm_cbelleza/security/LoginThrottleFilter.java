package com.alexxlpz.crm_cbelleza.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Corta el envío del login (POST /login) mientras la cuenta o la IP estén cerradas por {@link LoginAttemptService}:
 * ni siquiera se comprueba la contraseña, así que seguir probando no sirve de nada. Vuelve a /login?blocked.
 * <p>
 * Reconoce el login con el mismo comparador con el que Spring Security lo procesa ({@link PathPatternRequestMatcher},
 * que descodifica la ruta), creado en {@code SecurityConfig}. Comparando el texto de {@code getRequestURI()} con
 * "/login", {@code POST /%6Cogin} entraba sin pasar por el freno.
 */
public class LoginThrottleFilter extends OncePerRequestFilter {

    private final LoginAttemptService attempts;
    private final RequestMatcher loginRequest;

    public LoginThrottleFilter(LoginAttemptService attempts, RequestMatcher loginRequest) {
        this.attempts = attempts;
        this.loginRequest = loginRequest;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !loginRequest.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String identifier = request.getParameter("identifier");
        if (attempts.isBlocked(identifier, request.getRemoteAddr())) {
            if (identifier != null) {
                request.getSession().setAttribute(LoginFailureHandler.LAST_IDENTIFIER_ATTRIBUTE, identifier.trim());
            }
            response.sendRedirect(request.getContextPath() + "/login?blocked");
            return;
        }
        chain.doFilter(request, response);
    }
}
