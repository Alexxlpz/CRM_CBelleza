package com.alexxlpz.crm_cbelleza.security;

import com.alexxlpz.crm_cbelleza.services.CenterAccess;
import com.alexxlpz.crm_cbelleza.services.ClientNotificationService;
import com.alexxlpz.crm_cbelleza.services.NotificationDismissalService;
import com.alexxlpz.crm_cbelleza.services.NotificationService;
import com.alexxlpz.crm_cbelleza.services.NotificationService.NotificationItem;
import com.alexxlpz.crm_cbelleza.services.ReviewService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.ui.ModelMap;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.SmartView;

import java.util.List;
import java.util.Set;

/**
 * Añade a todas las vistas los datos del usuario autenticado que usan la navbar y los fragmentos
 * (rol, nombre, centro y notificaciones). Así ningún controlador tiene que repetirlos.
 * <p>
 * Es un interceptor y no un {@code @ModelAttribute}: así solo trabaja cuando de verdad se pinta una página. Antes la
 * campana se calculaba también al pedir una foto, un JSON o un envío que acaba en redirección.
 */
@Component
public class CurrentUserModelAdvice implements HandlerInterceptor {

    private final NotificationService notificationService;
    private final ClientNotificationService clientNotificationService;
    private final ReviewService reviewService;
    private final NotificationDismissalService dismissals;
    private final CenterAccess centerAccess;
    private final boolean devLoginEnabled;

    public CurrentUserModelAdvice(NotificationService notificationService,
                                  ClientNotificationService clientNotificationService,
                                  ReviewService reviewService,
                                  NotificationDismissalService dismissals,
                                  CenterAccess centerAccess,
                                  Environment environment) {
        this.dismissals = dismissals;
        this.centerAccess = centerAccess;
        this.notificationService = notificationService;
        this.clientNotificationService = clientNotificationService;
        this.reviewService = reviewService;
        this.devLoginEnabled = environment.acceptsProfiles(Profiles.of("dev"));
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView mav) {
        if (mav == null || !rendersPage(mav)) {
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        AppUserDetails user = auth != null && auth.getPrincipal() instanceof AppUserDetails details ? details : null;
        addCurrentUser(user, request, mav.getModelMap());
    }

    /** Una vista que se pinta: ni una respuesta con cuerpo propio (mav nulo) ni una redirección. */
    static boolean rendersPage(ModelAndView mav) {
        if (mav.getView() instanceof SmartView view && view.isRedirectView()) {
            return false;
        }
        String name = mav.getViewName();
        return mav.getView() != null || (name != null && !name.startsWith("redirect:") && !name.startsWith("forward:"));
    }

    void addCurrentUser(AppUserDetails user, HttpServletRequest request, ModelMap model) {
        model.addAttribute("devLoginEnabled", devLoginEnabled);
        if (user == null) {
            return;
        }
        model.addAttribute("currentUser", user);
        model.addAttribute("sessionRole", user.getRole().name());
        model.addAttribute("sessionUserName", user.getName());
        model.addAttribute("accountSection", accountSection(request.getRequestURI()));
        model.addAttribute("workerSection", workerSection(request.getRequestURI()));
        if (user.isWorker()) {
            model.addAttribute("sessionCenterId", user.getCenterId());
            model.addAttribute("sessionCenterName", user.getCenterName());
            // Dueño del centro o trabajador estándar: las pantallas esconden lo que solo puede hacer el dueño
            boolean owner = centerAccess.isOwner(user.getCenterId(), user.getId());
            model.addAttribute("isCenterOwner", owner);
            if (!owner && user.getCenterId() != null && "GET".equalsIgnoreCase(request.getMethod())) {
                model.addAttribute("ownerName", centerAccess.ownerName(user.getCenterId()));
            }
            if ("GET".equalsIgnoreCase(request.getMethod()) && user.getCenterId() != null) {
                // Cada trabajador quita los avisos de su campana sin quitárselos a sus compañeros
                List<NotificationItem> notifications = dismissals.visible(user.getId(),
                        notificationService.getNotificationsForCenter(user.getCenterId()), NotificationItem::key);
                model.addAttribute("notifications", notifications);
            }
        } else if ("GET".equalsIgnoreCase(request.getMethod())) {
            model.addAttribute("clientNotifications", clientNotificationService.forClient(user.getId()));
            // «¿Qué tal tu cita?»: una vez por cita completada, en la primera página tranquila que abra después.
            // Mientras reserva o rellena un formulario no sale (tapaba las horas y «Solicitar cita» en el móvil);
            // como solo se da por visto al enseñarse, sigue pendiente para la siguiente de estas páginas.
            if (showsReviewPrompt(request.getRequestURI())) {
                model.addAttribute("reviewPrompt", reviewService.toPrompt(user.getId()).orElse(null));
            }
        }
    }

    /**
     * Apartado de "Mi Cuenta" al que pertenece la página actual; el menú lateral móvil lo marca como activo.
     * Todas las pantallas de gestión (agenda, inventario, clientes...) cuelgan de "Mi Panel".
     */
    /** Apartado del panel en la barra de arriba del trabajador (Agenda, Clientes, Tratamientos, Inventario). */
    /** Páginas en las que puede salir «¿Qué tal tu cita?»: «Mis citas», el buscador de centros y la portada. */
    static boolean showsReviewPrompt(String uri) {
        return REVIEW_PROMPT_PAGES.contains(uri);
    }

    private static final Set<String> REVIEW_PROMPT_PAGES = Set.of("/client/appointments", "/centers", "/home", "/");

    static String workerSection(String uri) {
        if (uri == null || !uri.startsWith("/worker/")) {
            return null;
        }
        for (String section : List.of("calendar", "clients", "treatments", "inventory")) {
            if (uri.equals("/worker/" + section) || uri.startsWith("/worker/" + section + "/")) {
                return section;
            }
        }
        return null;
    }

    static String accountSection(String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.equals("/worker/center") || uri.startsWith("/worker/center/")) {
            return "center";
        }
        if (uri.startsWith("/worker/")) {
            return "panel";
        }
        if (uri.startsWith("/client/appointments")) {
            return "appointments";
        }
        if (uri.startsWith("/client/profile")) {
            return "profile";
        }
        return null;
    }
}
