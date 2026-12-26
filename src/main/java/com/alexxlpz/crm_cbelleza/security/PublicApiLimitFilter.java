package com.alexxlpz.crm_cbelleza.security;

import com.alexxlpz.crm_cbelleza.security.PublicApiLimiter.Api;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Aplica {@link PublicApiLimiter} a {@code /api/centers/**} antes de llegar al controlador: pasado el límite responde
 * 429 con {@code Retry-After} y el mismo JSON de error que el resto de la API ({@code message} en español, y
 * {@code code: TOO_MANY_REQUESTS} para que el buscador y el selector de hora lo reconozcan). Reconoce las rutas con los
 * comparadores de Spring Security, creados en {@code SecurityConfig}, como {@link LoginThrottleFilter}.
 */
public class PublicApiLimitFilter extends OncePerRequestFilter {

    private final PublicApiLimiter limiter;
    private final RequestMatcher availability;
    private final RequestMatcher publicApi;

    public PublicApiLimitFilter(PublicApiLimiter limiter, RequestMatcher availability, RequestMatcher publicApi) {
        this.limiter = limiter;
        this.availability = availability;
        this.publicApi = publicApi;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !publicApi.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Api api = availability.matches(request) ? Api.AVAILABILITY : Api.SEARCH;
        long retryAfter = limiter.acquire(api, request.getRemoteAddr());
        if (retryAfter > 0) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            // Los mensajes son fijos (sin comillas ni nada que escapar)
            response.getWriter().write("{\"message\":\"" + api.message() + "\",\"code\":\"TOO_MANY_REQUESTS\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
