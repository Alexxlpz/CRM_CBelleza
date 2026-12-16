package com.alexxlpz.crm_cbelleza.booking;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Horario en el que un centro admite citas: uno o dos tramos por día de la semana (jornada partida)
 * y franjas de {@code slotMinutes}. Un día sin tramos está cerrado. Los días con horario especial (Nochebuena de 9
 * a 14, Navidad cerrado...) mandan sobre el horario semanal en esa fecha. Es inmutable; lo carga
 * {@code OpeningHoursService} para cada centro.
 */
public final class OpeningHours {

    /** Tramo de apertura de un día, p. ej. 09:00-14:00. */
    public record Period(DayOfWeek day, LocalTime opens, LocalTime closes) {

        public int opensMinute() {
            return opens.getHour() * 60 + opens.getMinute();
        }

        public int closesMinute() {
            return closes.getHour() * 60 + closes.getMinute();
        }

        public String label() {
            return "%s - %s".formatted(opens, closes);
        }
    }

    /**
     * Horario de una fecha concreta que sustituye al de su día de la semana: uno o dos tramos, o ninguno si el
     * centro cierra. {@code label} es el nombre que le pone el dueño («Nochebuena»), opcional. {@code fromRange}: se
     * guardó como parte de varios días seguidos («del 22 al 31»), lo que decide qué pasa si otro día especial lo pisa.
     */
    public record SpecialDay(LocalDate date, String label, List<Period> periods, boolean fromRange) {

        public SpecialDay {
            periods = periods.stream().sorted(Comparator.comparing(Period::opens)).toList();
        }

        public SpecialDay(LocalDate date, String label, List<Period> periods) {
            this(date, label, periods, false);
        }

        public SpecialDay withFromRange(boolean range) {
            return new SpecialDay(date, label, periods, range);
        }

        /** Minutos que abre ese día (0 si cierra). */
        public int openMinutes() {
            return periods.stream().mapToInt(p -> p.closesMinute() - p.opensMinute()).sum();
        }

        /**
         * Lo que queda cuando {@code added} pisa a {@code existing} y hay un rango de por medio: el más restrictivo. Si
         * uno cierra, cierra; si los dos abren, solo las horas en común (sin ninguna en común, cierra). El nombre es el
         * del que abre menos (el nuevo si abren lo mismo o, si no tiene, el que había). Queda marcado como de rango.
         */
        public static SpecialDay mostRestrictive(SpecialDay existing, SpecialDay added) {
            List<Period> common = new ArrayList<>();
            for (Period a : existing.periods()) {
                for (Period b : added.periods()) {
                    LocalTime opens = a.opens().isAfter(b.opens()) ? a.opens() : b.opens();
                    LocalTime closes = a.closes().isBefore(b.closes()) ? a.closes() : b.closes();
                    if (closes.isAfter(opens)) {
                        common.add(new Period(added.date().getDayOfWeek(), opens, closes));
                    }
                }
            }
            SpecialDay named = existing.openMinutes() < added.openMinutes() ? existing : added;
            String label = named.label() != null ? named.label() : (named == added ? existing.label() : added.label());
            return new SpecialDay(added.date(), label, common, true);
        }

        public static SpecialDay closed(LocalDate date, String label) {
            return new SpecialDay(date, label, List.of());
        }

        /** Tramos como pares {abre, cierra}. */
        public static SpecialDay open(LocalDate date, String label, List<LocalTime[]> periods) {
            return new SpecialDay(date, label, periods.stream()
                    .map(p -> new Period(date.getDayOfWeek(), p[0], p[1])).toList());
        }

        public boolean isClosed() {
            return periods.isEmpty();
        }

        /** «09:00 - 14:00 y 16:00 - 20:00» o «Cerrado». */
        public String hoursText() {
            return isClosed() ? "Cerrado" : String.join(" y ", periods.stream().map(Period::label).toList());
        }
    }

    private final int slotMinutes;
    private final Map<DayOfWeek, List<Period>> byDay;
    private final Map<LocalDate, SpecialDay> special;

    public OpeningHours(int slotMinutes, List<Period> periods) {
        this(slotMinutes, periods, List.of());
    }

