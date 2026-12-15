package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.config.SiteModelAdvice;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.FieldException;
import com.alexxlpz.crm_cbelleza.mail.CenterOnboardingMailService;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.AuthenticationSessionService;
import com.alexxlpz.crm_cbelleza.security.RoleHomes;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.CodeCheck;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.Result;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.Sent;
import com.alexxlpz.crm_cbelleza.services.EmailConfirmationService.Status;
import com.alexxlpz.crm_cbelleza.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Confirmar el correo de una cuenta nueva. «Revisa tu correo» (/client/verificar-correo) sale justo después de
 * registrarse y desde los avisos de la reserva y de «Mis citas»: se escribe el código de 6 cifras, se pide otro o se
 * corrige el correo. El botón del correo (/confirmar-correo/{enlace}, público: el secreto va en la ruta) confirma con
 * un clic. {@code volver}: la reserva del centro a la que se vuelve al confirmar (solo rutas de reserva).
 */
@Controller
public class EmailConfirmationController {

    static final String SCREEN = "/client/verificar-correo";

    private final EmailConfirmationService confirmations;
    private final CenterOnboardingMailService mailService;
    private final UserService userService;
    private final AuthenticationSessionService authSession;
    private final SiteModelAdvice site;

    public EmailConfirmationController(EmailConfirmationService confirmations, CenterOnboardingMailService mailService,
                                       UserService userService, AuthenticationSessionService authSession,
                                       SiteModelAdvice site) {
        this.confirmations = confirmations;
        this.mailService = mailService;
        this.userService = userService;
        this.authSession = authSession;
        this.site = site;
    }

    /** Dirección de «Revisa tu correo», con la reserva a la que volver si la hay. */
    static String screen(String back) {
        return SCREEN + (back != null ? "?volver=" + back : "");
    }

    @GetMapping(SCREEN)
    public String screenPage(@AuthenticationPrincipal AppUserDetails client,
                             @RequestParam(name = "volver", required = false) String returnPath, Model model) {
        String back = EmailConfirmationService.safeReturnPath(returnPath);
        Status status = confirmations.status(client.getId());
        if (status.confirmed()) {
            return "redirect:" + (back != null ? back : RoleHomes.CLIENT_HOME);
        }
        model.addAttribute("status", status);
        model.addAttribute("back", back);
        model.addAttribute("laterUrl", back != null ? back : RoleHomes.CLIENT_HOME);
        model.addAttribute("codeLength", EmailConfirmationService.CODE_LENGTH);
        model.addAttribute("validityMinutes", EmailConfirmationService.VALIDITY.toMinutes());
        return "client/verify-email";
    }

    @PostMapping(SCREEN)
    public String checkCode(@AuthenticationPrincipal AppUserDetails client,
                            @RequestParam(required = false) String code,
                            @RequestParam(name = "volver", required = false) String returnPath,
                            RedirectAttributes redirect) {
        CodeCheck check = confirmations.checkCode(client.getId(), code);
        String back = EmailConfirmationService.safeReturnPath(returnPath);
        if (back == null) {
            back = check.returnPath();
        }
        String error = switch (check.outcome()) {
            case CONFIRMED, ALREADY -> null;
            case INCOMPLETE -> "Escribe las " + EmailConfirmationService.CODE_LENGTH + " cifras del código.";
            case WRONG -> check.remaining() == 1 ? "Código incorrecto. Te queda 1 intento."
                    : "Código incorrecto. Te quedan " + check.remaining() + " intentos.";
            case TOO_MANY -> "Has escrito mal el código " + EmailConfirmationService.MAX_ATTEMPTS
                    + " veces y ya no vale. Pulsa «Reenviar código» para recibir otro.";
            case EXPIRED -> "Este código ha caducado. Pulsa «Reenviar código» para recibir otro.";
        };
        if (error != null) {
            redirect.addFlashAttribute("codeError", error);
            return "redirect:" + screen(back);
        }
        redirect.addFlashAttribute("successMessage", "Correo confirmado. Ya puedes pedir cita.");
        return "redirect:" + (back != null ? back : RoleHomes.CLIENT_HOME);
    }

    @PostMapping(SCREEN + "/reenviar")
    public String resend(@AuthenticationPrincipal AppUserDetails client,
                         @RequestParam(name = "volver", required = false) String returnPath,
                         RedirectAttributes redirect) {
        String back = EmailConfirmationService.safeReturnPath(returnPath);
        try {
            Sent sent = confirmations.resend(client.getId(), back);
            User user = userService.getUser(client.getId());
            mailService.sendEmailConfirmation(user.getName(), user.getEmail(), sent, site.siteUrl());
            redirect.addFlashAttribute("successMessage", "Te hemos enviado un código nuevo a " + user.getEmail()
                    + ". El anterior ya no vale.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:" + screen(back);
    }

    @PostMapping(SCREEN + "/cambiar-correo")
    public String changeEmail(@AuthenticationPrincipal AppUserDetails client,
                              @RequestParam(required = false) String email,
                              @RequestParam(name = "volver", required = false) String returnPath,
                              HttpServletRequest request, HttpServletResponse response,
                              RedirectAttributes redirect) {
        String back = EmailConfirmationService.safeReturnPath(returnPath);
        try {
            Sent sent = confirmations.changeEmail(client.getId(), email, back);
            User user = userService.getUser(client.getId());
            // La sesión va por el correo: se pone el nuevo para que siga dentro
            authSession.refresh(user, request, response);
            mailService.sendEmailConfirmation(user.getName(), user.getEmail(), sent, site.siteUrl());
            redirect.addFlashAttribute("successMessage", "Hecho: tu correo es ahora " + user.getEmail()
                    + " y te hemos enviado allí el código.");
        } catch (FieldException e) {
            redirect.addFlashAttribute("emailError", e.getMessage());
            redirect.addFlashAttribute("typedEmail", email);
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:" + screen(back);
    }

    @GetMapping("/confirmar-correo/{token}")
    public String confirmLink(@AuthenticationPrincipal AppUserDetails user, @PathVariable String token,
                              RedirectAttributes redirect) {
        Result result = confirmations.confirm(token);
        boolean ownSession = user != null && user.getId().equals(result.userId());
        switch (result.state()) {
            case VALID -> redirect.addFlashAttribute("successMessage", ownSession
                    ? "Correo confirmado. Ya puedes pedir cita."
                    : "Correo confirmado. Entra con tu cuenta para pedir cita.");
            case USED -> redirect.addFlashAttribute("successMessage", "Tu correo ya estaba confirmado. Ya puedes pedir cita.");
            case EXPIRED -> redirect.addFlashAttribute("errorMessage", ownSession
                    ? "Este enlace ha caducado. Pide otro código con «Reenviar código»."
                    : "Este enlace ha caducado. Entra con tu cuenta y pide otro código con «Reenviar código».");
        }
        if (ownSession) {
            if (result.state() == EmailConfirmationService.State.EXPIRED) {
                return "redirect:" + screen(result.returnPath());
            }
            return "redirect:" + (result.returnPath() != null ? result.returnPath() : RoleHomes.CLIENT_HOME);
        }
        return "redirect:" + (user != null ? RoleHomes.homeFor(user) : "/login");
    }
}
