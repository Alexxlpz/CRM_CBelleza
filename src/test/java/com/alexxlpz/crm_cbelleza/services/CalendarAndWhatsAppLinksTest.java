package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** «Añadir al calendario» (.ics y enlace de Google Calendar) y «WhatsApp» con el saludo escrito, sin base de datos. */
class CalendarAndWhatsAppLinksTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    /** Las 10:00 en el centro (los mensajes de WhatsApp van con la hora del centro). */
    private static final LocalDateTime NOW_HERE = TODAY.atTime(10, 0);

    private static Appointment appointment(AppointmentStatus status, LocalDateTime when) {
        Center center = Center.builder().name("Centro Histórico").address("Calle Mayor 45, Madrid")
                .timeZone("Europe/Madrid").phone("+34 910 111 222").build();
        Treatment treatment = Treatment.builder().name("Manicura rusa").duration(50).price(32.0).build();
        // Con cuenta (contraseña): puede entrar en «Mis citas»
        User sofia = User.builder().name("Sofía Martínez").phone("612 345 678").password("hash").role(Role.CLIENT).build();
        User carlos = User.builder().name("Carlos Mendoza").role(Role.WORKER).build();
        return Appointment.builder().id(42L).center(center).treatment(treatment).client(sofia).worker(carlos)
                .status(status).dateTime(when).durationMinutes(50).build();
    }

    /* ---------- WhatsApp ---------- */

    @Test
    void whatsAppLinkHasTheCountryCodeAndTheTextEncoded() {
        assertEquals("https://wa.me/34612345678?text=Hola%2C%20Sof%C3%ADa.",
                PhoneNumbers.whatsAppHref("612 345 678", "34", "Hola, Sofía."));
        // Un número que ya trae su prefijo lo conserva aunque el centro sea de otro país
        assertEquals("https://wa.me/351912345678", PhoneNumbers.whatsAppHref("+351 912 345 678", "34", null));
    }

    @Test
    void noWhatsAppLinkWithoutAValidNumber() {
        assertNull(PhoneNumbers.whatsAppHref(null, "34", "Hola"));
        assertNull(PhoneNumbers.whatsAppHref("  ", "34", "Hola"));
        assertNull(PhoneNumbers.whatsAppHref("123", "34", "Hola"));
    }

    private static String message(AppointmentStatus status, LocalDateTime when) {
        return WhatsAppLinks.messageFor(appointment(status, when), "Sofía Martínez", NOW_HERE);
    }

    @Test
    void theMessageSaysWhyTheCenterWrites() {
        assertEquals("Hola, Sofía. Te esperamos mañana a las 11:00 en Centro Histórico para tu Manicura rusa.",
                message(AppointmentStatus.CONFIRMED, TODAY.plusDays(1).atTime(11, 0)));
        assertEquals("Hola, Sofía. Te esperamos hoy a las 17:30 en Centro Histórico para tu Manicura rusa.",
                message(AppointmentStatus.CONFIRMED, TODAY.atTime(17, 30)));
        assertEquals("Hola, Sofía. En Centro Histórico hemos recibido tu solicitud de Manicura rusa para el miércoles 9 de diciembre a las 14:00.",
                message(AppointmentStatus.PENDING, TODAY.plusDays(2).atTime(14, 0)));
        assertEquals("Hola, Sofía. En Centro Histórico no podemos atenderte a la hora que pediste. ¿Buscamos otra?",
                message(AppointmentStatus.REJECTED, TODAY.plusDays(2).atTime(14, 0)));
        // Ya empezada o completada: no se le habla de esa cita como si estuviera por venir
        assertEquals("Hola, Sofía. Te escribimos de Centro Histórico.", message(AppointmentStatus.CONFIRMED, TODAY.atTime(9, 30)));
        assertEquals("Hola, Sofía. Te escribimos de Centro Histórico.", message(AppointmentStatus.COMPLETED, TODAY.atTime(9, 30)));
    }

    @Test
    void movedOrCancelledByTheCenterSaysWhatHappened() {
        Appointment moved = appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 10, 12, 30));
        moved.setPreviousDateTime(LocalDateTime.of(2026, 12, 8, 11, 0));
        moved.recordChange(com.alexxlpz.crm_cbelleza.entities.AppointmentChange.RESCHEDULED, NOW_HERE);
        assertEquals("Hola, Sofía. Tu cita de Manicura rusa en Centro Histórico pasa al jueves 10 de diciembre a las 12:30. ¿Te viene bien?",
                WhatsAppLinks.messageFor(moved, "Sofía Martínez", NOW_HERE));

        Appointment cancelled = appointment(AppointmentStatus.CANCELLED, LocalDateTime.of(2026, 12, 8, 11, 0));
        cancelled.recordChange(com.alexxlpz.crm_cbelleza.entities.AppointmentChange.CANCELLED_BY_CENTER, NOW_HERE);
        assertEquals("Hola, Sofía. Sentimos tener que anular tu cita de mañana en Centro Histórico. ¿Buscamos otra hora?",
                WhatsAppLinks.messageFor(cancelled, "Sofía Martínez", NOW_HERE));
        // La anuló ella: el centro no tiene nada que sentir, solo el saludo
        cancelled.recordChange(com.alexxlpz.crm_cbelleza.entities.AppointmentChange.CANCELLED_BY_CLIENT, NOW_HERE);
        assertEquals("Hola, Sofía. Te escribimos de Centro Histórico.", WhatsAppLinks.messageFor(cancelled, "Sofía Martínez", NOW_HERE));
    }

    @Test
    void fromTheClientFileItTalksAboutHerNextAppointment() {
        Appointment next = appointment(AppointmentStatus.CONFIRMED, TODAY.plusDays(1).atTime(11, 0));
        assertEquals("https://wa.me/34612345678?text=Hola%2C%20Sof%C3%ADa.%20Te%20escribimos%20de%20Centro%20Hist%C3%B3rico.",
                WhatsAppLinks.forClient("Sofía Martínez", "612 345 678", next.getCenter(), null, NOW_HERE));
        assertTrue(WhatsAppLinks.forClient("Sofía Martínez", "612 345 678", next.getCenter(), next, NOW_HERE)
                .contains("Te%20esperamos%20ma%C3%B1ana"));
    }

    @Test
    void anAppointmentWithoutAccountUsesTheGuestPhone() {
        Appointment app = appointment(AppointmentStatus.CONFIRMED, TODAY.plusDays(1).atTime(11, 0));
        app.setClient(null);
        app.setGuestName("Marta Ruiz");
        app.setGuestPhone("699 888 777");
        String url = WhatsAppLinks.forAppointment(app, NOW_HERE);
        assertTrue(url.startsWith("https://wa.me/34699888777?text=Hola%2C%20Marta."), url);
    }

    /* ---------- Calendario ---------- */

    @Test
    void googleCalendarLinkUsesTheCenterTime() {
        String url = CalendarInvites.googleCalendarUrl(appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0)),
                "https://cuquora.com");
        assertTrue(url.startsWith("https://calendar.google.com/calendar/render?action=TEMPLATE&text=Manicura%20rusa%20en%20Centro%20Hist%C3%B3rico"), url);
        assertTrue(url.contains("&dates=20261208T110000/20261208T115000&ctz=Europe%2FMadrid"), url);
        assertTrue(url.contains("cuquora.com%2Fclient%2Fappointments"), url);
    }

    @Test
    void icsHasTheAppointmentInUtc() {
        String winter = CalendarInvites.ics(appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0)), "https://cuquora.com", NOW);
        assertTrue(winter.contains("\r\nDTSTART:20261208T100000Z\r\nDTEND:20261208T105000Z\r\n"), winter);
        assertTrue(winter.contains("\r\nUID:cita-42@cuquora.com\r\n"), winter);
        assertTrue(winter.contains("\r\nDTSTAMP:20261207T100000Z\r\n"), winter);
        assertTrue(winter.startsWith("BEGIN:VCALENDAR\r\n") && winter.endsWith("END:VCALENDAR\r\n"), winter);
        // En verano Madrid va dos horas por delante de UTC
        String summer = CalendarInvites.ics(appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2027, 7, 8, 11, 0)), "", NOW);
        assertTrue(summer.contains("\r\nDTSTART:20270708T090000Z\r\n"), summer);
    }

    @Test
    void icsTextIsEscapedAndFoldedWithoutBreakingLetters() {
        Appointment app = appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0));
        app.getTreatment().setName("Uñas; diseño, francesa y ñandú ".repeat(4).strip());
        String ics = CalendarInvites.ics(app, "https://cuquora.com", NOW);

        assertTrue(ics.contains("Uñas\\; diseño\\, francesa"), ics);
        assertTrue(ics.contains("LOCATION:Centro Histórico\\, Calle Mayor 45\\, Madrid\r\n"), ics);
        assertTrue(ics.contains("Te atiende Carlos Mendoza.\\nPara cambiarla"), ics);
        for (String line : ics.split("\r\n")) {
            assertTrue(line.getBytes(StandardCharsets.UTF_8).length <= 75, line);
            assertTrue(!line.contains("\n") && !line.contains("�"), line);
        }
        // Al unir las líneas partidas sale el texto entero
        assertTrue(ics.replace("\r\n ", "").contains("SUMMARY:" + CalendarInvites.escape(CalendarInvites.title(app)) + "\r\n"));
    }

    @Test
    void sequenceGrowsWhenTheAppointmentChanges() {
        Appointment app = appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0));
        String before = CalendarInvites.ics(app, "", NOW);
        app.recordChange(com.alexxlpz.crm_cbelleza.entities.AppointmentChange.RESCHEDULED, LocalDateTime.of(2026, 12, 7, 9, 0));
        String after = CalendarInvites.ics(app, "", NOW);
        assertTrue(before.contains("\r\nSEQUENCE:0\r\n"), before);
        assertTrue(after.matches("(?s).*\r\nSEQUENCE:[1-9][0-9]*\r\n.*"), after);
    }

    @Test
    void theEventAlwaysGivesTheCenterPhone() {
        Appointment app = appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0));
        assertEquals("Te atiende Carlos Mendoza.\nPara cambiarla o anularla: https://cuquora.com/client/appointments o llama al +34 910 111 222",
                CalendarInvites.details(app, "https://cuquora.com"));
        // Dada de alta por el centro, sin cuenta: no puede entrar en «Mis citas», solo llamar
        app.getClient().setPassword(null);
        assertEquals("Te atiende Carlos Mendoza.\nPara cambiarla o anularla, llama al centro: +34 910 111 222",
                CalendarInvites.details(app, "https://cuquora.com"));
    }

    @Test
    void fileNameSaysTheDay() {
        assertEquals("cita-8-dic.ics", CalendarInvites.fileName(appointment(AppointmentStatus.CONFIRMED, LocalDateTime.of(2026, 12, 8, 11, 0))));
    }
}
