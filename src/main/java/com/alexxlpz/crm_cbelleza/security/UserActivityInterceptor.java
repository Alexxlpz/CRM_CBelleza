package com.alexxlpz.crm_cbelleza.security;

import com.alexxlpz.crm_cbelleza.services.UserActivityService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Apunta que la cuenta con la sesión iniciada ha usado Cuquora hoy (UserActivityService, para el portal del creador). */
@Component
public class UserActivityInterceptor implements HandlerInterceptor {

    private final UserActivityService activity;

    public UserActivityInterceptor(UserActivityService activity) {
        this.activity = activity;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AppUserDetails user) {
            activity.recordVisit(user.getId());
        }
        return true;
    }
}
