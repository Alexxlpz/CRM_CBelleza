package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.Center;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

/**
 * «Añadir al calendario» de la clienta, sin conectar ninguna cuenta: un enlace que abre Google Calendar con el evento
 * ya rellenado. (Quien conecta Google Calendar en su perfil no lo necesita: sus citas se añaden solas.)
 */
public final class CalendarInvites {

    /** Hora local, sin zona: Google la lee en la zona que va en {@code ctz}, la del centro. */
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    private CalendarInvites() {
    }

    /** «Manicura rusa en Centro Histórico». */
    public static String title(Appointment app) {
        String treatment = app.getTreatment() != null ? app.getTreatment().getName() : "Cita";
        Center center = app.getCenter();
        return center != null ? treatment + " en " + center.getName() : treatment;
    }

    /** El nombre y la dirección del centro, para que el calendario ofrezca la ruta. */
    public static String location(Appointment app) {
        Center center = app.getCenter();
        if (center == null) return "";
        return center.getAddress() == null || center.getAddress().isBlank()
                ? center.getName() : center.getName() + ", " + center.getAddress();
    }

    /** Quién atiende y dónde cambiarla; {@code siteUrl} vacío = sin enlace. */
    public static String details(Appointment app, String siteUrl) {
        StringBuilder text = new StringBuilder();
        if (app.getWorker() != null) {
            text.append("Te atiende ").append(app.getWorker().getName()).append(".\n");
        }
        if (siteUrl != null && !siteUrl.isBlank()) {
            text.append("Para cambiarla o anularla: ").append(siteUrl).append("/client/appointments");
        } else if (app.getCenter() != null && app.getCenter().getPhone() != null) {
            text.append("Para cambiarla, llama al centro: ").append(app.getCenter().getPhone());
        }
        return text.toString().strip();
    }

    /** Enlace que abre Google Calendar con el evento listo para guardar (no hace falta iniciar sesión en Cuquora). */
    public static String googleCalendarUrl(Appointment app, String siteUrl) {
        String timeZone = app.getCenter() != null ? app.getCenter().getTimeZone() : null;
        return "https://calendar.google.com/calendar/render?action=TEMPLATE"
                + "&text=" + encode(title(app))
                + "&dates=" + app.getDateTime().format(LOCAL) + "/" + app.getEndDateTime().format(LOCAL)
                + (timeZone != null ? "&ctz=" + encode(timeZone) : "")
                + "&location=" + encode(location(app))
                + "&details=" + encode(details(app, siteUrl));
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
