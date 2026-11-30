package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.exceptions.OutsideHoursException;
import com.alexxlpz.crm_cbelleza.forms.OpeningHoursForm;
import com.alexxlpz.crm_cbelleza.services.BookingService.HoursImpact;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
        OpeningHours hours = openingHours.parse(form);
        checkImpact(booking.hoursImpact(centerId, null, hours), confirmed);
        openingHours.save(centerId, hours);
        booking.releaseForHours(centerId, null, hours, CLIENT_MESSAGE);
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
