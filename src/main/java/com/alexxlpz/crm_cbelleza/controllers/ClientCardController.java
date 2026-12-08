package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.dto.ClientSummaryDTO;
import com.alexxlpz.crm_cbelleza.dto.PageOf;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.ProductSale;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.DuplicateClientException;
import com.alexxlpz.crm_cbelleza.forms.NewClientForm;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.AppointmentService;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.InventoryService;
import com.alexxlpz.crm_cbelleza.services.LoyaltyService;
import com.alexxlpz.crm_cbelleza.services.ProductSaleService;
import com.alexxlpz.crm_cbelleza.services.ClientCardService;
import com.alexxlpz.crm_cbelleza.services.ClientVisitSummary;
import com.alexxlpz.crm_cbelleza.services.ClientCardService.ClientCardView;
import com.alexxlpz.crm_cbelleza.services.ClientCardTemplateService;
import com.alexxlpz.crm_cbelleza.services.AppointmentMediaService;
import com.alexxlpz.crm_cbelleza.services.TreatmentSummaryService;
import com.alexxlpz.crm_cbelleza.services.WhatsAppLinks;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Cartera de clientes del centro, fichas técnicas y plantilla de la ficha. */
@Controller
@RequestMapping("/worker/clients")
public class ClientCardController {

    /** Parámetros del formulario que no son campos de la ficha. */
    private static final Set<String> NON_FIELD_PARAMS = Set.of("clientId", "redirectAfter", "healthConsent");

    private final ClientCardService clientCardService;
    private final ClientCardTemplateService templateService;
    private final AppointmentService appointmentService;
    private final TreatmentSummaryService summaryService;
    private final AppointmentMediaService mediaService;
    private final ProductSaleService saleService;
    private final LoyaltyService loyaltyService;
    private final InventoryService inventoryService;
    private final CenterService centerService;

    public ClientCardController(ClientCardService clientCardService,
                                ClientCardTemplateService templateService,
                                AppointmentService appointmentService,
                                TreatmentSummaryService summaryService,
                                AppointmentMediaService mediaService,
                                ProductSaleService saleService,
                                LoyaltyService loyaltyService,
                                InventoryService inventoryService,
                                CenterService centerService) {
        this.clientCardService = clientCardService;
        this.templateService = templateService;
        this.appointmentService = appointmentService;
        this.summaryService = summaryService;
        this.mediaService = mediaService;
        this.saleService = saleService;
        this.loyaltyService = loyaltyService;
        this.inventoryService = inventoryService;
        this.centerService = centerService;
    }

    /** Clientes por página: con toda la cartera a la vez, 20 clientes ya medían 7.400 px en el móvil. */
    static final int PAGE_SIZE = 24;

    @GetMapping
    public String list(@AuthenticationPrincipal AppUserDetails worker,
                       @RequestParam(required = false) String search,
                       @RequestParam(name = "pagina", required = false) Integer page,
                       Model model) {
        List<ClientSummaryDTO> clients = clientCardService.getClientsForCenter(worker.getCenterId(), search);
        long filledCards = clients.stream().filter(ClientSummaryDTO::isHasFilledCard).count();
        PageOf<ClientSummaryDTO> shown = PageOf.of(clients, page, PAGE_SIZE);
        model.addAttribute("clients", clients);
        model.addAttribute("clientPage", shown);
        model.addAttribute("previousPageUrl", listUrl(search, shown.page() - 1));
        model.addAttribute("nextPageUrl", listUrl(search, shown.page() + 1));
        model.addAttribute("filledCards", filledCards);
        model.addAttribute("pendingCards", clients.size() - filledCards);
        model.addAttribute("totalAppointments", clients.stream().mapToInt(ClientSummaryDTO::getTotalAppointments).sum());
        model.addAttribute("searchQuery", search);
        return "worker/clients";
    }

    /** La cartera con la búsqueda que se estaba viendo y la página (la primera, sin parámetro). */
    private static String listUrl(String search, int page) {
        UriComponentsBuilder url = UriComponentsBuilder.fromPath("/worker/clients");
        if (search != null && !search.isBlank()) {
            url.queryParam("search", search.trim());
        }
        if (page > 1) {
            url.queryParam("pagina", page);
        }
        return url.encode().toUriString();
    }

    @GetMapping("/{clientId}")
    public String detail(@AuthenticationPrincipal AppUserDetails worker,
                         @PathVariable Long clientId,
                         Model model) {
        ClientCardView view = clientCardService.getCardView(worker.getCenterId(), clientId);
        model.addAttribute("client", view.client());
        model.addAttribute("canEditContact", clientCardService.canEditContact(worker.getCenterId(), view.client()));
        model.addAttribute("card", view.card());
        model.addAttribute("fields", view.fields());
        model.addAttribute("cardData", view.data());
        List<Appointment> appointments = appointmentService.getClientAppointmentsInCenter(worker.getCenterId(), clientId);
        model.addAttribute("appointments", appointments);
        model.addAttribute("alerts", appointments.stream().filter(Appointment::isTreatmentAlert).toList());
        model.addAttribute("noShows", appointments.stream().filter(a -> a.getStatus() == AppointmentStatus.NO_SHOW).count());
        model.addAttribute("centerNow", summaryService.centerNow(worker.getCenterId()));
        model.addAttribute("mediaByAppointment", mediaService.byAppointment(worker.getCenterId(),
                appointments.stream().map(Appointment::getId).toList()));
        List<ProductSale> sales = saleService.salesOf(worker.getCenterId(), clientId);
        model.addAttribute("sales", sales);
        model.addAttribute("salesTotal", sales.stream().mapToDouble(ProductSale::getTotal).sum());
        model.addAttribute("visitSummary", ClientVisitSummary.of(appointments, sales,
                summaryService.centerNow(worker.getCenterId())));
        model.addAttribute("saleItems", inventoryService.getInventoryByCenter(worker.getCenterId()));
        Center center = centerService.getCenterById(worker.getCenterId());
        model.addAttribute("loyalty", loyaltyService.cardFor(center, view.client()));
        // WhatsApp habla de su próxima cita en el centro, si la tiene
        LocalDateTime now = summaryService.centerNow(worker.getCenterId());
        Appointment next = appointments.stream()
                .filter(a -> a.getDateTime().isAfter(now) && (a.getStatus() == AppointmentStatus.CONFIRMED || a.getStatus().isOpen()))
                .min(Comparator.comparing(Appointment::getDateTime)).orElse(null);
        model.addAttribute("whatsAppUrl", view.client().isDeleted() ? null
                : WhatsAppLinks.forClient(view.client().getName(), view.client().getPhone(), center, next, now));
        return "worker/client_detail";
    }

