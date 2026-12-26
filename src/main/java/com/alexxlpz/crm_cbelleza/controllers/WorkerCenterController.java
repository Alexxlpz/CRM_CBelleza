package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.config.SiteModelAdvice;
import com.alexxlpz.crm_cbelleza.mail.CenterOnboardingMailService;
import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.LoyaltyMode;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.forms.LoyaltySettingsForm;
import com.alexxlpz.crm_cbelleza.forms.OpeningHoursForm;
import com.alexxlpz.crm_cbelleza.services.CenterAccess;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import com.alexxlpz.crm_cbelleza.services.TeamService;
import com.alexxlpz.crm_cbelleza.services.TeamService.Invitee;
import com.alexxlpz.crm_cbelleza.services.LoyaltyService;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.services.FriendlyDates;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours.SpecialDay;
import com.alexxlpz.crm_cbelleza.forms.SpecialDayForm;
import com.alexxlpz.crm_cbelleza.exceptions.OutsideHoursException;
import com.alexxlpz.crm_cbelleza.exceptions.SpecialOverlapException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import com.alexxlpz.crm_cbelleza.forms.CenterSocialForm;
import com.alexxlpz.crm_cbelleza.forms.WorkerCenterForm;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.AuthenticationSessionService;
import com.alexxlpz.crm_cbelleza.services.CenterPhotoService;
import com.alexxlpz.crm_cbelleza.services.WorkerPhotoService;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.UserService;
import com.alexxlpz.crm_cbelleza.services.WorkerHoursService;
import com.alexxlpz.crm_cbelleza.services.HoursChangeService;
import com.alexxlpz.crm_cbelleza.services.ResponseTimeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * "Mi centro", repartido en apartados con su página: Centro (datos, foto y horario), Reservas (reservas automáticas,
 * enlace y cartel, tarjeta de puntos), Equipo (equipo y dueño) y Mi cuenta (datos, contraseña, foto y Google Calendar).
 * Solo el dueño cambia el centro; el resto del equipo ve Mi cuenta y, en Reservas, el enlace y el cartel.
 */
@Controller
public class WorkerCenterController {

    private final CenterService centerService;
    private final UserService userService;
    private final AuthenticationSessionService authSession;
    private final GoogleCalendarService googleCalendar;
    private final LoyaltyService loyaltyService;
    private final CenterPhotoService photoService;
    private final WorkerPhotoService workerPhotos;
    private final OpeningHoursService openingHours;
    private final CenterAccess access;
    private final TeamService team;
    private final CenterOnboardingMailService onboardingMail;
    private final SiteModelAdvice site;
    private final WorkerHoursService workerHours;
    private final HoursChangeService hoursChange;
    private final ResponseTimeService responseTimes;
    private final Clock clock;

    public WorkerCenterController(CenterService centerService,
                                  UserService userService,
                                  AuthenticationSessionService authSession,
                                  GoogleCalendarService googleCalendar,
                                  LoyaltyService loyaltyService,
                                  CenterPhotoService photoService,
                                  WorkerPhotoService workerPhotos,
                                  OpeningHoursService openingHours,
                                  CenterAccess access,
                                  TeamService team,
                                  CenterOnboardingMailService onboardingMail,
                                  SiteModelAdvice site,
                                  WorkerHoursService workerHours,
                                  HoursChangeService hoursChange,
                                  ResponseTimeService responseTimes,
                                  Clock clock) {
        this.clock = clock;
        this.responseTimes = responseTimes;
        this.workerHours = workerHours;
        this.hoursChange = hoursChange;
        this.team = team;
        this.onboardingMail = onboardingMail;
        this.site = site;
        this.openingHours = openingHours;
        this.access = access;
        this.loyaltyService = loyaltyService;
        this.photoService = photoService;
        this.workerPhotos = workerPhotos;
        this.centerService = centerService;
        this.userService = userService;
        this.authSession = authSession;
        this.googleCalendar = googleCalendar;
    }

