package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Enlaces «Escribir por WhatsApp» del equipo: abren el chat de la clienta con un saludo ya escrito, que la trabajadora
 * completa y envía desde su propio WhatsApp. No hay API ni bot de por medio, así que no cuesta nada ni necesita
 * permisos: es lo mismo que buscar el número a mano, pero sin copiarlo.
 */
public final class WhatsAppLinks {

    private static final Locale ES = Locale.forLanguageTag("es");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private WhatsAppLinks() {
    }

    /**
     * Desde la ficha: el mensaje de su próxima cita en el centro ({@code next}, puede ser nula) y, si no tiene ninguna,
     * solo el saludo. {@code now} es la hora del centro.
     */
    public static String forClient(String clientName, String phone, Center center, Appointment next, LocalDateTime now) {
        // El centro es el de la ficha: el de la cita puede estar sin cargar
        String text = next != null ? messageFor(next, clientName, center, now) : greeting(clientName, center);
        return PhoneNumbers.whatsAppHref(phone, country(center), text);
    }

    /** Desde una cita (agenda, «Hoy», «Por aprobar»): un mensaje que dice para qué se le escribe. */
    public static String forAppointment(Appointment app, LocalDateTime now) {
        String phone = app.getClient() != null && !isBlank(app.getClient().getPhone()) ? app.getClient().getPhone() : app.getGuestPhone();
        String name = app.getClient() != null ? app.getClient().getName() : app.getGuestName();
        return PhoneNumbers.whatsAppHref(phone, country(app.getCenter()), messageFor(app, name, app.getCenter(), now));
    }

    /**
     * Un texto por caso (aprobados por Alex el 7 dic 2026), con la fecha dicha como se dice («hoy», «mañana», «el jueves
     * 10 de diciembre») según {@code now}, la hora del centro:
     * <ul>
     *     <li>Confirmada: «Hola, Sofía. Te esperamos mañana a las 11:00 en Centro Histórico para tu Manicura rusa.»</li>
     *     <li>Movida por el centro: «… Tu cita de Manicura rusa en Centro Histórico pasa al jueves 10 de diciembre a las
     *     12:30. ¿Te viene bien?»</li>
     *     <li>Solicitud: «… En Centro Histórico hemos recibido tu solicitud de Manicura rusa para el miércoles 9 de diciembre
     *     a las 14:00.»</li>
     *     <li>Anulada por el centro: «… Sentimos tener que anular tu cita del jueves 10 de diciembre en Centro Histórico.
     *     ¿Buscamos otra hora?»</li>
     *     <li>Rechazada: «… En Centro Histórico no podemos atenderte a la hora que pediste. ¿Buscamos otra?»</li>
     *     <li>Lo demás (ya empezada, completada, anulada por ella): solo el saludo.</li>
     * </ul>
     */
    static String messageFor(Appointment app, String clientName, LocalDateTime now) {
        return messageFor(app, clientName, app.getCenter(), now);
    }

    private static String messageFor(Appointment app, String clientName, Center where, LocalDateTime now) {
        String hello = hello(clientName);
        String center = where != null ? where.getName() : "tu centro";
        String greeting = hello + " Te escribimos de " + center + ".";
        // El estado a la hora que nos dan, no a la del reloj del sistema (getStatus): así no depende de cuándo se llame
        AppointmentStatus status = app.statusAt(now);
        if (app.getTreatment() == null || app.getDateTime() == null || status == null || !app.getDateTime().isAfter(now)) {
            return greeting;
        }
        String treatment = app.getTreatment().getName();
        LocalDate day = app.getDateTime().toLocalDate();
        LocalDate today = now.toLocalDate();
        String time = " a las " + app.getDateTime().format(TIME);
        return switch (status) {
            case CONFIRMED -> app.getLastChange() == AppointmentChange.RESCHEDULED && app.getPreviousDateTime() != null
                    ? hello + " Tu cita de " + treatment + " en " + center + " pasa " + day(day, today, "a hoy", "a mañana", "al ")
                            + time + ". ¿Te viene bien?"
                    : hello + " Te esperamos " + day(day, today, "hoy", "mañana", "el ") + time + " en " + center
                            + " para tu " + treatment + ".";
            case PENDING, PROPOSED -> hello + " En " + center + " hemos recibido tu solicitud de " + treatment + " para "
                    + day(day, today, "hoy", "mañana", "el ") + time + ".";
            case CANCELLED -> app.getLastChange() == AppointmentChange.CANCELLED_BY_CENTER
                    ? hello + " Sentimos tener que anular tu cita " + day(day, today, "de hoy", "de mañana", "del ") + " en " + center
                            + ". ¿Buscamos otra hora?"
                    : greeting;
            case REJECTED -> hello + " En " + center + " no podemos atenderte a la hora que pediste. ¿Buscamos otra?";
            default -> greeting;
        };
    }

    /** «hoy», «mañana» o «el jueves 10 de diciembre», con las palabras que pida la frase. */
    private static String day(LocalDate day, LocalDate today, String todayWords, String tomorrowWords, String article) {
        if (day.equals(today)) return todayWords;
        if (day.equals(today.plusDays(1))) return tomorrowWords;
        return article + day.format(DAY);
    }

    /** «Hola, Sofía. Te escribimos de Centro Histórico.» */
    private static String greeting(String clientName, Center center) {
        return hello(clientName) + " Te escribimos de " + (center != null ? center.getName() : "tu centro") + ".";
    }

    /** «Hola, Sofía.» (solo el nombre de pila, como se escribe por WhatsApp). */
    private static String hello(String clientName) {
        String firstName = isBlank(clientName) ? "" : clientName.trim().split("\\s+")[0];
        return firstName.isEmpty() ? "Hola." : "Hola, " + firstName + ".";
    }

    private static String country(Center center) {
        return PhoneNumbers.countryForTimeZone(center != null ? center.getTimeZone() : null);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
