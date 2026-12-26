package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Plazo para contestar las solicitudes de un centro. Con «Automático» (lo normal) sale de lo que tarda de verdad su
 * equipo en contestar (aceptar, rechazar o proponer otra hora) las solicitudes de los últimos {@value #WINDOW_DAYS} días:
 * el tiempo en que contesta 9 de cada 10, con un {@code 25 %} de margen, en horas enteras entre {@value #MIN_HOURS} y
 * {@value #MAX_HOURS}. Mientras no haya {@value #MIN_ANSWERED} contestadas, {@value #DEFAULT_HOURS} h.
 * <p>
 * Las que vencieron sin respuesta cuentan con todo el plazo que tuvieron: si al equipo no le da tiempo, ese tiempo es el
 * que más tarda y el margen sube el plazo siguiente; si contesta rápido, baja. Las nuevas usan el plazo del momento en
 * que se piden; las que ya esperan mantienen el que se le dijo a la clienta.
 */
@Service
@RequiredArgsConstructor
public class ResponseTimeService {

    public static final int DEFAULT_HOURS = 12;
    // Un tratamiento largo puede tener a todo el equipo sin mirar el móvil un par de horas
    public static final int MIN_HOURS = 4;
    public static final int MAX_HOURS = 24;
    public static final int MIN_ANSWERED = 10;
    public static final int WINDOW_DAYS = 90;
    private static final double SHARE = 0.9;
    private static final double MARGIN = 1.25;

    private final AppointmentRepository appointments;
    private final Clock clock;

    /**
     * Plazo de un centro y de dónde sale. {@code answered}: solicitudes con respuesta (o vencidas) en los últimos
     * {@value #WINDOW_DAYS} días; {@code usualMinutes}: en cuánto contesta 9 de cada 10 (nulo sin bastantes datos);
     * {@code automaticHours}: el plazo que daría «Automático», aunque el dueño haya elegido otro a mano.
     */
    public record ResponseTimes(int hours, boolean automatic, int answered, Integer usualMinutes, int automaticHours) {
        public boolean enoughData() {
            return usualMinutes != null;
        }

        /** «3 h», «45 min» o «1 h 30 min», redondeado hacia arriba: «en menos de…» no debe quedarse corto. */
        public String usualText() {
            return usualMinutes == null ? "" : durationText(usualMinutes);
        }
    }

    /** Plazo para una solicitud que se pide ahora. Solo consulta la base de datos si el centro lo tiene en automático. */
    @Transactional(readOnly = true)
    public int hoursFor(Center center) {
        return center.isRequestResponseAuto() ? forCenter(center).hours() : center.getRequestResponseHours();
    }

    /** El plazo y los tiempos del equipo, para enseñarlos en Ajustes → Reservas. */
    @Transactional(readOnly = true)
    public ResponseTimes forCenter(Center center) {
        List<Integer> minutes = appointments.findResponseMinutes(center.getId(), LocalDateTime.now(clock).minusDays(WINDOW_DAYS));
        Integer usual = usualMinutes(minutes);
        int automatic = usual == null ? DEFAULT_HOURS : automaticHours(usual);
        int hours = center.isRequestResponseAuto() ? automatic : center.getRequestResponseHours();
        return new ResponseTimes(hours, center.isRequestResponseAuto(), minutes.size(), usual, automatic);
    }

    /** En cuántos minutos se contesta 9 de cada 10 solicitudes; nulo con menos de {@value #MIN_ANSWERED}. */
    static Integer usualMinutes(List<Integer> minutes) {
        if (minutes.size() < MIN_ANSWERED) {
            return null;
        }
        List<Integer> sorted = minutes.stream().sorted().toList();
        return sorted.get((int) Math.ceil(SHARE * sorted.size()) - 1);
    }

    /** El plazo con margen, en horas enteras y entre {@value #MIN_HOURS} y {@value #MAX_HOURS}. */
    static int automaticHours(int usualMinutes) {
        int hours = (int) Math.ceil(usualMinutes * MARGIN / 60.0);
        return Math.clamp(hours, MIN_HOURS, MAX_HOURS);
    }

    static String durationText(int minutes) {
        if (minutes < 60) {
            return Math.max(roundUp(minutes, 5), 5) + " min";
        }
        int rounded = minutes < 180 ? roundUp(minutes, 15) : roundUp(minutes, 60);
        int hours = rounded / 60;
        int rest = rounded % 60;
        return rest == 0 ? hours + " h" : hours + " h " + rest + " min";
    }

    private static int roundUp(int minutes, int step) {
        return (minutes + step - 1) / step * step;
    }
}