    /** Apartados de «Mi Centro», cada uno en su página: /worker/center/{apartado}. */
    static final String CENTER = "centro";
    static final String BOOKINGS = "reservas";
    static final String TEAM = "equipo";
    static final String ACCOUNT = "cuenta";
    /** Valor de «Automático» en el plazo para contestar las solicitudes. */
    static final String AUTO_RESPONSE = "auto";
    private static final Map<String, String> SECTION_TITLES = Map.of(
            CENTER, "Centro", BOOKINGS, "Reservas", TEAM, "Equipo", ACCOUNT, "Mi cuenta");
    /** Campo que no vale ({@link com.alexxlpz.crm_cbelleza.exceptions.FieldException}) → id del input en la página. */
    private static final Map<String, String> CENTER_FIELDS = Map.of("name", "centerName", "address", "centerAddress",
            "phone", "centerPhone", "email", "centerEmail", "location", "centerAddress", "cabins", "cabins",
            "timeZone", "timeZone");
    private static final Map<String, String> ACCOUNT_FIELDS = Map.of("name", "workerName", "phone", "workerPhone",
            "currentPassword", "currentPassword", "newPassword", "newPassword");

    /**
     * Entrada de «Mi Centro». En escritorio abre el primer apartado (Centro al dueño, Mi cuenta al resto); en el móvil
     * la misma página enseña solo la lista de apartados.
     */
    @GetMapping("/worker/center")
    public String view(@AuthenticationPrincipal AppUserDetails worker, Model model) {
        boolean owner = access.isOwner(worker.getCenterId(), worker.getId());
        model.addAttribute("isIndex", true);
        return render(worker, owner ? CENTER : ACCOUNT, owner, model);
    }

    @GetMapping("/worker/center/{section:centro|reservas|equipo|cuenta}")
    public String section(@AuthenticationPrincipal AppUserDetails worker, @PathVariable String section, Model model) {
        boolean owner = access.isOwner(worker.getCenterId(), worker.getId());
        // El resto del equipo no cambia nada en Centro ni en Equipo: no tiene esos apartados
        if (!owner && (section.equals(CENTER) || section.equals(TEAM))) {
            return "redirect:/worker/center/" + ACCOUNT;
        }
        model.addAttribute("isIndex", false);
        return render(worker, section, owner, model);
    }

