package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * «Añadir al calendario» de la clienta, sin conectar ninguna cuenta: un enlace que abre Google Calendar con el evento
 * ya rellenado y un archivo .ics (iCalendar) para Apple, Outlook y los demás, que se descarga en «Mis citas» y va
 * adjunto a los correos de cita confirmada o cambiada. (Quien conecta Google Calendar en su perfil no lo necesita:
 * sus citas se añaden solas.)
 */
public final class CalendarInvites {

    /** Tipo del adjunto y de la descarga: METHOD:PUBLISH es un evento para guardar, no una invitación que responder. */
    public static final String CONTENT_TYPE = "text/calendar; charset=UTF-8; method=PUBLISH";

    /** Hora local, sin zona: Google la lee en la zona que va en {@code ctz}, la del centro. */
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    /** En el .ics las horas van en UTC («Z»): así no hace falta describir la zona del centro (VTIMEZONE). */
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter FILE_DAY = DateTimeFormatter.ofPattern("d-MMM", Locale.forLanguageTag("es"));
    /** Aviso del calendario antes de la cita (el correo de recordatorio ya sale el día antes). */
    static final String ALARM_BEFORE = "-PT1H";

    private CalendarInvites() {
    }

    /** El .ics de una cita listo para descargar o adjuntar. */
    public record CalendarFile(String fileName, String content) {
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

    /**
     * Quién atiende y cómo cambiarla. El teléfono del centro va siempre; el enlace a «Mis citas», solo si la clienta
     * tiene cuenta (la que dio de alta el centro no puede entrar) y hay {@code siteUrl}.
     */
    public static String details(Appointment app, String siteUrl) {
        return details(app, siteUrl, canSignIn(app));
    }

    private static String details(Appointment app, String siteUrl, boolean canSignIn) {
        StringBuilder text = new StringBuilder();
        if (app.getWorker() != null) {
            text.append("Te atiende ").append(app.getWorker().getName()).append(".\n");
        }
        String phone = app.getCenter() != null && app.getCenter().getPhone() != null && !app.getCenter().getPhone().isBlank()
                ? app.getCenter().getPhone() : null;
        if (canSignIn && siteUrl != null && !siteUrl.isBlank()) {
            text.append("Para cambiarla o anularla: ").append(siteUrl).append("/client/appointments");
            if (phone != null) {
                text.append(" o llama al ").append(phone);
            }
        } else if (phone != null) {
            text.append("Para cambiarla o anularla, llama al centro: ").append(phone);
        }
        return text.toString().strip();
    }

    /**
     * «Añadir al calendario» de cada cita que la clienta tiene que guardar ella (id → enlace de Google Calendar): las
     * confirmadas, salvo las que ya están en su Google Calendar conectado. Si lo tiene conectado pero la copia no se ha
     * hecho (falló o aún no ha llegado), la cita sigue ofreciendo el enlace. Son las citas de la clienta que ha entrado:
     * tiene cuenta, y el evento lleva el enlace a «Mis citas» (además, la vista no puede cargar su usuario).
     */
    public static Map<Long, String> googleCalendarUrls(Collection<Appointment> appointments, boolean connected, String siteUrl) {
        Map<Long, String> urls = new LinkedHashMap<>();
        for (Appointment app : appointments) {
            if (app.getStatus() != AppointmentStatus.CONFIRMED) continue;
            if (connected && app.getClientGoogleEventId() != null) continue;
            urls.put(app.getId(), googleCalendarUrl(app, siteUrl, true));
        }
        return urls;
    }

    /** Enlace que abre Google Calendar con el evento listo para guardar (no hace falta iniciar sesión en Cuquora). */
    public static String googleCalendarUrl(Appointment app, String siteUrl) {
        return googleCalendarUrl(app, siteUrl, canSignIn(app));
    }

    private static String googleCalendarUrl(Appointment app, String siteUrl, boolean canSignIn) {
        String timeZone = app.getCenter() != null ? app.getCenter().getTimeZone() : null;
        return "https://calendar.google.com/calendar/render?action=TEMPLATE"
                + "&text=" + encode(title(app))
                + "&dates=" + app.getDateTime().format(LOCAL) + "/" + app.getEndDateTime().format(LOCAL)
                + (timeZone != null ? "&ctz=" + encode(timeZone) : "")
                + "&location=" + encode(location(app))
                + "&details=" + encode(details(app, siteUrl, canSignIn));
    }

