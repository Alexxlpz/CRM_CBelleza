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
import java.util.HashMap;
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
                toClient(app, "Solicitud enviada: " + treatment, "Hemos enviado tu solicitud",
                        center + " revisará tu solicitud y te avisaremos en cuanto la confirme o te proponga otra hora.");
                toCenter(app, "Nueva solicitud de cita: " + treatment + " (" + when + ")", "Nueva solicitud de cita",
                        clientName(app) + " ha pedido cita. Acéptala, recházala o propón otra hora desde la agenda.");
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
                    "Ver o anular mi cita", CalendarNote.NONE, true);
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
        return toClient(app, subject, heading, intro, buttonLabel, calendarNote, false);
    }

    /**
     * {@code withAttendance}: el correo lleva «Confirmo» y «No puedo ir» (recordatorio). Su huella se guarda solo si el
     * correo sale: la agenda dice «Recordatorio enviado: aún no ha contestado» únicamente de los que han llegado.
     */
    private boolean toClient(Appointment app, String subject, String heading, String intro, String buttonLabel,
                             CalendarNote calendarNote, boolean withAttendance) {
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
        String path = client.hasAccount() ? "/client/appointments" : null;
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
        vars.put("note", app.getWorkerMessage() == null || app.getWorkerMessage().isBlank() ? null : app.getWorkerMessage());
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
