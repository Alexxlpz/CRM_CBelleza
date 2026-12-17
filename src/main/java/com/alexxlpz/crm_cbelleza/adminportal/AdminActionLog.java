package com.alexxlpz.crm_cbelleza.adminportal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Registro de lo que pasa en el portal del creador (tabla admin_actions, V46): entradas, altas publicadas o rechazadas,
 * reseñas moderadas y cierres del portal por intentos fallidos, con la hora y la IP. Se ve al final del portal y cada
 * acción deja también una línea en el log. Las filas de más de {@value #RETENTION_DAYS} días se borran solas.
 */
@Service
public class AdminActionLog {

    private static final Logger log = LoggerFactory.getLogger(AdminActionLog.class);

    public static final int RETENTION_DAYS = 365;
    public static final int SHOWN = 30;

    private static final int MAX_NAME = 255;
    private static final int MAX_IP = 64;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AdminActionLog(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public enum Action {
        SIGNED_IN("Entrada al portal", "lucide-log-in"),
        PORTAL_LOCKED("Portal cerrado por intentos fallidos", "lucide-shield-alert"),
        CENTER_PUBLISHED("Centro publicado", "lucide-badge-check"),
        CENTER_REJECTED("Alta rechazada", "lucide-trash-2"),
        REVIEW_HIDDEN("Reseña ocultada", "lucide-eye-off"),
        REVIEW_KEPT("Reseña mantenida", "lucide-message-square");

        private final String label;
        private final String icon;

        Action(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }

        public String label() {
            return label;
        }

        public String icon() {
            return icon;
        }

        public boolean warning() {
            return this == PORTAL_LOCKED || this == CENTER_REJECTED;
        }
    }

    /** Una fila del registro: qué, sobre qué (nombre en el momento de hacerlo), cuándo y desde qué IP. */
    public record Entry(LocalDateTime at, Action action, String target, String ip) {
    }

    /** Apunta la acción. Un fallo de la base de datos no deshace lo hecho: queda la línea del log. */
    public void record(Action action, Long targetId, String targetName, String ip) {
        log.info("Portal del creador: {}{} desde {}", action.label(),
                targetName == null ? "" : " - " + targetName + (targetId == null ? "" : " (" + targetId + ")"), ip);
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            jdbc.update("INSERT INTO admin_actions (action, target_id, target_name, ip, created_at) VALUES (?, ?, ?, ?, ?)",
                    action.name(), targetId, cut(targetName, MAX_NAME), cut(ip, MAX_IP), now);
            jdbc.update("DELETE FROM admin_actions WHERE created_at < ?", now.minusDays(RETENTION_DAYS));
        } catch (DataAccessException e) {
            log.error("Portal del creador: no se ha podido guardar en el registro «{}»", action.label(), e);
        }
    }

    /** Las {@value #SHOWN} más recientes. */
    public List<Entry> latest() {
        return jdbc.query("SELECT created_at, action, target_name, ip FROM admin_actions ORDER BY created_at DESC, id DESC LIMIT ?",
                (rs, i) -> new Entry(rs.getTimestamp(1).toLocalDateTime(), parse(rs.getString(2)), rs.getString(3), rs.getString(4)),
                SHOWN).stream().filter(entry -> entry.action() != null).toList();
    }

    private static Action parse(String name) {
        try {
            return Action.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}
