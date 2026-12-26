package com.alexxlpz.crm_cbelleza.mail;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.googlecalendar.GoogleCalendarService;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.CalendarInvites;
import com.alexxlpz.crm_cbelleza.services.SecureTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Correos de citas (con Brevo u otro SMTP; sin MAIL_HOST salen por consola).
 * <ul>
 *     <li>Al cliente, lo que hace el centro: confirmar, rechazar, crear, mover, proponer horas, anular.</li>
 *     <li>Al centro, lo que hace el cliente: nueva solicitud (o cita ya confirmada si el centro las acepta
 *     automáticamente), aceptar o no una propuesta, anular.</li>
 *     <li>Recordatorio al cliente el día antes (en las 24 h previas a la cita), salvo si acaba de recibir otro aviso de esa cita.</li>
 *     <li>Al centro, un aviso cuando alguna solicitud sin contestar está a punto de vencer; al vencer, a los dos.</li>
 * </ul>
 * Los clientes sin correo real (alta a mano sin correo) no reciben nada. Los correos al cliente llevan como «Responder a»
 * el correo del dueño del centro (o el del centro): si el cliente contesta, le llega al centro y no al buzón de Cuquora.
 * Los de cita confirmada o cambiada de hora llevan la cita en .ics y el enlace de Google Calendar para guardarla en su
 * calendario ({@link CalendarInvites}), salvo si ya la tiene en su Google Calendar conectado. También cuando es la propia
 * clienta quien acepta una hora propuesta o cambia la hora: ese correo solo sale para que pueda poner su calendario al día.
 * Una clienta sin cuenta (dada de alta por el centro) no puede entrar en «Mis citas»: su correo no lleva ese botón.
 */
@Service
public class AppointmentMailService {

    private static final Logger log = LoggerFactory.getLogger(AppointmentMailService.class);
    private static final Locale ES = Locale.forLanguageTag("es");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    /** Sin recordatorio si se avisó de la cita (reserva, confirmación, cambio de hora) hace menos de estas horas. */
    static final int REMINDER_QUIET_HOURS = 12;
    /** Intentos de un recordatorio que no sale (correo caído o tope diario del centro), con este margen entre uno y otro. */
    static final int REMINDER_MAX_ATTEMPTS = 3;
    static final Duration REMINDER_RETRY_AFTER = Duration.ofMinutes(15);

    /** Recordatorios que han fallado: cuántas veces y cuándo se puede volver a probar. Basta en memoria. */
    private final Map<Long, ReminderRetry> reminderRetries = new ConcurrentHashMap<>();

    private record ReminderRetry(int attempts, LocalDateTime notBefore) {
    }
    /** Qué se le dice de su calendario: nada, cómo guardar la cita o, si cambió de hora, que quite la de antes. */
    enum CalendarNote { NONE, ADD, MOVED }

    /** Sin recordatorio si la cita empieza en menos de estas horas: ya no sirve. */
    static final int REMINDER_MIN_LEAD_HOURS = 2;

    /** El centro recibe el aviso de una solicitud sin contestar cuando le quedan estas horas (o menos) para vencer. */
    static final int REQUEST_WARNING_HOURS = 2;
    /** Hasta cuándo se puede aceptar una solicitud aunque haya pasado su plazo (Appointment.getResponseFinalAt). */
    private static final String RESPONSE_FINAL_TEXT = Appointment.FINAL_ANSWER_MARGIN_HOURS + " h antes de la cita";
    /** ...pero no si se pidió o cambió hace menos de estos minutos: el centro acaba de recibir el correo de la solicitud. */
    static final int REQUEST_WARNING_QUIET_MINUTES = 60;

    private final AppointmentRepository appointments;
    private final UserRepository users;
    private final EmailGateway gateway;
    private final ITemplateEngine templateEngine;
    private final Clock clock;
    private final String siteUrl;
    private final DailyQuota dailyQuota;
    private final GoogleCalendarService googleCalendar;

    public AppointmentMailService(AppointmentRepository appointments,
                                  UserRepository users,
                                  EmailGateway gateway,
                                  ITemplateEngine templateEngine,
                                  Clock clock,
                                  GoogleCalendarService googleCalendar,
                                  @Value("${crm.site-url:}") String siteUrl,
                                  @Value("${crm.mail.max-client-emails-per-center-per-day:150}") int maxPerCenterPerDay) {
        this.dailyQuota = new DailyQuota(maxPerCenterPerDay);
        this.googleCalendar = googleCalendar;
        this.appointments = appointments;
        this.users = users;
        this.gateway = gateway;
        this.templateEngine = templateEngine;
        this.clock = clock;
        this.siteUrl = siteUrl.strip().replaceAll("/+$", "");
    }

