package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.config.SiteModelAdvice;
import com.alexxlpz.crm_cbelleza.dto.PageOf;
import com.alexxlpz.crm_cbelleza.entities.Review;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.mail.InquiryMailService;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.ReviewService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;

/** Reseñas del centro: todo el equipo las lee; responder en público y denunciar una reseña es cosa del dueño. */
@Controller
public class WorkerReviewController {

    private static final String UNANSWERED = "sin-responder";
    /** Reseñas por página: con todas a la vez la pantalla medía 20.000 px con 64 reseñas. */
    static final int PAGE_SIZE = 20;

    private final ReviewService reviewService;
    private final InquiryMailService mailService;
    private final SiteModelAdvice site;

    public WorkerReviewController(ReviewService reviewService, InquiryMailService mailService, SiteModelAdvice site) {
        this.reviewService = reviewService;
        this.mailService = mailService;
        this.site = site;
    }

    @GetMapping("/worker/reviews")
    public String reviews(@AuthenticationPrincipal AppUserDetails worker,
                          @RequestParam(name = "filtro", required = false) String filter,
                          @RequestParam(name = "pagina", required = false) Integer page,
                          Model model) {
        Long centerId = worker.getCenterId();
        List<Review> all = reviewService.allForCenter(centerId);
        boolean onlyUnanswered = UNANSWERED.equals(filter);
        PageOf<Review> shown = PageOf.of(onlyUnanswered ? all.stream().filter(review -> !review.hasReply()).toList() : all,
                page, PAGE_SIZE);
        model.addAttribute("reviews", shown.items());
        model.addAttribute("reviewPage", shown);
        model.addAttribute("previousPageUrl", listUrl(onlyUnanswered, shown.page() - 1, null));
        model.addAttribute("nextPageUrl", listUrl(onlyUnanswered, shown.page() + 1, null));
        model.addAttribute("onlyUnanswered", onlyUnanswered);
        model.addAttribute("totalCount", all.size());
        model.addAttribute("unansweredCount", all.stream().filter(review -> !review.hasReply()).count());
        model.addAttribute("rating", reviewService.rating(centerId));
        model.addAttribute("ratingDistribution", reviewService.distribution(centerId));
        model.addAttribute("reportReasonMax", Review.MAX_REPORT_REASON);
        return "worker/reviews";
    }

    @PostMapping("/worker/reviews/{id}/reply")
    public String reply(@AuthenticationPrincipal AppUserDetails worker,
                        @PathVariable Long id,
                        @RequestParam(required = false) String reply,
                        @RequestParam(name = "filtro", required = false) String filter,
                        @RequestParam(name = "pagina", required = false) Integer page,
                        RedirectAttributes redirect) {
        try {
            Review review = reviewService.reply(worker.getCenterId(), id, reply);
            redirect.addFlashAttribute("successMessage", review.hasReply()
                    ? "Respuesta publicada. " + review.getAuthorName() + " y el resto de clientes ya pueden verla."
                    : "Respuesta quitada.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        // En «Sin responder» la reseña recién contestada ya no está en la lista: se vuelve a la página, sin ancla
        boolean onlyUnanswered = UNANSWERED.equals(filter);
        return "redirect:" + listUrl(onlyUnanswered, page == null ? 1 : page, onlyUnanswered ? null : id);
    }

    /** El dueño denuncia una reseña: sigue publicada hasta que administración la revise desde el correo. */
    @PostMapping("/worker/reviews/{id}/report")
    public String report(@AuthenticationPrincipal AppUserDetails worker,
                         @PathVariable Long id,
                         @RequestParam(required = false) String reason,
                         @RequestParam(name = "filtro", required = false) String filter,
                         @RequestParam(name = "pagina", required = false) Integer page,
                         RedirectAttributes redirect) {
        try {
            Review review = reviewService.report(worker.getCenterId(), id, worker.getId(), reason);
            mailService.sendReviewReport(new InquiryMailService.ReviewReport(worker.getCenterName(), review.getAuthorName(),
                    review.getRating(), review.getComment(), review.getReportReason(), worker.getName(),
                    site.siteUrl() + "/admin/resenas/" + review.getId()));
            redirect.addFlashAttribute("successMessage", "Denuncia enviada. La reseña sigue publicada hasta que la revisemos;"
                    + " si incumple las normas, la ocultaremos.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:" + listUrl(UNANSWERED.equals(filter), page == null ? 1 : page, id);
    }

    /** «/worker/reviews» con el filtro y la página que se estaban viendo (la primera, sin parámetro) y, si se da, el ancla. */
    static String listUrl(boolean onlyUnanswered, int page, Long anchorReviewId) {
        UriComponentsBuilder url = UriComponentsBuilder.fromPath("/worker/reviews");
        if (onlyUnanswered) {
            url.queryParam("filtro", UNANSWERED);
        }
        if (page > 1) {
            url.queryParam("pagina", page);
        }
        if (anchorReviewId != null) {
            url.fragment("resena-" + anchorReviewId);
        }
        return url.toUriString();
    }
}