    private OpeningHours(int slotMinutes, List<Period> periods, Collection<SpecialDay> specialDays) {
        this.slotMinutes = slotMinutes;
        Map<LocalDate, SpecialDay> dates = new TreeMap<>();
        specialDays.forEach(day -> dates.put(day.date(), day));
        this.special = Collections.unmodifiableMap(dates);
        Map<DayOfWeek, List<Period>> days = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            days.put(day, periods.stream()
                    .filter(period -> period.day() == day)
                    .sorted(Comparator.comparing(Period::opens))
                    .toList());
        }
        this.byDay = Collections.unmodifiableMap(days);
    }

    /** El mismo tramo todos los días indicados (el horario por defecto y el de los tests). */
    public static OpeningHours uniform(int slotMinutes, Set<DayOfWeek> days, LocalTime opens, LocalTime closes) {
        return new OpeningHours(slotMinutes, days.stream().sorted().map(day -> new Period(day, opens, closes)).toList());
    }

    /** El mismo horario semanal con estos días especiales (sustituyen a los que tuviera). */
    public OpeningHours withSpecialDays(Collection<SpecialDay> specialDays) {
        return new OpeningHours(slotMinutes, periods(), specialDays);
    }

    public int slotMinutes() {
        return slotMinutes;
    }

    /** Tramos de una fecha: los del día especial si lo es, si no los de su día de la semana. */
    public List<Period> periodsOn(LocalDate date) {
        SpecialDay day = special.get(date);
        return day != null ? day.periods() : byDay.get(date.getDayOfWeek());
    }

    /** Horas de una fecha en texto ("09:00 - 14:00 y 16:00 - 20:00") o null si cierra. */
    public String hoursOn(LocalDate date) {
        List<Period> periods = periodsOn(date);
        return periods.isEmpty() ? null : String.join(" y ", periods.stream().map(Period::label).toList());
    }

    /** Todos los días especiales, en orden. */
    public List<SpecialDay> specialDays() {
        return List.copyOf(special.values());
    }

    public Optional<SpecialDay> specialDay(LocalDate date) {
        return Optional.ofNullable(special.get(date));
    }

    /** Días especiales entre dos fechas (incluidas), en orden. */
    public List<SpecialDay> specialDaysBetween(LocalDate from, LocalDate to) {
        return special.values().stream()
                .filter(day -> !day.date().isBefore(from) && !day.date().isAfter(to))
                .toList();
    }

    public List<Period> periods(DayOfWeek day) {
        return byDay.get(day);
    }

    public List<Period> periods() {
        return byDay.values().stream().flatMap(List::stream).toList();
    }

    public boolean isOpen(DayOfWeek day) {
        return !byDay.get(day).isEmpty();
    }

    public Set<DayOfWeek> workingDays() {
        Set<DayOfWeek> days = new TreeSet<>();
        byDay.forEach((day, periods) -> {
            if (!periods.isEmpty()) days.add(day);
        });
        return days;
    }

    /** Tramos de la semana y de los días especiales (para la rejilla de la agenda). */
    private List<Period> allPeriods() {
        List<Period> all = new ArrayList<>(periods());
        special.values().forEach(day -> all.addAll(day.periods()));
        return all;
    }

    /** Hora en punto a la que abre antes en toda la semana o un día especial (inicio de la rejilla de la agenda). */
    public int earliestHour() {
        return allPeriods().stream().mapToInt(Period::opensMinute).min().orElse(9 * 60) / 60;
    }

    /** Hora en punto a la que cierra más tarde en toda la semana o un día especial (final de la rejilla de la agenda). */
    public int latestHour() {
        int minute = allPeriods().stream().mapToInt(Period::closesMinute).max().orElse(20 * 60);
        return (minute + 59) / 60;
    }

    /** true si una cita que empieza en {@code start} y dura {@code durationMinutes} cabe entera en un tramo. */
    public boolean fits(LocalDateTime start, int durationMinutes) {
        if (start.getSecond() != 0 || start.getNano() != 0 || start.getMinute() % slotMinutes != 0) {
            return false;
        }
        int from = start.getHour() * 60 + start.getMinute();
        int to = from + durationMinutes;
        return periodsOn(start.toLocalDate()).stream()
                .anyMatch(period -> from >= period.opensMinute() && to <= period.closesMinute());
    }

    /**
     * true si [start, end) cae entero dentro de un tramo, sin exigir que empiece en una franja
     * (el horario de un profesional frente a citas puestas a mano a cualquier hora).
     */
    public boolean covers(LocalDateTime start, LocalDateTime end) {
        LocalTime opens = start.toLocalTime();
        LocalTime closes = end.toLocalTime();
        return start.toLocalDate().equals(end.toLocalDate())
                && periodsOn(start.toLocalDate()).stream()
                .anyMatch(period -> !opens.isBefore(period.opens()) && !closes.isAfter(period.closes()));
    }

    /**
     * true si el tramo [opens, closes) cabe entero dentro de alguno de los tramos de ese día de la semana (horario
     * semanal, sin días especiales: el editor del horario de un profesional).
     */
    public boolean covers(DayOfWeek day, LocalTime opens, LocalTime closes) {
        return byDay.get(day).stream()
                .anyMatch(period -> !opens.isBefore(period.opens()) && !closes.isAfter(period.closes()));
    }

    /** Días por delante en los que se busca la próxima apertura de un centro cerrado. */
    static final int LOOKAHEAD_DAYS = 14;

    /**
     * Si el centro está abierto en {@code now} y cuándo cambia: la hora de cierre si está abierto o la próxima
     * apertura si está cerrado (nula si no abre en las dos próximas semanas). Los cierres de todo el centro
     * (festivos, vacaciones) restan de los tramos de apertura.
     */
    public OpenState stateAt(LocalDateTime now, List<Closure> closures) {
        LocalDate today = now.toLocalDate();
        // Trozos abiertos en orden; los que se tocan (tarde que empieza al acabar la mañana) cuentan como uno
        List<Closure> open = new ArrayList<>();
        for (LocalDate day = today; !day.isAfter(today.plusDays(LOOKAHEAD_DAYS)); day = day.plusDays(1)) {
            for (Period period : periodsOn(day)) {
                for (Closure piece : subtract(new Closure(day.atTime(period.opens()), day.atTime(period.closes())), closures)) {
                    if (!open.isEmpty() && open.getLast().endsAt().equals(piece.startsAt())) {
                        open.set(open.size() - 1, new Closure(open.getLast().startsAt(), piece.endsAt()));
                    } else {
                        open.add(piece);
                    }
                }
            }
        }
        for (Closure piece : open) {
            if (piece.endsAt().isAfter(now)) {
                return piece.startsAt().isAfter(now)
                        ? new OpenState(false, piece.startsAt())
                        : new OpenState(true, piece.endsAt());
            }
        }
        return new OpenState(false, null);
    }

    /** Lo que queda de un tramo tras quitarle los cierres que lo pisan, en orden. */
    private static List<Closure> subtract(Closure period, List<Closure> closures) {
        List<Closure> left = new ArrayList<>(List.of(period));
        for (Closure closure : closures) {
            List<Closure> next = new ArrayList<>();
            for (Closure piece : left) {
                if (!closure.startsAt().isBefore(piece.endsAt()) || !closure.endsAt().isAfter(piece.startsAt())) {
                    next.add(piece);
                    continue;
                }
                if (closure.startsAt().isAfter(piece.startsAt())) {
                    next.add(new Closure(piece.startsAt(), closure.startsAt()));
                }
                if (closure.endsAt().isBefore(piece.endsAt())) {
                    next.add(new Closure(closure.endsAt(), piece.endsAt()));
                }
            }
            left = next;
        }
        left.sort(Comparator.comparing(Closure::startsAt));
        return left;
    }

    /** Intervalo de tiempo: un cierre de todo el centro o un trozo de tramo abierto. */
    public record Closure(LocalDateTime startsAt, LocalDateTime endsAt) {
    }

    /** Abierto o cerrado en un momento y cuándo cambia (cierre o próxima apertura). */
    public record OpenState(boolean open, LocalDateTime changesAt) {
    }

    /**
     * Texto para el cliente, una línea por grupo de días seguidos con el mismo horario,
     * p. ej. "Lunes a viernes: 09:00 - 14:00 y 16:00 - 20:00".
     */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        DayOfWeek groupStart = null;
        DayOfWeek previous = null;
        String previousHours = null;
        for (DayOfWeek day : DayOfWeek.values()) {
            String hours = hoursOf(day);
            if (hours != null && hours.equals(previousHours)) {
                previous = day;
                continue;
            }
            if (previousHours != null) {
                lines.add(line(groupStart, previous, previousHours));
            }
            groupStart = day;
            previous = day;
            previousHours = hours;
        }
        if (previousHours != null) {
            lines.add(line(groupStart, previous, previousHours));
        }
        return lines.isEmpty() ? List.of("Sin horario de reservas") : lines;
    }

    /** Horas de un día en texto ("09:00 - 14:00 y 16:00 - 20:00") o null si cierra. */
    public String hoursOf(DayOfWeek day) {
        List<Period> periods = byDay.get(day);
        return periods.isEmpty() ? null : String.join(" y ", periods.stream().map(Period::label).toList());
    }

    /**
     * Datos para los calendarios en JavaScript: franja, días abiertos, horas en punto de apertura y cierre
     * de la semana, por día (1 = lunes) sus tramos en minutos desde medianoche y, por fecha («AAAA-MM-DD»),
     * los días especiales con su nombre y sus tramos (sin tramos = cerrado).
     */
    public Map<String, Object> toJson() {
        Map<String, List<int[]>> days = new LinkedHashMap<>();
        byDay.forEach((day, periods) -> days.put(String.valueOf(day.getValue()),
                periods.stream().map(p -> new int[]{p.opensMinute(), p.closesMinute()}).toList()));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("slotMinutes", slotMinutes);
        json.put("workingDays", workingDays().stream().map(DayOfWeek::getValue).toList());
        json.put("openHour", earliestHour());
        json.put("closeHour", latestHour());
        json.put("days", days);
        Map<String, Object> specialJson = new LinkedHashMap<>();
        special.values().forEach(day -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("label", day.label());
            entry.put("hours", day.hoursText());
            entry.put("periods", day.periods().stream().map(p -> new int[]{p.opensMinute(), p.closesMinute()}).toList());
            specialJson.put(day.date().toString(), entry);
        });
        json.put("special", specialJson);
        return json;
    }

    public static String dayName(DayOfWeek day) {
        String name = day.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("es"));
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String line(DayOfWeek first, DayOfWeek last, String hours) {
        String days = first == last ? dayName(first)
                : first.plus(1) == last ? dayName(first) + " y " + dayName(last).toLowerCase(Locale.ROOT)
                : dayName(first) + " a " + dayName(last).toLowerCase(Locale.ROOT);
        return days + ": " + hours;
    }
}