    /**
     * La cita como archivo iCalendar (RFC 5545). El UID es siempre el mismo para la cita y SEQUENCE crece con cada
     * cambio: si la clienta vuelve a abrir el archivo tras un cambio de hora, su calendario actualiza el evento en
     * vez de duplicarlo. {@code now} es el sello de cuándo se generó (DTSTAMP).
     */
    public static String ics(Appointment app, String siteUrl, Instant now) {
        ZoneId zone = zoneOf(app.getCenter());
        StringBuilder ics = new StringBuilder();
        line(ics, "BEGIN:VCALENDAR");
        line(ics, "VERSION:2.0");
        line(ics, "PRODID:-//Cuquora//Citas//ES");
        line(ics, "CALSCALE:GREGORIAN");
        line(ics, "METHOD:PUBLISH");
        line(ics, "BEGIN:VEVENT");
        line(ics, "UID:cita-" + app.getId() + "@cuquora.com");
        line(ics, "SEQUENCE:" + sequence(app.getLastChangeAt()));
        line(ics, "DTSTAMP:" + UTC.format(now));
        line(ics, "DTSTART:" + UTC.format(app.getDateTime().atZone(zone).toInstant()));
        line(ics, "DTEND:" + UTC.format(app.getEndDateTime().atZone(zone).toInstant()));
        line(ics, "SUMMARY:" + escape(title(app)));
        if (!location(app).isEmpty()) {
            line(ics, "LOCATION:" + escape(location(app)));
        }
        if (!details(app, siteUrl).isEmpty()) {
            line(ics, "DESCRIPTION:" + escape(details(app, siteUrl)));
        }
        if (canSignIn(app) && siteUrl != null && !siteUrl.isBlank()) {
            line(ics, "URL:" + siteUrl + "/client/appointments");
        }
        line(ics, "STATUS:CONFIRMED");
        line(ics, "TRANSP:OPAQUE");
        line(ics, "BEGIN:VALARM");
        line(ics, "ACTION:DISPLAY");
        line(ics, "TRIGGER:" + ALARM_BEFORE);
        line(ics, "DESCRIPTION:" + escape(title(app)));
        line(ics, "END:VALARM");
        line(ics, "END:VEVENT");
        line(ics, "END:VCALENDAR");
        return ics.toString();
    }

    /** «cita-8-dic.ics»: se reconoce en Descargas y en la lista de adjuntos. */
    public static String fileName(Appointment app) {
        return "cita-" + app.getDateTime().format(FILE_DAY).replace(".", "") + ".ics";
    }

    /** La clienta puede entrar en «Mis citas»: la que dio de alta el centro, sin contraseña ni Google, no. */
    private static boolean canSignIn(Appointment app) {
        return app.getClient() != null && app.getClient().hasAccount();
    }

    private static ZoneId zoneOf(Center center) {
        String zone = center != null && center.getTimeZone() != null ? center.getTimeZone() : CenterTimeZones.DEFAULT;
        return ZoneId.of(zone);
    }

    /** Minutos desde 1970 del último cambio: crece con cada cambio y cabe en el entero que pide SEQUENCE. */
    private static long sequence(LocalDateTime lastChangeAt) {
        return lastChangeAt == null ? 0 : lastChangeAt.toEpochSecond(ZoneOffset.UTC) / 60;
    }

    /** Texto de una propiedad: la barra, el punto y coma, la coma y los saltos de línea van escapados. */
    static String escape(String text) {
        return text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
                .replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n");
    }

    /**
     * Añade una línea terminada en CRLF y partida cada 75 bytes (las siguientes empiezan con un espacio), sin cortar
     * nunca una letra de varios bytes como la «ñ».
     */
    private static void line(StringBuilder ics, String text) {
        int bytes = 0;
        int limit = 75;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            int size = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > limit) {
                ics.append("\r\n ");
                bytes = 0;
                limit = 74;
            }
            ics.appendCodePoint(codePoint);
            bytes += size;
            i += Character.charCount(codePoint);
        }
        ics.append("\r\n");
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