    /** Avisos de un cambio de cita. Lo llama {@link AppointmentMailListener} tras guardar el cambio. */
    @Transactional(readOnly = true)
    public void notifyChange(Long appointmentId, AppointmentChange change) {
        Appointment app = appointments.findWithDetailsById(appointmentId).orElse(null);
        if (app == null) {
            return;
        }
        String treatment = app.getTreatment().getName();
        String center = app.getCenter().getName();
        String when = when(app.getDateTime());
        switch (change) {
            case REQUESTED -> {
                String due = app.getResponseDueAt() != null ? when(app.getResponseDueAt()) : null;
                toClient(app, "Solicitud enviada: " + treatment, "Hemos enviado tu solicitud",
                        center + " revisará tu solicitud" + (due != null ? " y te contestará antes del " + due : "")
                                + ". Te avisaremos en cuanto la confirme o te proponga otra hora.");
                toCenter(app, "Nueva solicitud de cita: " + treatment + " (" + when + ")", "Nueva solicitud de cita",
                        clientName(app) + " ha pedido cita. Acéptala, recházala o propón otra hora desde la agenda"
                                + (due != null ? " antes del " + due + ". Si no, avisaremos a la clienta de que aún no la habéis"
                                + " contestado; podréis aceptarla hasta " + RESPONSE_FINAL_TEXT + " y después se rechazará sola." : "."));
            }
            case BOOKED -> {
                toClient(app, "Cita confirmada: " + treatment + ", " + when, "Tu cita está confirmada",
                        center + " te espera el " + when + ".", CalendarNote.ADD);
                toCenter(app, "Nueva cita: " + treatment + " (" + when + ")", "Nueva cita confirmada",
                        clientName(app) + " ha reservado cita y ha quedado confirmada automáticamente"
                                + (app.getWorker() != null ? " con " + app.getWorker().getName() : "") + ". Ya está en la agenda.");
            }
            case CONFIRMED -> toClient(app, "Cita confirmada: " + treatment + ", " + when, "Tu cita está confirmada",
                    center + " te espera el " + when + ".", CalendarNote.ADD);
            case CREATED_BY_CENTER -> toClient(app, "Tienes una cita en " + center + ": " + when, "Tienes una cita nueva",
                    center + " te ha reservado " + treatment + " el " + when + ".", CalendarNote.ADD);
            case REJECTED -> toClient(app, "Tu solicitud de cita en " + center, "No hemos podido aceptar tu solicitud",
                    center + " no puede atenderte el " + when + ". Puedes pedir otra hora cuando quieras.");
            case RESCHEDULED -> toClient(app, "Tu cita ha cambiado: " + treatment + ", " + when, "Tu cita ha cambiado",
                    center + " ha cambiado tu cita. Ahora es el " + when + before(app) + ".", CalendarNote.MOVED);
            case PROPOSED -> toClient(app, center + " te propone otra hora para " + treatment, "Te proponemos otra hora",
                    center + " no puede atenderte a la hora que pediste y te propone estas. Entra en «Mis citas» y elige la que te venga bien.");
            // El .ics que se guardó no se puede borrar desde aquí (METHOD:CANCEL solo vale para invitaciones): se le dice
            case CANCELLED_BY_CENTER -> toClient(app, "Cita anulada: " + treatment + ", " + when, "Tu cita se ha anulado",
                    center + " ha anulado tu cita del " + when + ". Disculpa las molestias."
                            + (inHerGoogleCalendar(app) ? "" : " Si la guardaste en tu calendario, bórrala de allí."));
            case PROPOSAL_EXPIRED -> {
                toClient(app, "La propuesta de " + center + " ha caducado", "La propuesta ha caducado",
                        "No elegiste ninguna de las horas propuestas a tiempo. Puedes pedir una cita nueva cuando quieras.");
                toCenter(app, "Propuesta sin respuesta: " + clientName(app), "Propuesta caducada",
                        clientName(app) + " no ha respondido a tiempo a las horas que le propusisteis.");
            }
            // La nota estándar de la cita no se enseña: la ha puesto Cuquora, no el centro (ver send)
            case REQUEST_EXPIRED -> {
                toClient(app, "No hemos podido confirmar tu cita en " + center, "No hemos podido confirmar tu hora",
                        center + " no ha podido confirmar a tiempo tu solicitud de " + treatment + " para el " + when
                                + ", así que la hemos anulado. Pide otra hora cuando quieras.",
                        "Pedir otra hora", bookAgainPath(app), CalendarNote.NONE, false);
                toCenter(app, "Solicitud sin contestar: " + clientName(app), "Solicitud rechazada sin respuesta",
                        "Nadie contestó a tiempo la solicitud de " + clientName(app) + " para el " + when
                                + " y se ha rechazado sola. Le hemos escrito para que pida otra hora.");
            }
            case PROPOSAL_ACCEPTED -> {
                ownChangeToClient(app, "Cita confirmada: " + treatment + ", " + when, "Tu cita está confirmada",
                        "Has elegido el " + when + ". " + center + " te espera.", CalendarNote.ADD);
                toCenter(app, clientName(app) + " ha aceptado la propuesta: " + when, "Propuesta aceptada",
                        clientName(app) + " vendrá el " + when + ". La cita ya está confirmada en la agenda.");
            }
            case PROPOSAL_DECLINED -> toCenter(app, clientName(app) + " no puede a ninguna hora propuesta", "Propuesta rechazada",
                    clientName(app) + " no puede venir a ninguna de las horas que le propusisteis.");
            case CANCELLED_BY_CLIENT -> toCenter(app, "Cita anulada por el cliente: " + clientName(app) + ", " + when, "Cita anulada",
                    clientName(app) + " ha anulado su cita del " + when + ". El hueco vuelve a estar libre.");
            case RESCHEDULED_BY_CLIENT -> {
                ownChangeToClient(app, "Has cambiado tu cita: " + treatment + ", " + when, "Has cambiado tu cita",
                        "Tu cita en " + center + " es ahora el " + when + before(app) + ".", CalendarNote.MOVED);
                toCenter(app, "Cita cambiada por el cliente: " + clientName(app) + ", " + when, "El cliente ha cambiado su cita",
                        clientName(app) + " ha cambiado su cita de " + treatment + ". Ahora es el " + when + before(app)
                                + (app.getWorker() != null ? " con " + app.getWorker().getName() : "") + ".");
            }
            default -> {
                // PROPOSAL_WITHDRAWN: basta con la campana
            }
        }
    }

