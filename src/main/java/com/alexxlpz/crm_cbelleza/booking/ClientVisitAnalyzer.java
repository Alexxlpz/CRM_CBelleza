package com.alexxlpz.crm_cbelleza.booking;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Detecta qué citas corresponden a la primera visita de un cliente al centro.
 * Trabaja en memoria sobre la lista de citas ya cargada (antes se lanzaba una consulta por cita).
 */
@Component
public class ClientVisitAnalyzer {

    private static final Set<AppointmentStatus> VISIT_STATUSES =
            Set.of(AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);

    /** Estados que cuentan como visita al centro (para «Cliente nuevo»). */
    public static Set<AppointmentStatus> visitStatuses() {
        return VISIT_STATUSES;
    }

    /** Devuelve, por id de cita, si el cliente no tenía ninguna visita anterior en el centro. */
    public Map<Long, Boolean> firstVisitFlags(Collection<Appointment> centerAppointments) {
        Map<String, LocalDateTime> firstVisitByClient = new HashMap<>();
        for (Appointment app : centerAppointments) {
            String key = clientKey(app);
            if (key != null && app.getDateTime() != null && VISIT_STATUSES.contains(app.getStatus())) {
                firstVisitByClient.merge(key, app.getDateTime(), ClientVisitAnalyzer::earliest);
            }
        }
        return flags(centerAppointments, firstVisitByClient);
    }

    /**
     * Igual, para unas pocas citas (las semanas que enseña la agenda) con la primera visita de cada cliente ya
     * calculada en la base de datos: por id de cliente y, para las citas sin cuenta, por teléfono.
     */
    public Map<Long, Boolean> firstVisitFlags(Collection<Appointment> appointments,
                                              Map<Long, LocalDateTime> firstVisitByClientId,
                                              Map<String, LocalDateTime> firstVisitByGuestPhone) {
        Map<String, LocalDateTime> firstVisitByClient = new HashMap<>();
        firstVisitByClientId.forEach((id, date) -> firstVisitByClient.merge("user_" + id, date, ClientVisitAnalyzer::earliest));
        firstVisitByGuestPhone.forEach((phone, date) -> {
            if (phone != null && !phone.isBlank()) {
                firstVisitByClient.merge("guest_" + phone.trim(), date, ClientVisitAnalyzer::earliest);
            }
        });
        return flags(appointments, firstVisitByClient);
    }

    private static Map<Long, Boolean> flags(Collection<Appointment> appointments, Map<String, LocalDateTime> firstVisitByClient) {
        Map<Long, Boolean> result = new HashMap<>();
        for (Appointment app : appointments) {
            String key = clientKey(app);
            LocalDateTime firstVisit = key == null ? null : firstVisitByClient.get(key);
            LocalDateTime when = app.getDateTime() != null ? app.getDateTime() : LocalDateTime.now();
            result.put(app.getId(), firstVisit == null || !firstVisit.isBefore(when));
        }
        return result;
    }

    private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? a : b;
    }

    private static String clientKey(Appointment app) {
        if (app.getClient() != null) {
            return "user_" + app.getClient().getId();
        }
        if (app.getGuestPhone() != null && !app.getGuestPhone().isBlank()) {
            return "guest_" + app.getGuestPhone().trim();
        }
        return null;
    }
}
