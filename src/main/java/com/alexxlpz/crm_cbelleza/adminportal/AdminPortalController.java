package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.adminportal.AdminActionLog.Action;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalAuth.Access;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Span;
import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.config.SiteModelAdvice;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.CenterPhoto;
import com.alexxlpz.crm_cbelleza.entities.Review;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.mail.CenterOnboardingMailService;
import com.alexxlpz.crm_cbelleza.services.CenterPhotoService;
import com.alexxlpz.crm_cbelleza.services.CenterRegistrationService;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import com.alexxlpz.crm_cbelleza.services.ReviewService;
import com.alexxlpz.crm_cbelleza.services.TeamService;
import com.alexxlpz.crm_cbelleza.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Portal del creador: estadísticas generales de Cuquora, altas de centros pendientes, reseñas denunciadas y el registro
 * de lo hecho. Solo existe si el {@code .env} trae CRM_ADMIN_PORTAL_PATH, CRM_ADMIN_PORTAL_EMAIL y
 * CRM_ADMIN_PORTAL_PASSWORD ({@link AdminPortalEnabled}); su ruta es la de CRM_ADMIN_PORTAL_PATH y no se enlaza desde
 * ninguna página, menú ni correo. Se entra con esa contraseña y un código que llega al correo ({@link AdminPortalAuth}).
 * <p>
 * Sin haber entrado, cada acción responde 404. Si la sesión del portal caducó (8 horas, o 30 minutos sin actividad),
 * vuelve a la pantalla de acceso con un aviso, sin hacer nada.
 */
@Controller
@Conditional(AdminPortalEnabled.class)
@RequestMapping("${" + AdminPortalSettings.PATH + "}")
public class AdminPortalController {

    private static final String NOT_FOUND = "La página que buscas no existe.";
    private static final String EXPIRED = "Tu sesión del portal ha caducado (30 minutos sin actividad u 8 horas). "
            + "Vuelve a entrar: no se ha hecho nada.";
    private static final String MAP_URL = "https://www.openstreetmap.org/?mlat=%s&mlon=%s#map=18/%s/%s";

    private final AdminPortalSettings settings;
    private final AdminPortalAuth auth;
    private final AdminStatsService stats;
    private final AdminActionLog actions;
    private final CenterRegistrationService registrations;
    private final CenterPhotoService photos;
    private final ReviewService reviews;
    private final UserService users;
    private final OpeningHoursService openingHours;
    private final TeamService team;
    private final CenterOnboardingMailService mailService;
    private final SiteModelAdvice site;

    public AdminPortalController(AdminPortalSettings settings, AdminPortalAuth auth, AdminStatsService stats,
                                 AdminActionLog actions, CenterRegistrationService registrations,
                                 CenterPhotoService photos, ReviewService reviews, UserService users,
                                 OpeningHoursService openingHours, TeamService team,
                                 CenterOnboardingMailService mailService, SiteModelAdvice site) {
        this.settings = settings;
        this.auth = auth;
        this.stats = stats;
        this.actions = actions;
        this.registrations = registrations;
        this.photos = photos;
        this.reviews = reviews;
        this.users = users;
        this.openingHours = openingHours;
        this.team = team;
        this.mailService = mailService;
        this.site = site;
    }

    /** Alta pendiente con lo que hace falta para decidir (lo mismo que enseñaba la página del enlace del correo). */
    public record PendingCenter(Center center, List<User> team, List<String> hours, String timeZone, String mapUrl) {
        public boolean hasPhoto() {
            return center.getPhotoUpdatedAt() != null;
        }
    }

    /** Ningún buscador la guarda y, si se sale a otra web, no se le cuenta desde qué ruta. */
    @ModelAttribute
    public void privateHeaders(HttpServletResponse response, Model model) {
        response.setHeader("X-Robots-Tag", "noindex, nofollow, noarchive");
        response.setHeader("Referrer-Policy", "no-referrer");
        model.addAttribute("portalPath", settings.path());
    }

