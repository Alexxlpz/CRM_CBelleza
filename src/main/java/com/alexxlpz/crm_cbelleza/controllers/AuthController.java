package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.booking.BookingSourceTracker;
import com.alexxlpz.crm_cbelleza.config.GoogleLoginSettings;
import com.alexxlpz.crm_cbelleza.config.SiteModelAdvice;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import com.alexxlpz.crm_cbelleza.forms.RegistrationForm;
import com.alexxlpz.crm_cbelleza.mail.CenterOnboardingMailService;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.AuthenticationSessionService;
import com.alexxlpz.crm_cbelleza.security.LoginFailureHandler;
import com.alexxlpz.crm_cbelleza.security.PublicFormLimiter;
import com.alexxlpz.crm_cbelleza.security.RoleHomes;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService;
import com.alexxlpz.crm_cbelleza.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.net.URI;

/**
 * Acceso a la cuenta: pantalla de login (el POST lo procesa Spring Security), registro de clientes
 * y redirección de /profile a la página de perfil de cada rol.
 */
@Controller
public class AuthController {

    private final UserService userService;
    private final AuthenticationSessionService authSession;
    private final GoogleLoginSettings google;
    private final PublicFormLimiter limiter;
    private final CenterOnboardingMailService mailService;
    private final SiteModelAdvice site;
    private final EmailConfirmationService confirmations;
    private final CenterService centers;
    private final BookingSourceTracker bookingSources;
    /** La página que pidió antes de entrar (Spring Security la guarda al mandarla al login), p. ej. reservar en un centro. */
    private final RequestCache requestCache = new HttpSessionRequestCache();

    public AuthController(UserService userService, AuthenticationSessionService authSession, GoogleLoginSettings google,
                          PublicFormLimiter limiter, CenterOnboardingMailService mailService, SiteModelAdvice site,
                          EmailConfirmationService confirmations, CenterService centers,
                          BookingSourceTracker bookingSources) {
        this.confirmations = confirmations;
        this.centers = centers;
        this.bookingSources = bookingSources;
        this.userService = userService;
        this.authSession = authSession;
        this.google = google;
        this.limiter = limiter;
        this.mailService = mailService;
        this.site = site;
    }

    /** Botón «Continuar con Google» en el login y el registro (solo si hay credenciales de Google). */
    @ModelAttribute
    public void addGoogleLogin(Model model) {
        model.addAttribute("googleLoginEnabled", google.isEnabled());
        model.addAttribute("googleLoginUrl", GoogleLoginSettings.AUTHORIZATION_URL);
    }

    @GetMapping("/login")
    public String loginPage(@AuthenticationPrincipal AppUserDetails user, HttpSession session, Model model) {
        if (user != null) {
            return "redirect:" + RoleHomes.homeFor(user);
        }
        Object lastIdentifier = session.getAttribute(LoginFailureHandler.LAST_IDENTIFIER_ATTRIBUTE);
        if (lastIdentifier != null) {
            model.addAttribute("identifier", lastIdentifier);
            session.removeAttribute(LoginFailureHandler.LAST_IDENTIFIER_ATTRIBUTE);
        }
        return "login";
    }

    @GetMapping("/register")
    public String registerPage(@AuthenticationPrincipal AppUserDetails user, Model model, HttpServletRequest request) {
        if (user != null) {
            return "redirect:" + RoleHomes.homeFor(user);
        }
        // Teléfono con el prefijo aparte, como en el alta de centros (fragments/phone-input.html). Si no viene de un
        // intento anterior, el del país desde el que se conecta (o el del idioma del navegador)
        Object country = model.getAttribute("phoneCountry");
        String phoneCountry = country == null ? PhoneNumbers.countryForRequest(request) : country.toString();
        model.addAttribute("phoneCountry", phoneCountry);
        model.addAttribute("phoneCountries", PhoneNumbers.countriesWith(phoneCountry));
        model.addAttribute("callingCodes", PhoneNumbers.callingCodesText());
        return "register";
    }

    @PostMapping("/register")
    public String register(@ModelAttribute RegistrationForm form,
                           HttpServletRequest request,
                           HttpServletResponse response,
                           RedirectAttributes redirect) {
        try {
            limiter.check(PublicFormLimiter.Form.REGISTRATION, request.getRemoteAddr());
            UserService.Registration registration = userService.registerClient(form);
            User client = registration.user();
            if (registration.needsActivation()) {
                // El correo ya era de un cliente de algún centro: se activa desde el enlace que le llega
                mailService.sendAccountActivation(client.getName(), client.getEmail(), registration.activationToken(),
                        site.siteUrl());
                redirect.addFlashAttribute("successMessage", "Te hemos enviado un correo a " + client.getEmail()
                        + " para activar tu cuenta. Abre el enlace y pon ahí tu contraseña.");
                return "redirect:/login";
            }
            // Si venía de pedir cita en un centro, vuelve a esa reserva (y el enlace del correo también)
            String bookingPage = EmailConfirmationService.safeReturnPath(savedPath(request, response));
            confirmations.start(client, bookingPage).ifPresent(sent ->
                    mailService.sendEmailConfirmation(client.getName(), client.getEmail(), sent, site.siteUrl()));
            authSession.login(client, request, response);
            // «Revisa tu correo»: el código de 6 cifras que le acabamos de mandar
            return "redirect:" + EmailConfirmationController.screen(bookingPage);
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            redirect.addFlashAttribute("name", form.name());
            redirect.addFlashAttribute("email", form.email());
            redirect.addFlashAttribute("phone", form.phone());
            redirect.addFlashAttribute("phoneCountry", form.phoneCountryOrDefault());
            return "redirect:/register";
        }
    }

    /**
     * Ruta (sin dominio) de la página guardada antes de mandarla al login, que se olvida aquí; nula si no hay. Si era la
     * reserva de un centro con etiqueta de origen ({@code ?desde=instagram}), se apunta ya en la sesión: la vuelta
     * tras confirmar el correo no la lleva.
     */
    private String savedPath(HttpServletRequest request, HttpServletResponse response) {
        SavedRequest saved = requestCache.getRequest(request, response);
        if (saved == null) {
            return null;
        }
        requestCache.removeRequest(request, response);
        String path;
        try {
            path = URI.create(saved.getRedirectUrl()).getPath();
        } catch (IllegalArgumentException e) {
            return null;
        }
        String bookingPage = EmailConfirmationService.safeReturnPath(path);
        String[] source = saved.getParameterValues("desde");
        if (bookingPage != null && source != null && source.length > 0) {
            centers.findPublishedBySlug(bookingPage.substring(bookingPage.lastIndexOf('/') + 1))
                    .ifPresent(center -> bookingSources.remember(request, center.getId(), source[0]));
        }
        return path;
    }

    @GetMapping("/profile")
    public String profile(@AuthenticationPrincipal AppUserDetails user) {
        return user.isWorker() ? "redirect:/worker/center/cuenta" : "redirect:/client/profile";
    }
}