    /**
     * Recordatorio a los clientes con cita confirmada en las próximas 24 h. Devuelve cuántos se han enviado.
     * Cada cita se apunta como recordada antes de enviar el correo y en su propia transacción: si algo falla
     * (la BD, el SMTP) se pierde como mucho ese recordatorio, pero nunca se reenvía cada minuto ni bloquea los demás.
     * Las 24 h se cuentan en la hora local de cada centro (la de la cita): se busca con un día de margen a cada lado.
     * <p>No se recuerda una cita de la que se avisó hace menos de {@link #REMINDER_QUIET_HOURS} h (acaba de reservarla,
     * de confirmarse o de cambiar de hora: ya tiene ese correo) ni la que empieza en menos de
     * {@link #REMINDER_MIN_LEAD_HOURS} h (llegaría tarde). Esas citas no se apuntan como recordadas: si más tarde
     * vuelven a cumplir las condiciones (pasan las horas de calma), se recuerdan entonces.
     */
    public int sendReminders() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Appointment> candidates = appointments.findByStatusAndReminderSentAtIsNullAndDateTimeBetween(
                AppointmentStatus.CONFIRMED, now.minusDays(1), now.plusDays(2));
        int sent = 0;
        for (Appointment app : candidates) {
            LocalDateTime centerNow = CenterClock.now(clock, app.getCenter());
            if (app.getDateTime().isBefore(centerNow.plusHours(REMINDER_MIN_LEAD_HOURS))
                    || app.getDateTime().isAfter(centerNow.plusHours(24))) {
                continue;
            }
            // lastChangeAt se guarda con el reloj del servidor, igual que «now»
            if (app.getLastChangeAt() != null && app.getLastChangeAt().isAfter(now.minusHours(REMINDER_QUIET_HOURS))) {
                continue;
            }
            ReminderRetry retry = reminderRetries.get(app.getId());
            if (retry != null && now.isBefore(retry.notBefore())) {
                continue;
            }
            // Se aparta antes de enviarlo (dos pasadas a la vez no lo mandan dos veces) y se devuelve si no sale
            if (appointments.markReminderSent(app.getId(), now, AppointmentStatus.CONFIRMED, app.getDateTime()) == 0) {
                continue;
            }
            boolean today = app.getDateTime().toLocalDate().equals(centerNow.toLocalDate());
            String day = today ? "hoy" : "mañana";
            String time = app.getDateTime().format(TIME);
            String treatment = app.getTreatment().getName();
            String center = app.getCenter().getName();
            boolean done = toClient(app, "Recordatorio: " + day + " a las " + time + ", " + treatment + " en " + center,
                    today ? "Hoy tienes cita" : "Mañana tienes cita",
                    "Te recordamos tu cita de " + treatment + " en " + center + " " + day + ", " + when(app.getDateTime())
                            + ". Si no puedes venir, anúlala desde este correo y el hueco quedará libre para otra persona.",
                    "Ver o anular mi cita", null, CalendarNote.NONE, true);
            if (done) {
                reminderRetries.remove(app.getId());
                sent++;
                continue;
            }
            int attempts = retry != null ? retry.attempts() + 1 : 1;
            if (attempts >= REMINDER_MAX_ATTEMPTS) {
                reminderRetries.remove(app.getId());
                log.warn("Recordatorio de la cita {} sin enviar tras {} intentos: no se vuelve a probar", app.getId(), attempts);
            } else {
                reminderRetries.put(app.getId(), new ReminderRetry(attempts, now.plus(REMINDER_RETRY_AFTER)));
                appointments.clearReminderSent(app.getId());
            }
        }
        return sent;
    }

    /**
     * Correo al centro cuando alguna solicitud sin contestar vence en las próximas {@value #REQUEST_WARNING_HOURS} h: uno
     * por centro con las que vencen pronto y cuántas tiene sin contestar en total. Cada solicitud sale en un solo aviso:
     * se apunta antes de escribir ({@code response_reminder_sent_at}) y, si el correo no sale, no se repite (el plazo
     * vence enseguida). Las que se pidieron o cambiaron hace menos de {@value #REQUEST_WARNING_QUIET_MINUTES} min esperan:
     * el centro acaba de recibir su correo. Devuelve a cuántos centros se ha escrito.
     */
    public int sendRequestReminders() {
        LocalDateTime now = LocalDateTime.now(clock);
        Map<Long, List<Appointment>> dueSoonByCenter = new LinkedHashMap<>();
        // Un día de margen a cada lado: cada centro guarda sus horas en su zona horaria
        for (Appointment app : appointments.findByStatusAndResponseReminderSentAtIsNullAndResponseDueAtBetween(
                AppointmentStatus.PENDING, now.minusDays(1), now.plusDays(1))) {
            LocalDateTime centerNow = CenterClock.now(clock, app.getCenter());
            LocalDateTime due = app.getResponseDueAt();
            if (!due.isAfter(centerNow) || due.isAfter(centerNow.plusHours(REQUEST_WARNING_HOURS))) {
                continue;
            }
            // lastChangeAt se guarda con el reloj del servidor, igual que «now»
            if (app.getLastChangeAt() != null && app.getLastChangeAt().isAfter(now.minusMinutes(REQUEST_WARNING_QUIET_MINUTES))) {
                continue;
            }
            dueSoonByCenter.computeIfAbsent(app.getCenter().getId(), id -> new ArrayList<>()).add(app);
        }
        int sent = 0;
        for (List<Appointment> requests : dueSoonByCenter.values()) {
            // Se apartan antes de escribir: dos pasadas a la vez no avisan dos veces, y las que ya se han contestado no salen
            List<Appointment> marked = requests.stream()
                    .filter(app -> appointments.markResponseReminderSent(app.getId(), now, AppointmentStatus.PENDING) == 1)
                    .sorted(Comparator.comparing(Appointment::getResponseDueAt))
                    .toList();
            if (!marked.isEmpty() && requestsDueSoonToCenter(marked)) {
                sent++;
            }
        }
        return sent;
    }

    /** «Tienes N solicitudes sin contestar», con las que vencen pronto y cuándo. true si el correo ha salido. */
    private boolean requestsDueSoonToCenter(List<Appointment> dueSoon) {
        Center center = dueSoon.getFirst().getCenter();
        String to = centerAddress(center);
        if (to == null) {
            return false;
        }
        LocalDateTime centerNow = CenterClock.now(clock, center);
        long total = Math.max(dueSoon.size(),
                appointments.countByCenterIdAndStatusAndDateTimeAfter(center.getId(), AppointmentStatus.PENDING, centerNow));
        int soon = dueSoon.size();
        List<String[]> rows = dueSoon.stream()
                .map(app -> new String[]{"Vence " + dueLabel(app.getResponseDueAt(), centerNow.toLocalDate()),
                        clientName(app) + ", " + app.getTreatment().getName() + ", " + when(app.getDateTime())})
                .toList();
        String intro = (soon == 1
                ? "El plazo para contestar esta solicitud vence pronto. Si nadie del equipo la contesta antes, avisaremos a la"
                + " clienta de que aún no la habéis contestado. Podréis aceptarla hasta " + RESPONSE_FINAL_TEXT
                + "; después se rechazará sola. Contéstala desde «Por aprobar» del panel o desde la agenda."
                : "El plazo para contestar estas solicitudes vence pronto. Si nadie del equipo las contesta antes, avisaremos a"
                + " cada clienta de que aún no las habéis contestado. Podréis aceptarlas hasta " + RESPONSE_FINAL_TEXT
                + "; después se rechazarán solas. Contéstalas desde «Por aprobar» del panel o desde la agenda.")
                + (total > soon ? " En total tienes " + total + " solicitudes sin contestar." : "");
        String subject = total == 1 ? "Tienes 1 solicitud sin contestar" : "Tienes " + total + " solicitudes sin contestar";
        return requestsToCenter(to, center, soon == 1 ? "Una solicitud vence pronto" : soon + " solicitudes vencen pronto",
                intro, rows, subject, "solicitudes que vencen pronto");
    }

    /**
     * Al pasar el plazo de una solicitud sin respuesta ({@code responseDueAt}) ya no se rechaza: se avisa a la clienta de
     * que el centro aún no ha contestado (puede seguir esperando, pedir otra hora o anularla desde «Mis citas») y al centro
     * de que todavía puede aceptarla, hasta {@link Appointment#getResponseFinalAt()}; entonces se rechaza sola
     * (BookingService.expireRequests). Un aviso por plazo, apuntado antes de escribir. Las que se pidieron con menos
     * margen no tienen tiempo extra y no se avisan: se rechazan a su hora. Devuelve a cuántos centros se ha escrito.
     */
    public int sendOverdueNotices() {
        LocalDateTime now = LocalDateTime.now(clock);
        Map<Long, List<Appointment>> overdueByCenter = new LinkedHashMap<>();
        // Un día de margen hacia delante (cada centro guarda sus horas en su zona horaria) y dos hacia atrás
        for (Appointment app : appointments.findByStatusAndOverdueNoticeSentAtIsNullAndResponseDueAtBetween(
                AppointmentStatus.PENDING, now.minusDays(2), now.plusDays(1))) {
            LocalDateTime centerNow = CenterClock.now(clock, app.getCenter());
            if (app.getResponseDueAt().isAfter(centerNow) || !app.getResponseFinalAt().isAfter(centerNow)) {
                continue;
            }
            if (appointments.markOverdueNoticeSent(app.getId(), now, AppointmentStatus.PENDING) != 1) {
                continue;
            }
            String center = app.getCenter().getName();
            toClient(app, center + " aún no ha contestado tu solicitud", "Tu solicitud sigue pendiente",
                    center + " todavía no ha contestado tu solicitud de " + app.getTreatment().getName() + " para el "
                            + when(app.getDateTime()) + ". Puede confirmarla hasta el " + when(app.getResponseFinalAt())
                            + "; si no lo hace, la anularemos y te avisaremos. Si prefieres no esperar, puedes anularla"
                            + " desde «Mis citas» y pedir otra hora.");
            overdueByCenter.computeIfAbsent(app.getCenter().getId(), id -> new ArrayList<>()).add(app);
        }
        int sent = 0;
        for (List<Appointment> overdue : overdueByCenter.values()) {
            if (overdueToCenter(overdue.stream().sorted(Comparator.comparing(Appointment::getResponseFinalAt)).toList())) {
                sent++;
            }
        }
        return sent;
    }

    /** «Ha pasado el plazo de N solicitudes», con hasta cuándo se puede aceptar cada una. true si el correo ha salido. */
    private boolean overdueToCenter(List<Appointment> overdue) {
        Center center = overdue.getFirst().getCenter();
        String to = centerAddress(center);
        if (to == null) {
            return false;
        }
        LocalDate today = CenterClock.now(clock, center).toLocalDate();
        List<String[]> rows = overdue.stream()
                .map(app -> new String[]{"Hasta " + dueLabel(app.getResponseFinalAt(), today),
                        clientName(app) + ", " + app.getTreatment().getName() + ", " + when(app.getDateTime())})
                .toList();
        int n = overdue.size();
        String intro = n == 1
                ? "Ha pasado el plazo para contestar esta solicitud y le hemos dicho a la clienta que aún no la habéis contestado."
                + " Todavía podéis aceptarla hasta la hora que pone; después se rechazará sola."
                : "Ha pasado el plazo para contestar estas solicitudes y le hemos dicho a cada clienta que aún no las habéis"
                + " contestado. Todavía podéis aceptarlas hasta la hora de cada una; después se rechazarán solas.";
        return requestsToCenter(to, center, n == 1 ? "Una solicitud sigue sin contestar" : n + " solicitudes siguen sin contestar",
                intro, rows, n == 1 ? "Ha pasado el plazo de 1 solicitud" : "Ha pasado el plazo de " + n + " solicitudes",
                "solicitudes con el plazo pasado");
    }

    /** Correo al centro con una lista de solicitudes y el botón a «Por aprobar». true si ha salido. */
    private boolean requestsToCenter(String to, Center center, String heading, String intro, List<String[]> rows,
                                     String subject, String what) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("heading", heading);
        vars.put("subtitle", center.getName());
        vars.put("intro", intro);
        vars.put("details", rows);
        vars.put("proposals", List.of());
        vars.put("buttonUrl", siteUrl.isEmpty() ? null : siteUrl + "/worker/dashboard#porAprobar");
        vars.put("buttonLabel", "Contestar las solicitudes");
        try {
            String html = templateEngine.process("email/appointment", new Context(ES, vars));
            gateway.send(new EmailMessage(to, null, null, subject + " - Cuquora", html, List.of()));
            log.info("Aviso de {} enviado a {} ({} solicitud(es))", what, to, rows.size());
            return true;
        } catch (Exception e) {
            log.error("Fallo al enviar el aviso de {} a {}", what, to, e);
            return false;
        }
    }

    /** «hoy a las 14:30», «mañana a las 09:00» o «el jueves 26 de diciembre a las 10:00». */
    private static String dueLabel(LocalDateTime due, LocalDate today) {
        LocalDate day = due.toLocalDate();
        String time = " a las " + due.format(TIME);
        if (day.equals(today)) {
            return "hoy" + time;
        }
        return day.equals(today.plusDays(1)) ? "mañana" + time : "el " + when(due);
    }

    /** Correo del centro para sus avisos: el del centro o, si no tiene uno de verdad, el del dueño. Nulo si no hay. */
    private String centerAddress(Center center) {
        if (hasRealEmail(center.getEmail())) {
            return center.getEmail();
        }
        String owner = center.getOwnerId() == null ? null : users.findById(center.getOwnerId()).map(User::getEmail).orElse(null);
        return hasRealEmail(owner) ? owner : null;
    }

    /** «Pedir otra hora»: la reserva del mismo centro con el tratamiento ya elegido (si sigue en la carta). */
    private static String bookAgainPath(Appointment app) {
        String slug = app.getCenter().getSlug();
        return slug == null ? "/centers" : "/client/centers/" + slug + "?tratamiento=" + app.getTreatment().getId();
    }

    private void toClient(Appointment app, String subject, String heading, String intro) {
        toClient(app, subject, heading, intro, "Ver mis citas", CalendarNote.NONE);
    }

    /** Cita confirmada o con hora nueva: además, para guardarla en su calendario. */
    private void toClient(Appointment app, String subject, String heading, String intro, CalendarNote calendar) {
        toClient(app, subject, heading, intro, "Ver mis citas", calendar);
    }

    /**
     * Lo que acaba de hacer la propia clienta ya lo ha visto en la pantalla: el correo solo sirve para llevar la cita a
     * su calendario, así que sale con la cita confirmada y si no la tiene ya en su Google Calendar conectado.
     */
    private void ownChangeToClient(Appointment app, String subject, String heading, String intro, CalendarNote calendar) {
        if (app.getStatus() == AppointmentStatus.CONFIRMED && !inHerGoogleCalendar(app)) {
            toClient(app, subject, heading, intro, calendar);
        }
    }

    /**
     * Correo a la clienta. Devuelve false solo si tocaba enviarlo y no ha salido (fallo del correo o tope diario del
     * centro), para que el recordatorio se vuelva a intentar; sin correo o con el centro sin publicar no hay nada que hacer.
     */
    private boolean toClient(Appointment app, String subject, String heading, String intro, String buttonLabel, CalendarNote calendarNote) {
        return toClient(app, subject, heading, intro, buttonLabel, null, calendarNote, false);
    }

    /**
     * {@code withAttendance}: el correo lleva «Confirmo» y «No puedo ir» (recordatorio). Su huella se guarda solo si el
     * correo sale: la agenda dice «Recordatorio enviado: aún no ha contestado» únicamente de los que han llegado.
     * {@code buttonPath}: a dónde lleva el botón (nulo = «Mis citas»).
     */
    private boolean toClient(Appointment app, String subject, String heading, String intro, String buttonLabel,
                             String buttonPath, CalendarNote calendarNote, boolean withAttendance) {
        User client = app.getClient();
        if (client == null || !hasRealEmail(client.getEmail())) {
            return true;
        }
        // Un centro sin publicar no escribe a clientes: lo puede dar de alta cualquiera y elegir el nombre del centro,
        // del tratamiento y el mensaje, así que serviría para mandar correos de Cuquora a cualquier dirección.
        if (!app.getCenter().isPublished()) {
            log.info("Correo de cita no enviado a {}: el centro {} aún no está publicado", client.getEmail(), app.getCenter().getId());
            return true;
        }
        if (!dailyQuota.tryUse(app.getCenter().getId(), LocalDate.now(clock))) {
            log.warn("Correo de cita no enviado a {}: el centro {} ha llegado a {} correos a clientes hoy",
                    client.getEmail(), app.getCenter().getId(), dailyQuota.max());
            return false;
        }
        // Con su Google Calendar conectado la cita ya se le añade sola: el archivo se la duplicaría
        CalendarNote calendar = app.getStatus() == AppointmentStatus.CONFIRMED && !inHerGoogleCalendar(app)
                ? calendarNote : CalendarNote.NONE;
        // Sin cuenta, «Ver mis citas» la llevaría a un inicio de sesión que no puede pasar
        String path = !client.hasAccount() ? null : buttonPath != null ? buttonPath : "/client/appointments";
        String token = withAttendance && !siteUrl.isEmpty() ? SecureTokens.newToken() : null;
        boolean sent = send(client.getEmail(), replyToFor(app.getCenter()), app.getCenter().getName(), subject, heading,
                "Hola, " + client.getName(), intro, app, path, buttonLabel, true, calendar, token == null ? null : "/cita/" + token);
        if (sent && token != null) {
            appointments.setAttendanceToken(app.getId(), SecureTokens.hash(token));
        }
        return sent;
    }

    private void toCenter(Appointment app, String subject, String heading, String intro) {
        String to = app.getCenter().getEmail();
        if (!hasRealEmail(to) && app.getWorker() != null) {
            to = app.getWorker().getEmail();
        }
        if (!hasRealEmail(to)) {
            return;
        }
        send(to, null, null, subject, heading, app.getCenter().getName(), intro, app,
                "/worker/calendar?date=" + app.getDateTime().toLocalDate(), "Abrir la agenda", false, CalendarNote.NONE, null);
    }

    /** La cita está en el Google Calendar que conectó la clienta: se le añade, se mueve y se borra sola. */
    private boolean inHerGoogleCalendar(Appointment app) {
        return app.getClient() != null && googleCalendar.status(app.getClient().getId()).connected();
    }

    /** A quién llega la respuesta del cliente: el dueño del centro y, si no tiene correo real, el correo del centro. */
    private String replyToFor(Center center) {
        if (center.getOwnerId() != null) {
            String owner = users.findById(center.getOwnerId()).map(User::getEmail).orElse(null);
            if (hasRealEmail(owner)) {
                return owner;
            }
        }
        return hasRealEmail(center.getEmail()) ? center.getEmail() : null;
    }

    /** true si el correo ha salido. {@code attendancePath}: «/cita/{token}» para «Confirmo» y «No puedo ir» (o nulo). */
    private boolean send(String to, String replyTo, String replyToName, String subject, String heading, String subtitle, String intro,
                         Appointment app, String path, String buttonLabel, boolean toClient, CalendarNote calendarNote,
                         String attendancePath) {
        boolean calendar = calendarNote != CalendarNote.NONE;
        Map<String, Object> vars = new HashMap<>();
        vars.put("heading", heading);
        vars.put("subtitle", subtitle);
        vars.put("intro", intro);
        vars.put("details", details(app));
        vars.put("proposals", app.getStatus() == AppointmentStatus.PROPOSED
                ? app.getProposals().stream().map(p -> capitalize(when(p.getDateTime()))).toList()
                : List.of());
        // La nota de una solicitud que vence sin respuesta la pone Cuquora, no el centro: el texto del correo ya lo explica
        vars.put("note", app.getWorkerMessage() == null || app.getWorkerMessage().isBlank()
                || app.getLastChange() == AppointmentChange.REQUEST_EXPIRED ? null : app.getWorkerMessage());
        vars.put("buttonUrl", siteUrl.isEmpty() || path == null ? null : siteUrl + path);
        // La página del enlace pide pulsar otra vez: los antivirus del correo abren los enlaces y no deben anular nada
        vars.put("confirmUrl", attendancePath == null ? null : siteUrl + attendancePath + "?respuesta=voy");
        vars.put("cancelUrl", attendancePath == null ? null : siteUrl + attendancePath + "?respuesta=no-puedo-ir");
        vars.put("buttonLabel", buttonLabel);
        // «Cómo llegar» solo a la clienta y con la cita confirmada (confirmación, cambio de hora y recordatorio)
        vars.put("directionsUrl", toClient && app.getStatus() == AppointmentStatus.CONFIRMED ? app.getCenter().getDirectionsUrl() : null);
        vars.put("calendarUrl", calendar ? CalendarInvites.googleCalendarUrl(app, siteUrl) : null);
        vars.put("calendarMoved", calendarNote == CalendarNote.MOVED);
        try {
            String html = templateEngine.process("email/appointment", new Context(ES, vars));
            List<EmailMessage.Attachment> attachments = calendar
                    ? List.of(new EmailMessage.Attachment(CalendarInvites.fileName(app), CalendarInvites.CONTENT_TYPE,
                            CalendarInvites.ics(app, siteUrl, clock.instant()).getBytes(StandardCharsets.UTF_8)))
                    : List.of();
            gateway.send(new EmailMessage(to, replyTo, replyTo == null ? null : replyToName, subject + " - Cuquora", html, attachments));
            log.info("Correo de cita enviado a {}: {}", to, subject);
            return true;
        } catch (Exception e) {
            // Un correo que falla no debe afectar a la cita
            log.error("Fallo al enviar el correo de cita '{}' a {}", subject, to, e);
            return false;
        }
    }

    private static List<String[]> details(Appointment app) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"Tratamiento", app.getTreatment().getName() + " (" + app.getDurationMinutes() + " min)"});
        rows.add(new String[]{"Centro", app.getCenter().getName()});
        if (app.getCenter().getAddress() != null && !app.getCenter().getAddress().isBlank()) {
            rows.add(new String[]{"Dirección", app.getCenter().getAddress()});
        }
        rows.add(new String[]{app.getStatus() == AppointmentStatus.PROPOSED ? "Hora que pediste" : "Fecha", capitalize(when(app.getDateTime()))});
        if (app.getWorker() != null) {
            rows.add(new String[]{"Profesional", app.getWorker().getName()});
        }
        if (app.getClient() != null) {
            rows.add(new String[]{"Cliente", app.getClient().getName()});
        }
        return rows;
    }

    /** « (antes era el martes 8 de diciembre a las 11:00)» si la cita ha cambiado de hora. */
    private static String before(Appointment app) {
        return app.getPreviousDateTime() != null ? " (antes era el " + when(app.getPreviousDateTime()) + ")" : "";
    }

    private static String clientName(Appointment app) {
        return app.getClient() != null ? app.getClient().getName() : "Un cliente";
    }

    private static String when(LocalDateTime dateTime) {
        return dateTime.format(DATE) + " a las " + dateTime.format(TIME);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static boolean hasRealEmail(String email) {
        return email != null && !email.isBlank() && !email.toLowerCase(Locale.ROOT).endsWith(User.PLACEHOLDER_EMAIL_DOMAIN);
    }

    /**
     * Tope de correos a clientes por centro y día (recordatorios incluidos). El plan gratis de Brevo da 300 al día para
     * toda la web: un centro que se pase (por un error o a propósito) no puede dejar sin avisos a los demás.
     */
    static final class DailyQuota {
        private final int max;
        private final Map<Long, int[]> used = new HashMap<>();
        private LocalDate day;

        DailyQuota(int max) {
            this.max = max;
        }

        int max() {
            return max;
        }

        synchronized boolean tryUse(Long centerId, LocalDate today) {
            if (!today.equals(day)) {
                used.clear();
                day = today;
            }
            int[] count = used.computeIfAbsent(centerId, id -> new int[1]);
            if (count[0] >= max) {
                return false;
            }
            count[0]++;
            return true;
        }
    }
}