    /** Carga solo lo que necesita el apartado (el mapa, el equipo o Google Calendar no se consultan en los demás). */
    private String render(AppUserDetails worker, String section, boolean owner, Model model) {
        Long centerId = worker.getCenterId();
        Center center = centerService.getCenterById(centerId);
        model.addAttribute("center", center);
        model.addAttribute("section", section);
        model.addAttribute("sectionTitle", SECTION_TITLES.get(section));
        model.addAttribute("isOwner", owner);
        model.addAttribute("ownerName", access.ownerName(centerId));
        model.addAttribute("activePage", "center");
        switch (section) {
            case CENTER -> {
                // Teléfono del centro con el prefijo aparte; si no lo lleva, el del país de su zona horaria
                PhoneNumbers.Parts centerPhone = PhoneNumbers.split(center.getPhone(), PhoneNumbers.countryForTimeZone(center.getTimeZone()));
                model.addAttribute("centerPhone", centerPhone);
                model.addAttribute("phoneCountries", PhoneNumbers.countriesWith(centerPhone.country()));
                model.addAttribute("callingCodes", PhoneNumbers.callingCodesText());
                model.addAttribute("timeZones", CenterTimeZones.OPTIONS);
                OpeningHours hours = openingHours.forCenter(centerId);
                if (!model.containsAttribute("hourRows")) {
                    model.addAttribute("hourRows", openingHours.rows(hours));
                }
                // Días con horario especial de hoy en adelante y el formulario para añadir otro
                LocalDate today = CenterClock.now(clock, center).toLocalDate();
                model.addAttribute("specialDays", hours.specialDaysBetween(today, today.plusDays(OpeningHoursService.MAX_SPECIAL_DAYS_AHEAD))
                        .stream().map(day -> new SpecialDayRow(day.date().toString(), capitalize(FriendlyDates.longDate(day.date())),
                                day.label(), day.hoursText(), day.isClosed())).toList());
                if (!model.containsAttribute("specialForm")) {
                    model.addAttribute("specialForm", new SpecialDayForm("", "", "", false, "09:00", "14:00", false, "16:00", "20:00", false));
                }
                model.addAttribute("today", today.toString());
                model.addAttribute("lastSpecialDate", today.plusDays(OpeningHoursService.MAX_SPECIAL_DAYS_AHEAD).toString());
                model.addAttribute("hourOptions", openingHours.timeOptions());
                model.addAttribute("maxPhotoMb", CenterPhotoService.MAX_UPLOAD_MB);
            }
            case BOOKINGS -> {
                model.addAttribute("shortLink", site.siteUrl() + "/c/" + centerService.shortSlug(center));
                model.addAttribute("loyaltyModes", LoyaltyMode.values());
                model.addAttribute("bookingRulesMaxLength", CenterService.BOOKING_RULES_MAX_LENGTH);
                model.addAttribute("responseTimes", responseTimes.forCenter(center));
                model.addAttribute("minAnswered", ResponseTimeService.MIN_ANSWERED);
            }
            case TEAM -> {
                model.addAttribute("teamMembers", team.members(centerId));
                // Horario propio de quien lo tiene («Lunes a viernes: 09:00 - 14:00»); el resto trabaja todo el del centro
                Map<Long, List<String>> teamHours = new HashMap<>();
                workerHours.forCenter(centerId).forEach((id, ownHours) -> teamHours.put(id, ownHours.describe()));
                model.addAttribute("teamHours", teamHours);
                model.addAttribute("maxTeamSize", TeamService.MAX_TEAM_SIZE);
                // Quien puede quedarse con el centro: el resto del equipo con la cuenta ya activada
                model.addAttribute("transferCandidates", userService.getWorkersByCenter(centerId).stream()
                        .filter(w -> !w.getId().equals(worker.getId()) && w.hasAccount())
                        .toList());
            }
            default -> {
                model.addAttribute("calendarSync", googleCalendar.status(worker.getId()));
                model.addAttribute("maxPhotoMb", CenterPhotoService.MAX_UPLOAD_MB);
                // Su teléfono con el prefijo aparte, como el del centro
                PhoneNumbers.Parts workerPhone = PhoneNumbers.split(userService.getUser(worker.getId()).getPhone(),
                        PhoneNumbers.countryForTimeZone(center.getTimeZone()));
                model.addAttribute("workerPhone", workerPhone);
                model.addAttribute("phoneCountries", PhoneNumbers.countriesWith(workerPhone.country()));
                model.addAttribute("callingCodes", PhoneNumbers.callingCodesText());
            }
        }
        model.addAttribute("worker", userService.getUser(worker.getId()));
        return "worker/center";
    }

    /** Datos públicos del centro (apartado Centro). */
    @PostMapping("/worker/center")
    public String update(@AuthenticationPrincipal AppUserDetails worker,
                         @ModelAttribute WorkerCenterForm form,
                         HttpServletRequest request,
                         HttpServletResponse response,
                         RedirectAttributes redirect) {
        try {
            centerService.updateCenter(worker.getCenterId(), form.center());
            // Recarga el nombre del centro que muestra la navbar
            authSession.refresh(userService.getUser(worker.getId()), request, response);
            redirect.addFlashAttribute("successMessage", "Datos del centro guardados.");
        } catch (BusinessRuleException e) {
            FormErrors.flash(redirect, e, CENTER_FIELDS, FormErrors.pairs("centerName", form.centerName(),
                    "centerAddress", form.centerAddress(), "centerPhoneCountry", form.centerPhoneCountry(),
                    "centerPhone", form.centerPhone(), "centerEmail", form.centerEmail(),
                    "cabins", form.cabins() != null ? form.cabins().toString() : null, "timeZone", form.timeZone()));
        }
        return "redirect:/worker/center/" + CENTER;
    }

