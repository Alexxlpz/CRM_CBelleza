package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.entities.Review;
import com.alexxlpz.crm_cbelleza.security.AdminAccess;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.ReviewService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Reseñas denunciadas por un centro: administración llega desde el enlace del correo y decide si la oculta o la deja
 * publicada. Pide la sesión de la cuenta de administración (AdminAccess); con cualquier otra, la página no existe.
 */
@Controller
public class AdminReviewController {

    private static final String NOT_FOUND = "El enlace no es válido.";

    private final ReviewService reviewService;
    private final AdminAccess adminAccess;

    public AdminReviewController(ReviewService reviewService, AdminAccess adminAccess) {
        this.reviewService = reviewService;
        this.adminAccess = adminAccess;
    }

    @GetMapping("/admin/resenas/{id}")
    public String review(@AuthenticationPrincipal AppUserDetails viewer, @PathVariable Long id, Model model) {
        adminAccess.require(viewer, NOT_FOUND);
        model.addAttribute("review", reviewService.forAdmin(id));
        return "admin-review";
    }

    @PostMapping("/admin/resenas/{id}/ocultar")
    public String hide(@AuthenticationPrincipal AppUserDetails viewer, @PathVariable Long id, RedirectAttributes redirect) {
        adminAccess.require(viewer, NOT_FOUND);
        reviewService.moderate(id, true);
        redirect.addFlashAttribute("successMessage", "Reseña oculta: ya no sale en la ficha del centro ni cuenta en su nota.");
        return "redirect:/admin/resenas/" + id;
    }

    @PostMapping("/admin/resenas/{id}/publicar")
    public String keep(@AuthenticationPrincipal AppUserDetails viewer, @PathVariable Long id, RedirectAttributes redirect) {
        adminAccess.require(viewer, NOT_FOUND);
        Review review = reviewService.moderate(id, false);
        redirect.addFlashAttribute("successMessage", "La reseña de " + review.getAuthorName() + " sigue publicada.");
        return "redirect:/admin/resenas/" + id;
    }
}