    /** Corrige nombre, teléfono y correo de un cliente creado por el centro (sin cuenta propia). Todo el equipo. */
    @PostMapping("/{clientId}/contact")
    public String saveContact(@AuthenticationPrincipal AppUserDetails worker,
                              @PathVariable Long clientId,
                              @ModelAttribute NewClientForm form,
                              RedirectAttributes redirect) {
        try {
            var result = clientCardService.updateContact(worker.getCenterId(), clientId, form);
            redirect.addFlashAttribute("successMessage", result.emailSkipped()
                    ? "Datos guardados, menos el correo: ya lo usa otra cuenta de Cuquora."
                    : "Datos del cliente guardados.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/worker/clients/" + clientId;
    }

    @PostMapping("/{clientId}/card")
    public String saveCard(@AuthenticationPrincipal AppUserDetails worker,
                           @PathVariable Long clientId,
                           @RequestParam Map<String, String> params,
                           RedirectAttributes redirect) {
        Map<String, String> values = new LinkedHashMap<>();
        params.forEach((key, value) -> {
            if (!key.startsWith("_") && !NON_FIELD_PARAMS.contains(key)) {
                values.put(key, value);
            }
        });
        try {
            clientCardService.saveCardData(worker.getCenterId(), clientId, values,
                    "true".equals(params.get("healthConsent")), worker.getId());
        } catch (BusinessRuleException e) {
            // La página lo evita antes de enviar; esto es por si llega sin JavaScript
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            return "redirect:/worker/clients/" + clientId;
        }
        redirect.addFlashAttribute("successMessage", "Ficha técnica guardada.");
        return redirectAfter(params.get("redirectAfter"), "/worker/clients/" + clientId);
    }

    @PostMapping("/create")
    public String create(@AuthenticationPrincipal AppUserDetails worker,
                         @ModelAttribute NewClientForm form,
                         @RequestParam(value = "confirmDuplicate", defaultValue = "false") boolean confirmDuplicate,
                         RedirectAttributes redirect) {
        try {
            var created = clientCardService.createClientManually(worker.getCenterId(), form, worker.getId(), confirmDuplicate);
            redirect.addFlashAttribute("successMessage", created.emailSkipped()
                    ? "Cliente dado de alta sin correo: ese correo no se puede usar para un cliente nuevo. Ya puedes rellenar su ficha técnica."
                    : "Cliente dado de alta. Ya puedes consultar o rellenar su ficha técnica.");
            return "redirect:/worker/clients/" + created.clientId();
        } catch (DuplicateClientException e) {
            // Se pregunta: abrir la ficha de quien ya está o darlo de alta igualmente (con lo que había escrito)
            redirect.addFlashAttribute("duplicate", Map.of("id", e.getClientId(), "name", e.getClientName(),
                    "samePhone", e.isSamePhone()));
            redirect.addFlashAttribute("duplicateForm", form);
            return "redirect:/worker/clients";
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            return "redirect:/worker/clients";
        }
    }

    @GetMapping("/template")
    public String template(@AuthenticationPrincipal AppUserDetails worker, Model model) {
        model.addAttribute("fields", templateService.getFields(worker.getCenterId()));
        return "worker/client_card_template";
    }

    @PostMapping("/template")
    public String saveTemplate(@AuthenticationPrincipal AppUserDetails worker,
                               @RequestParam(value = "fieldIds", required = false) List<String> ids,
                               @RequestParam(value = "fieldLabels", required = false) List<String> labels,
                               @RequestParam(value = "fieldTypes", required = false) List<String> types,
                               @RequestParam(value = "fieldPlaceholders", required = false) List<String> placeholders,
                               @RequestParam(value = "redirectAfter", required = false) String redirectAfter,
                               RedirectAttributes redirect) {
        try {
            templateService.saveFields(worker.getCenterId(), ids, labels == null ? List.of() : labels, types, placeholders);
            redirect.addFlashAttribute("successMessage", "Plantilla de la ficha guardada.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return redirectAfter(redirectAfter, "/worker/clients/template");
    }

    /** Solo se permite volver a rutas internas del panel (evita redirecciones abiertas). */
    private static String redirectAfter(String requested, String fallback) {
        boolean safe = requested != null && requested.startsWith("/worker/") && !requested.contains("//");
        return "redirect:" + (safe ? requested : fallback);
    }
}