    @GetMapping
    public String portal(@RequestParam(name = "periodo", required = false) String period, HttpSession session, Model model) {
        Access access = auth.access(session);
        if (access != Access.SIGNED_IN) {
            if (access == Access.EXPIRED && !model.containsAttribute("errorMessage")) {
                model.addAttribute("errorMessage", EXPIRED);
            }
            model.addAttribute("awaitingCode", auth.awaitingCode(session));
            model.addAttribute("attemptsLeft", auth.codeAttemptsLeft(session));
            model.addAttribute("codeLength", AdminPortalAuth.CODE_LENGTH);
            return "admin-portal/login";
        }
        Span span = Span.fromParam(period);
        model.addAttribute("stats", stats.stats(span));
        model.addAttribute("spans", Span.values());
        model.addAttribute("activeCenterDays", AdminStatsService.ACTIVE_CENTER_DAYS);
        model.addAttribute("riskDays", AdminStatsService.RISK_DAYS);
        model.addAttribute("pending", registrations.pendingCenters().stream().map(this::pendingCenter).toList());
        model.addAttribute("reports", reviews.pendingReports());
        model.addAttribute("actions", actions.latest());
        model.addAttribute("idleMinutes", AdminPortalAuth.IDLE_LIMIT.toMinutes());
        Instant lockedUntil = auth.globalLockedUntil();
        if (lockedUntil != null) {
            model.addAttribute("lockedUntil", LocalDateTime.ofInstant(lockedUntil, java.time.ZoneId.systemDefault()));
        }
        return "admin-portal/portal";
    }