    /** Redes sociales del centro (apartado Centro): salen en la ficha que ven los clientes. */
    @PostMapping("/worker/center/social")
    public String updateSocial(@AuthenticationPrincipal AppUserDetails worker,
                               @ModelAttribute CenterSocialForm form,
                               RedirectAttributes redirect) {
        try {
            centerService.updateSocialLinks(worker.getCenterId(), form);
            redirect.addFlashAttribute("successMessage", "Redes sociales guardadas.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/worker/center/" + CENTER + "#redes";
    }

    /** Cuenta del profesional (apartado Mi cuenta): cada uno la suya. */
    @PostMapping("/worker/center/cuenta")
    public String updateAccount(@AuthenticationPrincipal AppUserDetails worker,
                                @ModelAttribute WorkerCenterForm form,
                                HttpServletRequest request,
                                HttpServletResponse response,
                                RedirectAttributes redirect) {
        try {
            User updatedWorker = userService.updateProfile(worker.getId(), form.worker());
            // Recarga el nombre que muestra la navbar
            authSession.refresh(userService.getUser(updatedWorker.getId()), request, response);
            redirect.addFlashAttribute("successMessage", "Datos de tu cuenta guardados.");
        } catch (BusinessRuleException e) {
            FormErrors.flash(redirect, e, ACCOUNT_FIELDS, FormErrors.pairs("workerName", form.workerName(),
                    "workerPhoneCountry", form.workerPhoneCountry(), "workerPhone", form.workerPhone()));
        }
        return "redirect:/worker/center/" + ACCOUNT;
    }

    /** Horario de un profesional del equipo: todo el del centro o uno propio (solo el dueño lo cambia). */
    @GetMapping("/worker/center/team/{workerId}/horario")
    public String workerHoursForm(@AuthenticationPrincipal AppUserDetails worker,
                                  @PathVariable Long workerId, Model model) {
        Long centerId = worker.getCenterId();
        User member = userService.getWorkersByCenter(centerId).stream()
                .filter(w -> w.getId().equals(workerId)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Ese profesional no es de tu centro."));
        OpeningHours centerHours = openingHours.forCenter(centerId);
        Optional<OpeningHours> own = workerHours.forWorker(workerId);
        model.addAttribute("member", member);
        model.addAttribute("customHours", model.containsAttribute("customHours") ? model.getAttribute("customHours") : own.isPresent());
        model.addAttribute("centerHoursLines", centerHours.describe());
        if (!model.containsAttribute("hourRows")) {
            model.addAttribute("hourRows", openingHours.rows(own.orElse(centerHours)));
        }
        model.addAttribute("hourOptions", openingHours.timeOptions());
        model.addAttribute("activePage", "center");
        return "worker/worker_hours";
    }

    @PostMapping("/worker/center/team/{workerId}/horario")
    public String updateWorkerHours(@AuthenticationPrincipal AppUserDetails worker,
                                    @PathVariable Long workerId,
                                    @RequestParam(name = "custom", defaultValue = "false") boolean custom,
                                    @RequestParam(name = "confirmed", defaultValue = "false") boolean confirmed,
                                    @ModelAttribute OpeningHoursForm form,
                                    RedirectAttributes redirect) {
        try {
            hoursChange.changeWorkerHours(worker.getCenterId(), workerId, custom, form, confirmed);
            String name = userService.getUser(workerId).getName();
            redirect.addFlashAttribute("teamMessage", custom
                    ? "Horario de " + name + " guardado. Solo recibirá citas dentro de él."
                    : name + " vuelve a trabajar todo el horario del centro.");
            return "redirect:/worker/center/equipo";
        } catch (OutsideHoursException e) {
            // Sin guardar: la misma pantalla con el horario tecleado y la lista de citas que quedan fuera
            redirect.addFlashAttribute("hoursOutside", e.getLines());
            redirect.addFlashAttribute("hoursOutsideMessage", e.getMessage());
            redirect.addFlashAttribute("customHours", custom);
            redirect.addFlashAttribute("hourRows", openingHours.rows(form));
            return "redirect:/worker/center/team/" + workerId + "/horario";
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            redirect.addFlashAttribute("customHours", custom);
            redirect.addFlashAttribute("hourRows", openingHours.rows(form));
            return "redirect:/worker/center/team/" + workerId + "/horario";
        }
    }

    @PostMapping("/worker/center/hours")
    public String updateHours(@AuthenticationPrincipal AppUserDetails worker,
                              @RequestParam(name = "confirmed", defaultValue = "false") boolean confirmed,
                              @ModelAttribute OpeningHoursForm form,
                              RedirectAttributes redirect) {
        // Igual que la tarjeta de puntos: el aviso va dentro de su tarjeta (#horario)
        try {
            hoursChange.changeCenterHours(worker.getCenterId(), form, confirmed);
            redirect.addFlashAttribute("hoursMessage", "Horario guardado. Los clientes ya solo pueden reservar dentro de él.");
        } catch (OutsideHoursException e) {
            // Sin guardar: la tarjeta con el horario tecleado y la lista de citas que quedan fuera
            redirect.addFlashAttribute("hoursOutside", e.getLines());
            redirect.addFlashAttribute("hoursOutsideMessage", e.getMessage());
            redirect.addFlashAttribute("hourRows", openingHours.rows(form));
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("hoursError", e.getMessage());
            redirect.addFlashAttribute("hourRows", openingHours.rows(form));
        }
        return "redirect:/worker/center/centro#horario";
    }

    /** Un día especial en la lista de «Ajustes»: «Jueves 24 de diciembre · Nochebuena · 09:00 - 14:00». */
    public record SpecialDayRow(String date, String dateText, String label, String hours, boolean closed) {
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /**
     * Día o días seguidos con horario especial (solo el dueño: no está en TeamRoutes). Como el horario semanal, si deja
     * fuera citas avisa con la lista y se guarda con «Guardar igualmente».
     */
    @PostMapping("/worker/center/special-hours")
    public String addSpecialHours(@AuthenticationPrincipal AppUserDetails worker,
                                  @RequestParam(name = "confirmed", defaultValue = "false") boolean confirmed,
                                  @ModelAttribute SpecialDayForm form,
                                  RedirectAttributes redirect) {
        try {
            List<SpecialDay> days = hoursChange.addSpecialDays(worker.getCenterId(), form, confirmed);
            redirect.addFlashAttribute("specialMessage", days.size() == 1
                    ? "Horario especial guardado para el " + FriendlyDates.longDate(days.getFirst().date()) + "."
                    : "Horario especial guardado para " + days.size() + " días.");
        } catch (SpecialOverlapException e) {
            // Sin guardar: la ventana «Aceptar / Cancelar» con los días que ya tenían horario especial
            redirect.addFlashAttribute("specialOverlap", e.getLines());
            redirect.addFlashAttribute("specialOverlapMessage", e.getMessage());
            redirect.addFlashAttribute("specialForm", form);
        } catch (OutsideHoursException e) {
            redirect.addFlashAttribute("specialOutside", e.getLines());
            redirect.addFlashAttribute("specialOutsideMessage", e.getMessage());
            redirect.addFlashAttribute("specialForm", form);
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("specialError", e.getMessage());
            redirect.addFlashAttribute("specialForm", form);
        }
        return "redirect:/worker/center/centro#horario-especial";
    }

    /** Quita el horario especial de un día: vuelve el semanal (solo el dueño). */
    @PostMapping("/worker/center/special-hours/delete")
    public String removeSpecialHours(@AuthenticationPrincipal AppUserDetails worker,
                                     @RequestParam LocalDate date,
                                     @RequestParam(name = "confirmed", defaultValue = "false") boolean confirmed,
                                     RedirectAttributes redirect) {
        try {
            hoursChange.removeSpecialDay(worker.getCenterId(), date, confirmed);
            redirect.addFlashAttribute("specialMessage", "El " + FriendlyDates.longDate(date) + " vuelve al horario de siempre.");
        } catch (OutsideHoursException e) {
            redirect.addFlashAttribute("specialOutside", e.getLines());
            redirect.addFlashAttribute("specialOutsideMessage", e.getMessage());
            redirect.addFlashAttribute("specialRemoving", date.toString());
        } catch (BusinessRuleException | ResourceNotFoundException e) {
            redirect.addFlashAttribute("specialError", e.getMessage());
        }
        return "redirect:/worker/center/centro#horario-especial";
    }

    /** El dueño acepta el contrato de encargo del tratamiento desde el aviso del panel (solo el dueño: TeamRoutes). */
    @PostMapping("/worker/center/dpa")
    public String acceptDataProcessing(@AuthenticationPrincipal AppUserDetails worker, RedirectAttributes redirect) {
        centerService.acceptDataProcessing(worker.getCenterId(), worker.getUsername());
        redirect.addFlashAttribute("successMessage", "Contrato de encargo aceptado. Puedes volver a leerlo cuando quieras en el pie de los términos.");
        return "redirect:/worker/dashboard";
    }

    @PostMapping("/worker/center/owner")
    public String transferOwnership(@AuthenticationPrincipal AppUserDetails worker,
                                    @RequestParam(required = false) Long newOwnerId,
                                    RedirectAttributes redirect) {
        try {
            User newOwner = access.transferOwnership(worker.getCenterId(), worker.getId(), newOwnerId);
            redirect.addFlashAttribute("successMessage", newOwner.getName()
                    + " es ahora el dueño del centro. Tú sigues en el equipo como trabajador.");
            // Ya no es el dueño: /worker/center le abre su cuenta
            return "redirect:/worker/center";
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            return "redirect:/worker/center/" + TEAM;
        }
    }

    @PostMapping("/worker/center/team")
    public String invite(@AuthenticationPrincipal AppUserDetails worker,
                         @RequestParam(required = false) String name,
                         @RequestParam(required = false) String email,
                         RedirectAttributes redirect) {
        // Los avisos van dentro de la tarjeta del equipo (#equipo)
        try {
            if (!published(worker) && team.isWorkerWithoutTeam(email)) {
                // Un centro sin publicar no envía correos a nadie salvo a su responsable
                throw new BusinessRuleException("Ese correo ya tiene cuenta en Cuquora: podrás invitarle a tu equipo en cuanto publiquemos tu centro.");
            }
            Invitee invitee = team.invite(worker.getCenterId(), worker.getId(), name, email);
            if (invitee.joinInvitation()) {
                // Ya tenía cuenta: entra cuando acepte desde su correo (nadie entra en un equipo sin quererlo)
                onboardingMail.sendTeamInvitationAsync(invitee.name(), invitee.email(), invitee.centerName(), invitee.token(), site.siteUrl());
                redirect.addFlashAttribute("teamMessage", invitee.name() + " ya tenía cuenta en Cuquora. Le hemos enviado una invitación a "
                        + invitee.email() + ": entrará en tu equipo cuando la acepte.");
            } else if (!published(worker)) {
                // Un centro sin publicar no envía correos: la invitación sale al publicarlo (TeamService.invitationsOnPublish)
                redirect.addFlashAttribute("teamMessage", invitee.name() + " ya está en tu equipo. Le enviaremos la invitación a "
                        + invitee.email() + " en cuanto publiquemos tu centro.");
            } else {
                onboardingMail.sendInvitationAsync(invitee.name(), invitee.email(), invitee.centerName(), invitee.token(), site.siteUrl());
                redirect.addFlashAttribute("teamMessage", "Invitación enviada a " + invitee.email()
                        + ". " + invitee.name() + " entrará en cuanto cree su contraseña.");
            }
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("teamError", e.getMessage());
            redirect.addFlashAttribute("inviteName", name);
            redirect.addFlashAttribute("inviteEmail", email);
        }
        return "redirect:/worker/center/equipo";
    }

    @PostMapping("/worker/center/team/{workerId}/resend")
    public String resendInvitation(@AuthenticationPrincipal AppUserDetails worker,
                                   @PathVariable Long workerId,
                                   RedirectAttributes redirect) {
        try {
            if (!published(worker)) {
                throw new BusinessRuleException("La invitación saldrá sola en cuanto publiquemos tu centro.");
            }
            Invitee invitee = team.resend(worker.getCenterId(), worker.getId(), workerId);
            onboardingMail.sendInvitationAsync(invitee.name(), invitee.email(), invitee.centerName(), invitee.token(), site.siteUrl());
            redirect.addFlashAttribute("teamMessage", "Invitación enviada de nuevo a " + invitee.email() + ". El enlace anterior ya no vale.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("teamError", e.getMessage());
        }
        return "redirect:/worker/center/equipo";
    }

    @PostMapping("/worker/center/team/{workerId}/remove")
    public String removeFromTeam(@AuthenticationPrincipal AppUserDetails worker,
                                 @PathVariable Long workerId,
                                 RedirectAttributes redirect) {
        try {
            User removed = team.remove(worker.getCenterId(), worker.getId(), workerId);
            redirect.addFlashAttribute("teamMessage", removed.getName() + (removed.hasAccount()
                    ? " ya no está en el equipo. Sus citas pasadas siguen en la agenda y en las fichas."
                    : " ya no está en el equipo y su invitación ha dejado de valer."));
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("teamError", e.getMessage());
        }
        return "redirect:/worker/center/equipo";
    }

    @PostMapping("/worker/center/loyalty")
    public String updateLoyalty(@AuthenticationPrincipal AppUserDetails worker,
                                @ModelAttribute LoyaltySettingsForm form,
                                RedirectAttributes redirect) {
        // El aviso va dentro de la propia tarjeta: al volver, la página baja a #puntos y no se vería el de arriba
        boolean wasEnabled = centerService.getCenterById(worker.getCenterId()).isLoyaltyEnabled();
        try {
            Center center = loyaltyService.updateSettings(worker.getCenterId(), form);
            String message;
            if (!center.isLoyaltyEnabled()) {
                message = "Tarjeta de puntos desactivada. Los puntos ya ganados se conservan.";
            } else if (wasEnabled) {
                message = "Tarjeta de puntos guardada. Los cambios cuentan desde ahora.";
            } else {
                message = "Tarjeta de puntos activada. Tus clientes suman puntos desde hoy.";
            }
            redirect.addFlashAttribute("loyaltyMessage", message);
        } catch (BusinessRuleException e) {
            // Se devuelve lo escrito para no perderlo
            redirect.addFlashAttribute("loyaltyError", e.getMessage());
            redirect.addFlashAttribute("loyaltyForm", form);
        }
        return "redirect:/worker/center/reservas#puntos";
    }

    @PostMapping("/worker/center/bookings")
    public String updateBookings(@AuthenticationPrincipal AppUserDetails worker,
                                 @RequestParam boolean autoAccept,
                                 RedirectAttributes redirect) {
        centerService.setAutoAcceptBookings(worker.getCenterId(), autoAccept);
        redirect.addFlashAttribute("bookingsMessage", autoAccept
                ? "Activado: las citas que pidan tus clientes en un hueco libre quedarán confirmadas al momento."
                : "Desactivado: las nuevas solicitudes esperarán a que alguien del equipo las acepte.");
        return "redirect:/worker/center/reservas";
    }

    @PostMapping("/worker/center/reschedule")
    public String updateClientReschedule(@AuthenticationPrincipal AppUserDetails worker,
                                         @RequestParam int hours,
                                         RedirectAttributes redirect) {
        centerService.setClientRescheduleHours(worker.getCenterId(), hours);
        redirect.addFlashAttribute("bookingsMessage", hours == 0
                ? "Guardado: los clientes tendrán que llamaros para cambiar la hora de una cita."
                : "Guardado: los clientes podrán cambiar la hora de sus citas hasta " + hours + " h antes.");
        return "redirect:/worker/center/reservas";
    }

    /** Hasta cuántas horas antes puede el cliente anular él mismo una cita confirmada (0 = hasta que empiece). */
    @PostMapping("/worker/center/cancel-hours")
    public String updateClientCancel(@AuthenticationPrincipal AppUserDetails worker,
                                     @RequestParam int hours,
                                     RedirectAttributes redirect) {
        centerService.setClientCancelHours(worker.getCenterId(), hours);
        redirect.addFlashAttribute("bookingsMessage", hours == 0
                ? "Guardado: tus clientes podrán anular sus citas desde la web hasta que empiecen."
                : "Guardado: tus clientes podrán anular sus citas desde la web hasta " + hours
                        + " h antes. Después tendrán que llamaros.");
        return "redirect:/worker/center/reservas";
    }

    /**
     * Cuántas horas tiene el equipo para contestar una solicitud antes de que se rechace sola: «auto» (lo calcula
     * ResponseTimeService con lo que tardáis de verdad) o 2, 6, 12 o 24.
     */
    @PostMapping("/worker/center/response-hours")
    public String updateResponseHours(@AuthenticationPrincipal AppUserDetails worker,
                                      @RequestParam String hours,
                                      RedirectAttributes redirect) {
        if (AUTO_RESPONSE.equals(hours)) {
            Center center = centerService.setRequestResponseAuto(worker.getCenterId());
            redirect.addFlashAttribute("bookingsMessage", "Guardado: el plazo para contestar irá según lo que tardéis de verdad."
                    + " Ahora es de " + responseTimes.forCenter(center).hours() + " h. Las solicitudes que ya tenéis mantienen su plazo.");
            return "redirect:/worker/center/reservas";
        }
        int chosen;
        try {
            chosen = Integer.parseInt(hours);
        } catch (NumberFormatException e) {
            throw new BusinessRuleException("Elige uno de los plazos de la lista.");
        }
        centerService.setRequestResponseHours(worker.getCenterId(), chosen);
        redirect.addFlashAttribute("bookingsMessage", "Guardado: tendréis " + chosen + " h para contestar cada solicitud nueva"
                + " (si la cita es antes, hasta 2 h antes de su hora). Las que ya tenéis mantienen su plazo.");
        return "redirect:/worker/center/reservas";
    }

    /** Antelación mínima para pedir o cambiar una cita desde la web (0 = sin mínimo). El equipo no la tiene en la agenda. */
    @PostMapping("/worker/center/min-notice")
    public String updateMinNotice(@AuthenticationPrincipal AppUserDetails worker,
                                  @RequestParam int hours,
                                  RedirectAttributes redirect) {
        centerService.setMinNoticeHours(worker.getCenterId(), hours);
        redirect.addFlashAttribute("bookingsMessage", hours == 0
                ? "Guardado: tus clientes podrán pedir cualquier hora libre desde la web, aunque sea dentro de un rato."
                : "Guardado: tus clientes podrán pedir o cambiar citas desde la web con al menos " + hours + " h de antelación.");
        return "redirect:/worker/center/reservas";
    }

    @PostMapping("/worker/center/rules")
    public String updateBookingRules(@AuthenticationPrincipal AppUserDetails worker,
                                     @RequestParam(required = false) String rules,
                                     RedirectAttributes redirect) {
        try {
            Center center = centerService.setBookingRules(worker.getCenterId(), rules);
            redirect.addFlashAttribute("rulesMessage", center.getBookingRules() == null
                    ? "Normas quitadas: ya no salen en vuestra ficha ni al reservar."
                    : "Normas guardadas. Tus clientes las verán en vuestra ficha y antes de pedir cita.");
        } catch (BusinessRuleException e) {
            // Se devuelve lo escrito para no perderlo
            redirect.addFlashAttribute("rulesError", e.getMessage());
            redirect.addFlashAttribute("rulesDraft", rules);
        }
        return "redirect:/worker/center/reservas#normas";
    }

    @PostMapping("/worker/center/photo")
    public String updatePhoto(@AuthenticationPrincipal AppUserDetails worker,
                              @RequestParam(required = false) MultipartFile photo,
                              RedirectAttributes redirect) {
        try {
            var prepared = photoService.prepare(photo)
                    .orElseThrow(() -> new BusinessRuleException("Elige una foto para subirla."));
            photoService.save(worker.getCenterId(), prepared);
            redirect.addFlashAttribute("photoMessage", "Foto guardada.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("photoError", e.getMessage());
        }
        return "redirect:/worker/center/centro#foto";
    }

    @PostMapping("/worker/center/photo/delete")
    public String removePhoto(@AuthenticationPrincipal AppUserDetails worker, RedirectAttributes redirect) {
        photoService.remove(worker.getCenterId());
        redirect.addFlashAttribute("photoMessage", "Foto quitada.");
        return "redirect:/worker/center/centro#foto";
    }

    private boolean published(AppUserDetails worker) {
        return centerService.getCenterById(worker.getCenterId()).isPublished();
    }

    /** Foto de perfil: cada profesional la suya (no hace falta ser el dueño). */
    @PostMapping("/worker/center/my-photo")
    public String updateMyPhoto(@AuthenticationPrincipal AppUserDetails worker,
                                @RequestParam(required = false) MultipartFile photo,
                                RedirectAttributes redirect) {
        try {
            workerPhotos.save(worker.getId(), photo);
            redirect.addFlashAttribute("myPhotoMessage", "Foto guardada: ya la ven tus clientes al reservar.");
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("myPhotoError", e.getMessage());
        }
        return "redirect:/worker/center/cuenta#mi-foto";
    }

    @PostMapping("/worker/center/my-photo/delete")
    public String removeMyPhoto(@AuthenticationPrincipal AppUserDetails worker, RedirectAttributes redirect) {
        workerPhotos.remove(worker.getId());
        redirect.addFlashAttribute("myPhotoMessage", "Foto quitada.");
        return "redirect:/worker/center/cuenta#mi-foto";
    }
}
