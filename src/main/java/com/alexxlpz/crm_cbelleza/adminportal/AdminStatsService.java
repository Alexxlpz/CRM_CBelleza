package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.booking.BookingSource;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Cifras generales de Cuquora para el portal del creador (todas las cuentas y centros, no las de un centro).
 * <ul>
 *     <li><b>Clientes nuevos</b>: cuentas de cliente creadas o activadas en el periodo (users.registered_at, V46). Un
 *     cliente que un centro apunta a mano cuenta como «apuntado» el día que lo apuntan (created_at) y como nuevo el día
 *     que pone su contraseña o entra con Google.</li>
 *     <li><b>Activos</b>: cuentas distintas que usaron la app con la sesión iniciada cada día (user_activity_days),
 *     separadas en clientes y equipo.</li>
 *     <li><b>Clientes que trae cada centro</b>: un centro «trae» a un cliente con cuenta cuando su primera cita
 *     completada en Cuquora fue en ese centro; «por la web» si esa primera cita se pidió desde la web.</li>
 *     <li><b>Centros activos</b>: publicados con alguna cita en los últimos {@value #ACTIVE_CENTER_DAYS} días (pedida o
 *     con fecha en ellos). <b>En riesgo</b>: publicados sin ninguna cita pedida, ni con fecha, desde hace
 *     {@value #RISK_DAYS} días.</li>
 * </ul>
 * Las fechas de alta y los días de uso solo existen desde V45: lo de antes se pinta como «sin datos», no como cero, y
 * no se compara con un periodo anterior que no se midió.
 */
@Service
@Transactional(readOnly = true)
public class AdminStatsService {

    public static final int ACTIVE_CENTER_DAYS = 30;
    public static final int RISK_DAYS = 14;
    /** Un centro dado de alta hace menos de esto aún no se considera «en riesgo» por falta de citas, solo nuevo. */
    public static final int RECENT_CENTER_DAYS = 30;

    private static final Locale ES = Locale.forLanguageTag("es");
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("d MMM", ES);
    private static final DateTimeFormatter DAY_LONG = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES);
    private static final DateTimeFormatter SINCE_LABEL = DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", ES);
    /** Cliente de la app (con contraseña o Google). Una cuenta borrada se queda sin ellas, pero lo fue. */
    private static final String HAS_ACCOUNT = "(u.password IS NOT NULL OR u.google_id IS NOT NULL OR u.deleted_at IS NOT NULL)";
    /** Activada sobre una ficha que había creado antes un centro (o anterior a V45). */
    private static final String FROM_MANUAL = "(u.created_at IS NULL OR u.created_at <> u.registered_at)";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AdminStatsService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Periodo que se mira: los últimos 7 o 30 días (por días) o los últimos 12 meses (por meses). */
    public enum Span {
        WEEK("7", "7 días", "los 7 días anteriores"),
        MONTH("30", "30 días", "los 30 días anteriores"),
        YEAR("12m", "12 meses", "los 12 meses anteriores");

        private final String code;
        private final String label;
        private final String previousLabel;

        Span(String code, String label, String previousLabel) {
            this.code = code;
            this.label = label;
            this.previousLabel = previousLabel;
        }

        /** Valor de {@code ?periodo=} («param» no vale en Thymeleaf: es el nombre de los parámetros de la petición). */
        public String code() {
            return code;
        }

        public String label() {
            return label;
        }

        public String previousLabel() {
            return previousLabel;
        }

        public boolean byMonth() {
            return this == YEAR;
        }

        /** El periodo de {@code ?periodo=}; cualquier otro valor (o ninguno) es el de 30 días. */
        public static Span fromParam(String value) {
            for (Span span : values()) {
                if (span.code.equals(value)) {
                    return span;
                }
            }
            return MONTH;
        }

        /** Primer día del periodo que acaba hoy. */
        LocalDate start(LocalDate today) {
            return switch (this) {
                case WEEK -> today.minusDays(6);
                case MONTH -> today.minusDays(29);
                case YEAR -> today.withDayOfMonth(1).minusMonths(11);
            };
        }

        /** Primer día del periodo anterior, del mismo largo. */
        LocalDate previousStart(LocalDate today) {
            return switch (this) {
                case WEEK -> today.minusDays(13);
                case MONTH -> today.minusDays(59);
                case YEAR -> today.withDayOfMonth(1).minusMonths(23);
            };
        }
    }

    /**
     * Un número con el del periodo anterior para comparar. Sin {@code comparable} el periodo anterior es de antes de
     * que se midiera (V45): no se dice que ha subido.
     */
    public record Figure(long value, long previous, boolean comparable) {
        public long change() {
            return value - previous;
        }

        public boolean up() {
            return comparable && value > previous;
        }

        public boolean down() {
            return comparable && value < previous;
        }
    }

    /**
     * Una barra de una gráfica: etiqueta corta, etiqueta larga (para el lector de pantalla), valor, la parte que se
     * pinta de otro color (equipo entre los activos; apuntados antes por un centro entre los nuevos) y si ese día o mes
     * ya se medía.
     */
    public record Point(String label, String longLabel, long value, long part, boolean tracked) {
        public long rest() {
            return value - part;
        }
    }

    /** Una gráfica con la altura de cada barra en % de la más alta (clases pct-N de common.css). */
    public record Series(List<Point> points) {

        private Stream<Point> tracked() {
            return points.stream().filter(Point::tracked);
        }

        public boolean hasData() {
            return points.stream().anyMatch(Point::tracked);
        }

        public boolean hasUntracked() {
            return points.stream().anyMatch(point -> !point.tracked());
        }

        public long max() {
            return tracked().mapToLong(Point::value).max().orElse(0);
        }

        public long total() {
            return tracked().mapToLong(Point::value).sum();
        }

        public long partTotal() {
            return tracked().mapToLong(Point::part).sum();
        }

        /** Media por barra, solo de los días o meses que ya se medían (para los activos, que no se pueden sumar). */
        public long average() {
            return Math.round(tracked().mapToLong(Point::value).average().orElse(0));
        }

        public int height(Point point) {
            long max = max();
            return max == 0 || !point.tracked() ? 0 : (int) Math.round(point.value() * 100.0 / max);
        }

        /** Alto de la parte de otro color, en % de su barra. */
        public int partHeight(Point point) {
            return point.value() == 0 ? 0 : (int) Math.round(point.part() * 100.0 / point.value());
        }
    }

    /** Fila de la tabla de centros. */
    public record CenterRow(Long id, String name, boolean published, long broughtInSpan, long broughtOnlineInSpan,
                            long broughtTotal, long visitedClients, long repeatClients, long appointmentsInSpan,
                            LocalDateTime lastAppointmentAt) {
        /** % de sus clientes con alguna visita completada que han vuelto al menos otra vez. */
        public int repeatPercent() {
            return percent(repeatClients, visitedClients);
        }
    }

    /** Centro publicado sin citas desde hace {@value #RISK_DAYS} días, con lo necesario para escribirle. */
    public record RiskRow(Long id, String name, String phone, String email, LocalDateTime lastAppointmentAt,
                          LocalDateTime registeredAt, boolean recent) {
    }

    /** De las cuentas de cliente nuevas del periodo (que siguen activas): cuántas llegan a cada paso. */
    public record Funnel(long registered, long confirmed, long booked, long visited) {
        public int percent(long step) {
            return AdminStatsService.percent(step, registered);
        }
    }

    /** Una fila «nombre - cantidad - %» (estados de las citas, origen de las reservas). */
    public record Share(String label, long count, int percent) {
    }

    public record Stats(Span span, LocalDate from, LocalDate to, LocalDate trackedSince, String serverZone,
                        Figure newClients, long newFromManual, Figure manualClients, long clientAccounts,
                        long unconfirmedAccounts, long workerAccounts,
                        long activeToday, long activeTodayWorkers, Figure activeInSpan, long weeklyActive,
                        long monthlyActive,
                        long publishedCenters, long pendingCenters, long activeCenters, Figure centerRequests,
                        Figure appointments, Figure onlineAppointments, Figure completedVisits,
                        Series newClientsSeries, Series activeSeries, Funnel funnel,
                        List<CenterRow> centers, List<RiskRow> atRisk, List<Share> statuses, List<Share> sources) {

        public long activeTodayClients() {
            return activeToday - activeTodayWorkers;
        }

        public String trackedSinceLabel() {
            return trackedSince == null ? null : trackedSince.format(SINCE_LABEL);
        }
    }

    public Stats stats(Span span) {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = span.start(today);
        LocalDate previous = span.previousStart(today);
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();
        LocalDateTime previousStart = previous.atStartOfDay();
        LocalDate trackedSince = trackedSince();
        boolean previousTracked = trackedSince != null && !previous.isBefore(trackedSince);

        Figure newClients = figure("SELECT COUNT(*) FROM users u WHERE u.role = 'CLIENT'"
                + " AND u.registered_at >= ? AND u.registered_at < ?", previousStart, start, end, previousTracked);
        long newFromManual = count("SELECT COUNT(*) FROM users u WHERE u.role = 'CLIENT' AND " + FROM_MANUAL
                + " AND u.registered_at >= ? AND u.registered_at < ?", start, end);
        // Apuntados a mano: la ficha la creó un centro (sin cuenta entonces), la activen después o no
        Figure manualClients = figure("SELECT COUNT(*) FROM users u WHERE u.role = 'CLIENT'"
                + " AND (u.registered_at IS NULL OR u.registered_at <> u.created_at)"
                + " AND u.created_at >= ? AND u.created_at < ?", previousStart, start, end, previousTracked);
        long clientAccounts = count("SELECT COUNT(*) FROM users u WHERE u.role = 'CLIENT' AND u.deleted_at IS NULL"
                + " AND (u.password IS NOT NULL OR u.google_id IS NOT NULL)");
        long unconfirmed = count("SELECT COUNT(*) FROM users u WHERE u.role = 'CLIENT' AND u.deleted_at IS NULL"
                + " AND u.password IS NOT NULL AND u.email_verified = FALSE");
        // Equipo que ya puede entrar (aceptó su invitación) en un centro publicado
        long workerAccounts = count("""
                SELECT COUNT(*) FROM users u JOIN centers c ON c.id = u.center_id
                WHERE u.role = 'WORKER' AND u.deleted_at IS NULL AND c.published = TRUE
                  AND (u.password IS NOT NULL OR u.google_id IS NOT NULL)""");

        long[] todayByRole = activeOn(today);
        Figure activeInSpan = new Figure(
                count("SELECT COUNT(DISTINCT user_id) FROM user_activity_days WHERE day >= ? AND day <= ?", from, today),
                count("SELECT COUNT(DISTINCT user_id) FROM user_activity_days WHERE day >= ? AND day < ?", previous, from),
                previousTracked);
        long weekly = count("SELECT COUNT(DISTINCT user_id) FROM user_activity_days WHERE day >= ? AND day <= ?",
                today.minusDays(6), today);
        long monthly = count("SELECT COUNT(DISTINCT user_id) FROM user_activity_days WHERE day >= ? AND day <= ?",
                today.minusDays(29), today);

        long published = count("SELECT COUNT(*) FROM centers WHERE published = TRUE");
        long pending = count("SELECT COUNT(*) FROM centers WHERE published = FALSE AND approval_token_hash IS NOT NULL");
        LocalDateTime activeSince = today.minusDays(ACTIVE_CENTER_DAYS - 1L).atStartOfDay();
        long activeCenters = count("""
                SELECT COUNT(*) FROM centers c WHERE c.published = TRUE AND EXISTS (
                    SELECT 1 FROM appointments a WHERE a.center_id = c.id
                      AND ((a.created_at >= ? AND a.created_at < ?) OR (a.date_time >= ? AND a.date_time < ?)))""",
                activeSince, end, activeSince, end);
        Figure centerRequests = figure("SELECT COUNT(*) FROM centers WHERE registered_at >= ? AND registered_at < ?",
                previousStart, start, end, true);

        Figure appointments = figure("SELECT COUNT(*) FROM appointments WHERE created_at >= ? AND created_at < ?",
                previousStart, start, end, true);
        Figure online = figure("SELECT COUNT(*) FROM appointments WHERE booking_source IS NOT NULL AND created_at >= ? AND created_at < ?",
                previousStart, start, end, true);
        Figure completed = figure("SELECT COUNT(*) FROM appointments WHERE status = 'COMPLETED' AND date_time >= ? AND date_time < ?",
                previousStart, start, end, true);

        return new Stats(span, from, today, trackedSince, clock.getZone().getId(),
                newClients, newFromManual, manualClients, clientAccounts, unconfirmed, workerAccounts,
                todayByRole[0], todayByRole[1], activeInSpan, weekly, monthly,
                published, pending, activeCenters, centerRequests, appointments, online, completed,
                newClientsSeries(span, from, today, trackedSince), activeSeries(span, from, today, trackedSince),
                funnel(start, end), centers(start, end), atRisk(today), statuses(start, end), sources(start, end));
    }

    /**
     * Desde cuándo hay fechas de alta y días de uso (V45): el primer día con alguno de los dos. Antes, las cuentas no
     * tienen fecha y nadie apuntaba la actividad. Nulo si aún no hay nada.
     */
    private LocalDate trackedSince() {
        Timestamp firstAccount = jdbc.queryForObject("SELECT MIN(created_at) FROM users", Timestamp.class);
        LocalDate firstActivity = jdbc.queryForObject("SELECT MIN(day) FROM user_activity_days", LocalDate.class);
        LocalDate account = firstAccount == null ? null : firstAccount.toLocalDateTime().toLocalDate();
        if (account == null) {
            return firstActivity;
        }
        return firstActivity == null || account.isBefore(firstActivity) ? account : firstActivity;
    }

    /** [todas, del equipo] las cuentas que usaron la app ese día. */
    private long[] activeOn(LocalDate day) {
        long[] result = {0, 0};
        jdbc.query("""
                SELECT COUNT(*), SUM(CASE WHEN u.role = 'WORKER' THEN 1 ELSE 0 END)
                FROM user_activity_days d JOIN users u ON u.id = d.user_id WHERE d.day = ?""",
                rs -> {
                    result[0] = rs.getLong(1);
                    result[1] = rs.getLong(2);
                }, day);
        return result;
    }

    /** Clientes nuevos; la parte de otro color, los que antes había apuntado a mano un centro. */
    private Series newClientsSeries(Span span, LocalDate from, LocalDate today, LocalDate trackedSince) {
        Map<LocalDate, long[]> perDay = new HashMap<>();
        jdbc.query("SELECT u.registered_at, CASE WHEN " + FROM_MANUAL + " THEN 1 ELSE 0 END FROM users u"
                        + " WHERE u.role = 'CLIENT' AND u.registered_at >= ? AND u.registered_at < ?",
                rs -> {
                    LocalDate day = rs.getTimestamp(1).toLocalDateTime().toLocalDate();
                    long manual = rs.getLong(2);
                    perDay.merge(day, new long[]{1, manual}, (a, b) -> new long[]{a[0] + b[0], a[1] + b[1]});
                }, from.atStartOfDay(), today.plusDays(1).atStartOfDay());
        if (!span.byMonth()) {
            return byDay(perDay, from, today, trackedSince);
        }
        Map<YearMonth, long[]> perMonth = new HashMap<>();
        perDay.forEach((day, n) -> perMonth.merge(YearMonth.from(day), n, (a, b) -> new long[]{a[0] + b[0], a[1] + b[1]}));
        return byMonth(perMonth, from, today, trackedSince);
    }

    /** Por días: cuentas activas ese día. Por meses: cuentas distintas activas en el mes. La parte de otro color, el equipo. */
    private Series activeSeries(Span span, LocalDate from, LocalDate today, LocalDate trackedSince) {
        if (!span.byMonth()) {
            Map<LocalDate, long[]> perDay = new HashMap<>();
            jdbc.query("""
                    SELECT d.day, COUNT(*), SUM(CASE WHEN u.role = 'WORKER' THEN 1 ELSE 0 END)
                    FROM user_activity_days d JOIN users u ON u.id = d.user_id
                    WHERE d.day >= ? AND d.day <= ? GROUP BY d.day""",
                    rs -> {
                        perDay.put(rs.getObject(1, LocalDate.class), new long[]{rs.getLong(2), rs.getLong(3)});
                    }, from, today);
            return byDay(perDay, from, today, trackedSince);
        }
        Map<YearMonth, long[]> perMonth = new HashMap<>();
        jdbc.query("""
                SELECT EXTRACT(YEAR FROM d.day), EXTRACT(MONTH FROM d.day),
                       COUNT(DISTINCT d.user_id), COUNT(DISTINCT CASE WHEN u.role = 'WORKER' THEN d.user_id END)
                FROM user_activity_days d JOIN users u ON u.id = d.user_id
                WHERE d.day >= ? AND d.day <= ?
                GROUP BY EXTRACT(YEAR FROM d.day), EXTRACT(MONTH FROM d.day)""",
                rs -> {
                    perMonth.put(YearMonth.of(rs.getInt(1), rs.getInt(2)), new long[]{rs.getLong(3), rs.getLong(4)});
                }, from, today);
        return byMonth(perMonth, from, today, trackedSince);
    }

    private static Series byDay(Map<LocalDate, long[]> perDay, LocalDate from, LocalDate today, LocalDate trackedSince) {
        List<Point> points = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(today); day = day.plusDays(1)) {
            long[] n = perDay.getOrDefault(day, new long[]{0, 0});
            boolean tracked = trackedSince != null && !day.isBefore(trackedSince);
            points.add(new Point(day.format(DAY_LABEL).replace(".", ""), day.format(DAY_LONG), n[0], n[1], tracked));
        }
        return new Series(points);
    }

    private static Series byMonth(Map<YearMonth, long[]> perMonth, LocalDate from, LocalDate today, LocalDate trackedSince) {
        List<Point> points = new ArrayList<>();
        for (YearMonth month = YearMonth.from(from); !month.isAfter(YearMonth.from(today)); month = month.plusMonths(1)) {
            long[] n = perMonth.getOrDefault(month, new long[]{0, 0});
            // El mes en que empezó a medirse cuenta (a medias); los de antes, no
            boolean tracked = trackedSince != null && !month.atEndOfMonth().isBefore(trackedSince);
            String shortName = month.getMonth().getDisplayName(TextStyle.SHORT, ES).replace(".", "");
            String longName = month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, ES) + " " + month.getYear();
            points.add(new Point(shortName, longName, n[0], n[1], tracked));
        }
        return new Series(points);
    }

    /** Embudo de las cuentas de cliente del periodo que siguen activas (una borrada ya no tiene sus datos). */
    private Funnel funnel(LocalDateTime start, LocalDateTime end) {
        return jdbc.queryForObject("""
                SELECT COUNT(*),
                       SUM(CASE WHEN u.email_verified THEN 1 ELSE 0 END),
                       SUM(CASE WHEN EXISTS (SELECT 1 FROM appointments a WHERE a.client_id = u.id) THEN 1 ELSE 0 END),
                       SUM(CASE WHEN EXISTS (SELECT 1 FROM appointments a WHERE a.client_id = u.id
                                                AND a.status = 'COMPLETED') THEN 1 ELSE 0 END)
                FROM users u
                WHERE u.role = 'CLIENT' AND u.deleted_at IS NULL AND u.registered_at >= ? AND u.registered_at < ?""",
                (rs, i) -> new Funnel(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)), start, end);
    }

    /**
     * Cada centro con los clientes que ha traído (su primera cita completada en Cuquora fue allí), en el periodo y en
     * total, cuántos de los del periodo pidieron esa cita por la web, cuántos de sus clientes repiten y sus citas
     * pedidas en el periodo. Los que más traen, primero.
     */
    private List<CenterRow> centers(LocalDateTime start, LocalDateTime end) {
        Map<Long, long[]> brought = new HashMap<>();
        jdbc.query("""
                SELECT f.center_id,
                       COUNT(*),
                       SUM(CASE WHEN f.date_time >= ? AND f.date_time < ? THEN 1 ELSE 0 END),
                       SUM(CASE WHEN f.date_time >= ? AND f.date_time < ? AND f.booking_source IS NOT NULL THEN 1 ELSE 0 END)
                FROM (SELECT a.client_id, a.center_id, a.date_time, a.booking_source,
                             ROW_NUMBER() OVER (PARTITION BY a.client_id ORDER BY a.date_time, a.id) AS visit
                      FROM appointments a JOIN users u ON u.id = a.client_id
                      WHERE a.status = 'COMPLETED' AND u.role = 'CLIENT' AND """ + HAS_ACCOUNT + """
                ) f
                WHERE f.visit = 1
                GROUP BY f.center_id""",
                rs -> {
                    brought.put(rs.getLong(1), new long[]{rs.getLong(2), rs.getLong(3), rs.getLong(4)});
                }, start, end, start, end);
        Map<Long, long[]> repeat = new HashMap<>();
        jdbc.query("""
                SELECT v.center_id, COUNT(*), SUM(CASE WHEN v.visits >= 2 THEN 1 ELSE 0 END)
                FROM (SELECT center_id, client_id, COUNT(*) AS visits FROM appointments
                      WHERE status = 'COMPLETED' AND client_id IS NOT NULL GROUP BY center_id, client_id) v
                GROUP BY v.center_id""",
                rs -> {
                    repeat.put(rs.getLong(1), new long[]{rs.getLong(2), rs.getLong(3)});
                });
        Map<Long, Long> booked = new HashMap<>();
        Map<Long, LocalDateTime> last = new HashMap<>();
        jdbc.query("""
                SELECT center_id,
                       SUM(CASE WHEN created_at >= ? AND created_at < ? THEN 1 ELSE 0 END),
                       MAX(created_at)
                FROM appointments GROUP BY center_id""",
                rs -> {
                    booked.put(rs.getLong(1), rs.getLong(2));
                    if (rs.getTimestamp(3) != null) {
                        last.put(rs.getLong(1), rs.getTimestamp(3).toLocalDateTime());
                    }
                }, start, end);
        List<CenterRow> rows = new ArrayList<>();
        jdbc.query("SELECT id, name, published FROM centers WHERE published = TRUE OR approval_token_hash IS NULL",
                rs -> {
                    long id = rs.getLong(1);
                    long[] b = brought.getOrDefault(id, new long[]{0, 0, 0});
                    long[] r = repeat.getOrDefault(id, new long[]{0, 0});
                    rows.add(new CenterRow(id, rs.getString(2), rs.getBoolean(3), b[1], b[2], b[0], r[0], r[1],
                            booked.getOrDefault(id, 0L), last.get(id)));
                });
        rows.sort(Comparator.comparingLong(CenterRow::broughtInSpan).reversed()
                .thenComparing(Comparator.comparingLong(CenterRow::broughtTotal).reversed())
                .thenComparing(Comparator.comparingLong(CenterRow::appointmentsInSpan).reversed())
                .thenComparing(CenterRow::name, String.CASE_INSENSITIVE_ORDER));
        return rows;
    }

    /**
     * Centros publicados sin ninguna cita pedida en los últimos {@value #RISK_DAYS} días ni con fecha desde entonces
     * (las futuras cuentan: tienen trabajo). Los que llevan más tiempo sin citas, primero.
     */
    private List<RiskRow> atRisk(LocalDate today) {
        LocalDateTime since = today.minusDays(RISK_DAYS - 1L).atStartOfDay();
        LocalDateTime recent = today.minusDays(RECENT_CENTER_DAYS - 1L).atStartOfDay();
        List<RiskRow> rows = jdbc.query("""
                SELECT c.id, c.name, c.phone, c.email, c.registered_at,
                       (SELECT MAX(a.created_at) FROM appointments a WHERE a.center_id = c.id)
                FROM centers c
                WHERE c.published = TRUE AND NOT EXISTS (
                    SELECT 1 FROM appointments a WHERE a.center_id = c.id AND (a.created_at >= ? OR a.date_time >= ?))""",
                (rs, i) -> {
                    LocalDateTime registered = rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toLocalDateTime();
                    return new RiskRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toLocalDateTime(), registered,
                            registered != null && !registered.isBefore(recent));
                }, since, since);
        return rows.stream()
                .sorted(Comparator.comparing(RiskRow::lastAppointmentAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(RiskRow::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private List<Share> statuses(LocalDateTime start, LocalDateTime end) {
        Map<AppointmentStatus, Long> counts = new EnumMap<>(AppointmentStatus.class);
        jdbc.query("SELECT status, COUNT(*) FROM appointments WHERE created_at >= ? AND created_at < ? GROUP BY status",
                rs -> {
                    long n = rs.getLong(2);
                    parse(AppointmentStatus.class, rs.getString(1)).ifPresent(s -> counts.put(s, n));
                }, start, end);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        List<Share> shares = new ArrayList<>();
        counts.forEach((status, n) -> shares.add(new Share(status.label(), n, percent(n, total))));
        shares.sort(Comparator.comparingLong(Share::count).reversed());
        return shares;
    }

    private List<Share> sources(LocalDateTime start, LocalDateTime end) {
        Map<BookingSource, Long> counts = new EnumMap<>(BookingSource.class);
        jdbc.query("""
                SELECT booking_source, COUNT(*) FROM appointments
                WHERE booking_source IS NOT NULL AND created_at >= ? AND created_at < ? GROUP BY booking_source""",
                rs -> {
                    long n = rs.getLong(2);
                    parse(BookingSource.class, rs.getString(1)).ifPresent(s -> counts.put(s, n));
                }, start, end);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        List<Share> shares = new ArrayList<>();
        counts.forEach((source, n) -> shares.add(new Share(source.label(), n, percent(n, total))));
        shares.sort(Comparator.comparingLong(Share::count).reversed());
        return shares;
    }

    private Figure figure(String sql, LocalDateTime previousStart, LocalDateTime start, LocalDateTime end, boolean comparable) {
        return new Figure(count(sql, start, end), count(sql, previousStart, start), comparable);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    static int percent(long n, long total) {
        return total == 0 ? 0 : (int) Math.round(n * 100.0 / total);
    }

    private static <E extends Enum<E>> Optional<E> parse(Class<E> type, String name) {
        try {
            return Optional.of(Enum.valueOf(type, name));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