    /** El portal del periodo elegido en CSV para Excel. */
    @GetMapping("/csv")
    public ResponseEntity<byte[]> csv(@RequestParam(name = "periodo", required = false) String period, HttpSession session) {
        if (auth.access(session) != Access.SIGNED_IN) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        AdminStatsService.Stats data = stats.stats(Span.fromParam(period));
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(AdminPortalCsv.fileName(data), StandardCharsets.UTF_8).build().toString())
                .body(AdminPortalCsv.of(data).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/entrar")
    public String signIn(@RequestParam(defaultValue = "") String email, @RequestParam(defaultValue = "") String password,
                         HttpServletRequest request, RedirectAttributes redirect) {
        HttpSession session = request.getSession();
        switch (auth.checkPassword(email, password, request.getRemoteAddr(), session)) {
            // La pantalla del código ya dice que se ha enviado
            case CODE_SENT -> request.changeSessionId();
            case WRONG -> redirect.addFlashAttribute("errorMessage", "Correo o contraseña incorrectos.");
            case BLOCKED -> redirect.addFlashAttribute("errorMessage",
                    "Demasiados intentos fallidos. Vuelve a probar dentro de un rato.");
            case CODE_NOT_SENT -> redirect.addFlashAttribute("errorMessage",
                    "No hemos podido enviarte el código. Espera unos minutos y vuelve a probar.");
        }
        return redirectHome();
    }

    @PostMapping("/codigo")
    public String code(@RequestParam(defaultValue = "") String code, HttpServletRequest request, RedirectAttributes redirect) {
        HttpSession session = request.getSession();
        switch (auth.checkCode(code, request.getRemoteAddr(), session)) {
            case SIGNED_IN -> request.changeSessionId();
            case WRONG -> redirect.addFlashAttribute("errorMessage", "El código no es correcto.");
            case EXPIRED -> redirect.addFlashAttribute("errorMessage",
                    "El código ha caducado o ya no vale. Vuelve a escribir la contraseña para recibir otro.");
            case BLOCKED -> redirect.addFlashAttribute("errorMessage",
                    "Demasiados intentos fallidos. Vuelve a probar dentro de un rato.");
        }
        return redirectHome();
    }

    /** «Volver»: descarta el código pendiente y vuelve a pedir la contraseña. Y «Salir» del portal. */
    @PostMapping("/salir")
    public String signOut(HttpSession session, RedirectAttributes redirect) {
        boolean wasIn = auth.access(session) == Access.SIGNED_IN;
        auth.signOut(session);
        if (wasIn) {
            redirect.addFlashAttribute("successMessage", "Has salido del portal.");
        }
        return redirectHome();
    }

    // ---- Altas de centros ----

    @PostMapping("/altas/{id}/publicar")
    public String publish(@PathVariable Long id, @RequestParam(name = "periodo", required = false) String period,
                          HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        String expired = gate(session, redirect);
        if (expired != null) {
            return expired;
        }
        Center center;
        try {
            center = registrations.publishPending(id);
        } catch (ResourceNotFoundException gone) {
            redirect.addFlashAttribute("errorMessage", gone.getMessage());
            return back(period, "altas");
        }
        actions.record(Action.CENTER_PUBLISHED, center.getId(), center.getName(), request.getRemoteAddr());
        mailService.sendPublished(center.getName(), center.getEmail(), site.siteUrl());
        // Hasta ahora solo el responsable había recibido su enlace (ver TeamService.invitationsOnPublish)
        team.invitationsOnPublish(center.getId()).forEach(invitee -> mailService.sendInvitationAsync(
                invitee.name(), invitee.email(), invitee.centerName(), invitee.token(), site.siteUrl()));
        redirect.addFlashAttribute("successMessage",
                center.getName() + " ya aparece en el buscador y en el mapa. Hemos avisado al centro y a su equipo por correo.");
        return back(period, "altas");
    }

    @PostMapping("/altas/{id}/rechazar")
    public String reject(@PathVariable Long id, @RequestParam(name = "periodo", required = false) String period,
                         HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        String expired = gate(session, redirect);
        if (expired != null) {
            return expired;
        }
        String name;
        try {
            name = registrations.rejectPending(id);
        } catch (ResourceNotFoundException gone) {
            redirect.addFlashAttribute("errorMessage", gone.getMessage());
            return back(period, "altas");
        }
        actions.record(Action.CENTER_REJECTED, id, name, request.getRemoteAddr());
        redirect.addFlashAttribute("successMessage", name + " y las cuentas de su equipo se han borrado.");
        return back(period, "altas");
    }

    /** Foto de un alta pendiente (aún no es pública): solo dentro del portal y sin guardarla en ninguna caché. */
    @GetMapping("/altas/{id}/foto")
    public ResponseEntity<byte[]> pendingPhoto(@PathVariable Long id, HttpSession session) {
        if (auth.access(session) != Access.SIGNED_IN) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        Center center = registrations.pendingCenter(id);
        CenterPhoto photo = photos.findPhoto(center.getId())
                .orElseThrow(() -> new ResourceNotFoundException("La foto no existe."));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.getContentType()))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(photo.getData());
    }

    // ---- Reseñas denunciadas ----

    @PostMapping("/resenas/{id}/ocultar")
    public String hideReview(@PathVariable Long id, @RequestParam(name = "periodo", required = false) String period,
                             HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        return moderate(id, true, period, request, session, redirect);
    }

    @PostMapping("/resenas/{id}/mantener")
    public String keepReview(@PathVariable Long id, @RequestParam(name = "periodo", required = false) String period,
                             HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        return moderate(id, false, period, request, session, redirect);
    }

    private String moderate(Long id, boolean hide, String period, HttpServletRequest request, HttpSession session,
                            RedirectAttributes redirect) {
        String expired = gate(session, redirect);
        if (expired != null) {
            return expired;
        }
        Review review;
        try {
            review = reviews.moderate(id, hide);
        } catch (ResourceNotFoundException gone) {
            redirect.addFlashAttribute("errorMessage", "Esa reseña ya no existe.");
            return back(period, "resenas");
        }
        String target = "De " + review.getAuthorName() + " en " + review.getCenter().getName();
        actions.record(hide ? Action.REVIEW_HIDDEN : Action.REVIEW_KEPT, id, target, request.getRemoteAddr());
        redirect.addFlashAttribute("successMessage", hide
                ? "Reseña oculta: ya no sale en la ficha del centro ni cuenta en su nota."
                : "La reseña de " + review.getAuthorName() + " sigue publicada.");
        return back(period, "resenas");
    }

    // ---- Ayudas ----

    /**
     * Antes de cada acción: sin haber entrado nunca, 404 (no se cuenta qué hay aquí); con la sesión del portal caducada,
     * vuelta a la pantalla de acceso con el aviso. Devuelve null si puede seguir.
     */
    private String gate(HttpSession session, RedirectAttributes redirect) {
        return switch (auth.access(session)) {
            case SIGNED_IN -> null;
            case EXPIRED -> {
                redirect.addFlashAttribute("errorMessage", EXPIRED);
                yield redirectHome();
            }
            case NONE -> throw new ResourceNotFoundException(NOT_FOUND);
        };
    }

    private PendingCenter pendingCenter(Center center) {
        return new PendingCenter(center, users.getWorkersByCenter(center.getId()),
                openingHours.forCenter(center.getId()).describe(),
                CenterTimeZones.OPTIONS.getOrDefault(center.getTimeZone(), center.getTimeZone()),
                center.getLatitude() == null || center.getLongitude() == null ? null
                        : MAP_URL.formatted(center.getLatitude(), center.getLongitude(), center.getLatitude(), center.getLongitude()));
    }

    /** De vuelta al portal con el mismo periodo (solo uno de los válidos) y en la sección de la acción. */
    private String back(String period, String anchor) {
        Span span = Span.fromParam(period);
        return redirectHome() + (span == Span.MONTH ? "" : "?periodo=" + span.code()) + "#" + anchor;
    }

    private String redirectHome() {
        return "redirect:" + settings.path();
    }
}
