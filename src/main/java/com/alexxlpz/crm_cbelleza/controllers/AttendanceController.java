package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.services.AttendanceService;
import com.alexxlpz.crm_cbelleza.services.BookingService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * «Confirmo» y «No puedo ir» del recordatorio de las 24 h. El correo lleva a la página y allí se pulsa otra vez: los
 * antivirus de algunos correos abren los enlaces por su cuenta y un enlace que anulara al abrirse anularía citas solo.
 * Es pública (el secreto va en la ruta, como las invitaciones): sirve también a las clientas sin cuenta. Los dos envíos
 * van sin clave CSRF ({@code SecurityConfig}): quien no tiene el enlace no puede hacer nada con ellos.
 */
@Controller
public class AttendanceController {

    /** Lo que eligió en el correo: la página enseña primero ese botón. */
    static final String ANSWER_YES = "voy";
    static final String ANSWER_NO = "no-puedo-ir";

    private final AttendanceService attendance;
    private final BookingService booking;

    public AttendanceController(AttendanceService attendance, BookingService booking) {
        this.attendance = attendance;
        this.booking = booking;
    }

    /**
     * Un enlace que ya no vale (lo ha sustituido el recordatorio de la hora nueva, o está mal copiado) responde 404, pero
     * con la misma página y lo que puede hacer, no con el «Ni rastro de esta página» de siempre.
     */
    @GetMapping("/cita/{token}")
    public String page(@PathVariable String token, @RequestParam(name = "respuesta", required = false) String answer,
                       Model model, HttpServletResponse response) {
        try {
            model.addAttribute("attendance", attendance.view(token));
        } catch (ResourceNotFoundException e) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "attendance";
        }
        model.addAttribute("token", token);
        model.addAttribute("wantsToCancel", ANSWER_NO.equals(answer));
        return "attendance";
    }

    @PostMapping("/cita/{token}/confirmar")
    public String confirm(@PathVariable String token, RedirectAttributes redirect) {
        try {
            attendance.confirm(token);
            redirect.addFlashAttribute("successMessage", "Gracias por confirmar. Te esperamos.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        } catch (ResourceNotFoundException e) {
            // El enlace ha dejado de valer con la página abierta: la página lo explica
        }
        return "redirect:/cita/{token}";
    }

    @PostMapping("/cita/{token}/anular")
    public String cancel(@PathVariable String token, RedirectAttributes redirect) {
        try {
            booking.cancelFromReminder(token);
            redirect.addFlashAttribute("successMessage", "Cita anulada. Hemos avisado al centro y el hueco queda libre.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        } catch (ResourceNotFoundException e) {
            // El enlace ha dejado de valer con la página abierta: la página lo explica
        }
        return "redirect:/cita/{token}";
    }
}
