package com.alexxlpz.crm_cbelleza.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Días de uso para «usuarios activos» del portal del creador: una fila por cuenta y día (tabla user_activity_days, V45),
 * sin la hora ni lo que hizo. Se apunta la primera petición del día con la sesión iniciada; las demás de ese día no
 * tocan la base de datos (se recuerda en memoria qué cuentas ya están apuntadas hoy).
 * <p>
 * Es secundario: si la base de datos falla al apuntarlo, se anota en el log y la página sigue (no se rompe la visita).
 * Las filas se borran con la cuenta ({@link #forget}) y salen en «Descargar mis datos» ({@link #daysOf}).
 */
@Service
public class UserActivityService {

    private static final Logger log = LoggerFactory.getLogger(UserActivityService.class);

    private static final int MAX_REMEMBERED = 50_000;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<Long, LocalDate> recorded = new ConcurrentHashMap<>();

    public UserActivityService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void recordVisit(Long userId) {
        if (userId == null) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        if (today.equals(recorded.get(userId))) {
            return;
        }
        if (recorded.size() > MAX_REMEMBERED) {
            recorded.clear();
        }
        try {
            jdbc.update("""
                    INSERT INTO user_activity_days (user_id, day)
                    SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM user_activity_days WHERE user_id = ? AND day = ?)
                      AND EXISTS (SELECT 1 FROM users WHERE id = ? AND deleted_at IS NULL)""",
                    userId, today, userId, today, userId);
        } catch (DataIntegrityViolationException alreadyThere) {
            // Otra petición de la misma cuenta lo apuntó a la vez: ya está
        } catch (DataAccessException e) {
            // Conexión caída, tiempo agotado...: se vuelve a intentar en la siguiente petición
            log.warn("No se ha podido apuntar el día de uso de la cuenta {}: {}", userId, e.getMessage());
            return;
        }
        recorded.put(userId, today);
    }

    /** Días en que la cuenta usó la app, del más antiguo al más reciente («Descargar mis datos»). */
    public List<LocalDate> daysOf(Long userId) {
        return jdbc.queryForList("SELECT day FROM user_activity_days WHERE user_id = ? ORDER BY day", LocalDate.class, userId);
    }

    /** Borra los días de uso de la cuenta (al borrarla: la fila de users se queda anonimizada y no salta el CASCADE). */
    public void forget(Long userId) {
        jdbc.update("DELETE FROM user_activity_days WHERE user_id = ?", userId);
        recorded.remove(userId);
    }

    /** Solo para los tests: que vuelva a apuntar aunque ya lo hiciera hoy. */
    public void forgetRecorded() {
        recorded.clear();
    }
}
