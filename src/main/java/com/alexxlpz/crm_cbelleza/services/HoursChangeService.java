package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours.SpecialDay;
import com.alexxlpz.crm_cbelleza.forms.SpecialDayForm;
import com.alexxlpz.crm_cbelleza.exceptions.OutsideHoursException;
import com.alexxlpz.crm_cbelleza.exceptions.SpecialOverlapException;
import com.alexxlpz.crm_cbelleza.forms.OpeningHoursForm;
import com.alexxlpz.crm_cbelleza.services.BookingService.HoursImpact;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cambiar el horario del centro o de un profesional sin dejar citas colgadas. Si el horario nuevo deja fuera citas
 * por venir, no se guarda y se avisa con la lista ({@link OutsideHoursException}); con {@code confirmed} se guarda,
 * se rechazan las solicitudes que quedan fuera (el cliente recibe el aviso), se quitan de las propuestas las horas
 * que quedan fuera y las confirmadas siguen en la agenda para que el centro las mueva o llame.
 */
@Service
@Transactional
public class HoursChangeService {

    static final String CLIENT_MESSAGE = "El centro ha cambiado su horario y ya no atiende a esa hora. Pide otra hora, por favor.";

    private final OpeningHoursService openingHours;
    private final WorkerHoursService workerHours;
    private final BookingService booking;

    public HoursChangeService(OpeningHoursService openingHours, WorkerHoursService workerHours, BookingService booking) {
        this.openingHours = openingHours;
        this.workerHours = workerHours;
        this.booking = booking;
    }

    /** Horario de todo el centro («Ajustes» > Horario). */
    public void changeCenterHours(Long centerId, OpeningHoursForm form, boolean confirmed) {
        OpeningHours hours = openingHours.proposedWeekly(centerId, form);
        checkImpact(booking.hoursImpact(centerId, null, hours), confirmed);
        openingHours.save(centerId, hours);
        booking.releaseForHours(centerId, null, hours, CLIENT_MESSAGE);
    }

    /**
     * Un día que ya tenía horario especial, para la ventana de «Aceptar»: qué tenía, con qué se queda y si había un
     * rango de por medio (entonces se queda el más restrictivo; si no, el nuevo).
     */
    public record SpecialOverlapLine(String date, String beforeLabel, String before, String afterLabel, String after,
                                     boolean rangeInvolved) implements Serializable {
    }

    /**
     * Días con horario especial («Ajustes» > Horario): Nochebuena de 9 a 14, Navidad cerrado... Si alguno de esos días
     * ya tenía horario especial, día suelto sobre día suelto se queda el nuevo y, con un rango de por medio, el más
     * restrictivo ({@link SpecialDay#mostRestrictive}); hasta que el dueño lo acepte ({@code overlapAccepted}) no se
     * guarda nada y se lanza {@link SpecialOverlapException} con la lista.
     */
    public List<SpecialDay> addSpecialDays(Long centerId, SpecialDayForm form, boolean confirmed) {
        OpeningHours current = openingHours.forCenter(centerId);
        List<SpecialDay> days = new ArrayList<>();
        List<SpecialOverlapLine> overlaps = new ArrayList<>();
        for (SpecialDay added : openingHours.parseSpecialDays(centerId, form)) {
            SpecialDay existing = current.specialDay(added.date()).orElse(null);
            if (existing == null) {
                days.add(added);
                continue;
            }
            boolean range = existing.fromRange() || added.fromRange();
            SpecialDay kept = range ? SpecialDay.mostRestrictive(existing, added) : added;
            days.add(kept);
            String date = FriendlyDates.longDate(added.date());
            overlaps.add(new SpecialOverlapLine(Character.toUpperCase(date.charAt(0)) + date.substring(1),
                    existing.label(), existing.hoursText(), kept.label(), kept.hoursText(), range));
        }
        if (!overlaps.isEmpty() && !form.overlapAcceptedFlag()) {
            throw new SpecialOverlapException(overlaps);
        }
        OpeningHours hours = openingHours.withSpecialDays(centerId, days);
        // Solo cuentan las citas de esos días: una que ya estaba fuera de horario otro día no cambia
        Set<LocalDate> dates = days.stream().map(SpecialDay::date).collect(Collectors.toSet());
        checkImpact(booking.hoursImpact(centerId, null, hours, dates::contains), confirmed);
        openingHours.saveSpecialDays(centerId, days);
        booking.releaseForHours(centerId, null, hours, CLIENT_MESSAGE, dates::contains);
        return days;
    }

    /** Quita un día especial: esa fecha vuelve al horario semanal (si así quedan citas fuera, avisa igual). */
    public void removeSpecialDay(Long centerId, LocalDate date, boolean confirmed) {
        OpeningHours hours = openingHours.withoutSpecialDay(centerId, date);
        checkImpact(booking.hoursImpact(centerId, null, hours, date::equals), confirmed);
        openingHours.removeSpecialDay(centerId, date);
        booking.releaseForHours(centerId, null, hours, CLIENT_MESSAGE, date::equals);
    }

    /** Horario de un profesional («Ajustes» > Equipo > Horario); sin horario propio vuelve al del centro. */
    public void changeWorkerHours(Long centerId, Long workerId, boolean custom, OpeningHoursForm form, boolean confirmed) {
        OpeningHours hours = workerHours.proposed(centerId, workerId, custom, form);
        checkImpact(booking.hoursImpact(centerId, workerId, hours), confirmed);
        workerHours.replace(centerId, workerId, custom, form);
        booking.releaseForHours(centerId, workerId, hours, CLIENT_MESSAGE);
    }

    private static void checkImpact(HoursImpact impact, boolean confirmed) {
        if (!confirmed && !impact.isEmpty()) {
            throw new OutsideHoursException(impact.lines());
        }
    }
}
