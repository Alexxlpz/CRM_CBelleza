package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;

import java.time.LocalDate;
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

    /** Desde la ficha: solo el saludo, sin hablar de ninguna cita. */
    public static String forClient(String clientName, String phone, Center center) {
        return PhoneNumbers.whatsAppHref(phone, country(center), greeting(clientName, center) + ".");
    }

    /**
     * Desde una cita (agenda, «Hoy», «Por aprobar»): el saludo y de qué cita se trata. {@code today} es el día de hoy
     * en la hora del centro, para decir «de hoy» o «de mañana» en vez de la fecha.
     */
    public static String forAppointment(Appointment app, LocalDate today) {
        String phone = app.getClient() != null && !isBlank(app.getClient().getPhone()) ? app.getClient().getPhone() : app.getGuestPhone();
        String name = app.getClient() != null ? app.getClient().getName() : app.getGuestName();
        return PhoneNumbers.whatsAppHref(phone, country(app.getCenter()), messageFor(app, name, today));
    }

    /**
     * «Hola, Sofía. Te escribimos de Centro Histórico por tu cita de Manicura rusa de mañana a las 11:00.» Una solicitud
     * sin contestar dice «por tu solicitud de … para mañana a las 11:00»; una cita anulada o rechazada, solo el saludo.
     */
    static String messageFor(Appointment app, String clientName, LocalDate today) {
        String greeting = greeting(clientName, app.getCenter());
        if (app.getTreatment() == null || app.getDateTime() == null
                || app.getStatus() == AppointmentStatus.CANCELLED || app.getStatus() == AppointmentStatus.REJECTED) {
            return greeting + ".";
        }
        boolean request = app.getStatus() == AppointmentStatus.PENDING || app.getStatus() == AppointmentStatus.PROPOSED;
        LocalDate day = app.getDateTime().toLocalDate();
        String time = " a las " + app.getDateTime().format(TIME);
        String when;
        if (day.equals(today)) {
            when = (request ? "para hoy" : "de hoy") + time;
        } else if (day.equals(today.plusDays(1))) {
            when = (request ? "para mañana" : "de mañana") + time;
        } else {
            when = (request ? "para el " : "del ") + day.format(DAY) + time;
        }
        return greeting + (request ? " por tu solicitud de " : " por tu cita de ") + app.getTreatment().getName() + " " + when + ".";
    }

    /** «Hola, Sofía. Te escribimos de Centro Histórico» (solo el nombre de pila, como se escribe por WhatsApp). */
    private static String greeting(String clientName, Center center) {
        String firstName = isBlank(clientName) ? "" : clientName.trim().split("\\s+")[0];
        String hello = firstName.isEmpty() ? "Hola" : "Hola, " + firstName;
        return hello + ". Te escribimos de " + (center != null ? center.getName() : "tu centro");
    }

    private static String country(Center center) {
        return PhoneNumbers.countryForTimeZone(center != null ? center.getTimeZone() : null);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
