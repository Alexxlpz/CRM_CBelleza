package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.BookingSource;
import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.dto.AppointmentRow;
import com.alexxlpz.crm_cbelleza.entities.AgendaBlock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.ProductSale;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AgendaBlockRepository;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.ReviewRepository;
import com.alexxlpz.crm_cbelleza.repositories.ProductSaleRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Cifras de la pantalla «Análisis» del trabajador. Se calculan en memoria sobre las citas y ventas de los meses que
 * enseña la vista (y del tramo con el que se comparan), no de todo el historial. Lo que sí depende de todo el historial
 * (la primera visita de cada cliente y «Clientes a recuperar») sale de una consulta agrupada por cliente, y el primer mes
 * con Cuquora, de la cita y la venta más antiguas.
 * <p>
 * Una visita es una cita completada: guardada así, o confirmada y ya terminada a la hora del centro (el programador la
 * marca cada minuto; ver {@link Appointment#statusAt}). Los ingresos son lo cobrado en cada visita ({@code appointments.price})
 * más las ventas de productos a su precio de venta.
 * <p>
 * La ocupación es el tiempo con cita (completadas, confirmadas y las de quien no vino, que también ocuparon el hueco)
 * frente al tiempo que se podía atender: en cada franja del horario actual del centro, tantas citas a la vez como
 * cabinas y profesionales trabajando (con su horario propio y sin sus bloqueos). Los cierres del centro no cuentan.
 * <p>
 * Dos vistas: los últimos meses (el mes en curso frente al anterior) y un año entero frente al anterior.
 * Nunca se compara con meses en los que el centro aún no usaba Cuquora: saldrían a cero y parecería que crece.
 * <p>
 * «De dónde vienen tus reservas» cuenta las citas pedidas desde la web por el día en que se pidieron, con el origen que
 * apuntó la reserva (V43: las de antes y las que crea el centro no lo tienen).
 */
@Service
@Transactional(readOnly = true)
public class AnalyticsService {

    public static final List<Integer> PERIOD_OPTIONS = List.of(3, 6, 12);
    public static final int DEFAULT_MONTHS = 12;

    /** Sin visita en este tiempo (o en el doble de lo que suele tardar en volver) un cliente habitual se da por perdido. */
    static final int MIN_DAYS_AWAY = 60;
    static final int RANKING_SIZE = 6;
    static final int CLIENT_LIST_SIZE = 8;
    static final int CHANGE_LIST_SIZE = 3;

    private static final Locale ES = Locale.forLanguageTag("es-ES");
    /** Citas que ocupan su hueco en la agenda (también la de quien no se presentó). */
    private static final Set<AppointmentStatus> OCCUPYING = Set.of(AppointmentStatus.COMPLETED, AppointmentStatus.CONFIRMED,
            AppointmentStatus.NO_SHOW);
    /** Citas que se pierden: anuladas, rechazadas o en las que el cliente no vino. */
    private static final Set<AppointmentStatus> LOST = Set.of(AppointmentStatus.CANCELLED, AppointmentStatus.REJECTED,
            AppointmentStatus.NO_SHOW);
    /** Estados guardados de una visita: completada, o confirmada que ya ha terminado aunque aún no lo diga. */
    private static final Set<AppointmentStatus> MAYBE_VISIT = Set.of(AppointmentStatus.COMPLETED, AppointmentStatus.CONFIRMED);
    /** Citas por venir que cuentan como «ya tiene cita» en «Clientes a recuperar». */
    private static final Set<AppointmentStatus> UPCOMING = Set.of(AppointmentStatus.CONFIRMED, AppointmentStatus.PENDING,
            AppointmentStatus.PROPOSED);
    private static final String FIRST_MONTH_TEXT = "Primer mes con Cuquora: aún no hay con qué comparar";

    private final AppointmentRepository appointments;
    private final ProductSaleRepository sales;
    private final UserRepository users;
    private final CenterService centerService;
    private final OpeningHoursService openingHours;
    private final WorkerHoursService workerHours;
    private final AgendaBlockRepository blocks;
    private final ReviewRepository reviews;
    private final Clock clock;

    public AnalyticsService(AppointmentRepository appointments, ProductSaleRepository sales, UserRepository users,
                            CenterService centerService, OpeningHoursService openingHours, WorkerHoursService workerHours,
                            AgendaBlockRepository blocks, ReviewRepository reviews, Clock clock) {
        this.openingHours = openingHours;
        this.workerHours = workerHours;
        this.blocks = blocks;
        this.reviews = reviews;
        this.appointments = appointments;
        this.sales = sales;
        this.users = users;
        this.centerService = centerService;
        this.clock = clock;
    }

    public static int normalizeMonths(Integer months) {
        return months != null && PERIOD_OPTIONS.contains(months) ? months : DEFAULT_MONTHS;
    }

    /** Últimos {@code months} meses; las cifras de arriba son el mes en curso frente al mismo tramo del anterior. */
    public AnalyticsReport reportFor(Long centerId, int months) {
        Center center = centerService.getCenterById(centerId);
        LocalDateTime now = CenterClock.now(clock, center);
        Origin origin = origin(center, now);
        YearMonth currentMonth = YearMonth.from(now);
        YearMonth firstMonth = currentMonth.minusMonths(months - 1L);
        Window period = new Window(firstMonth.atDay(1).atStartOfDay(), now);

        // Este mes hasta hoy frente al mismo tramo del mes anterior (no frente al mes entero, que aún no ha acabado)
        LocalDateTime monthStart = currentMonth.atDay(1).atStartOfDay();
        Window current = new Window(monthStart, now);
        Window previous = currentMonth.minusMonths(1).isBefore(origin.start()) ? null : previousMonthSpan(now);

        // Solo se leen las citas y ventas de los meses que se enseñan, del tramo con el que se comparan y de lo que
        // queda de este mes (lo ya reservado)
        LocalDateTime from = min(period.from(), previous == null ? current.from() : previous.from());
        CenterData data = load(center, now, origin, from, currentMonth.plusMonths(1).atDay(1).atStartOfDay());

        LocalDateTime monthEnd = currentMonth.atEndOfMonth().atTime(LocalTime.MAX);
        List<Appointment> bookedRestOfMonth = data.all().stream()
                .filter(a -> a.statusAt(now) == AppointmentStatus.CONFIRMED)
                .filter(a -> a.getDateTime().isAfter(now) && !a.getDateTime().isAfter(monthEnd))
                .toList();

        return build(data, new View(
                months, null, null, null,
                monthHeadline(currentMonth),
                previous == null ? null : monthComparisonLabel(previous),
                null,
                FIRST_MONTH_TEXT,
                "Últimos " + months + " meses",
                null, null,
                period, current, previous, null,
                firstMonth, currentMonth, false,
                bookedRestOfMonth.size(), bookedRestOfMonth.stream().mapToDouble(AnalyticsService::price).sum(),
                true));
    }

    /**
     * Un año entero (o hasta hoy, si es el actual) frente al anterior. Solo se puede ir hacia atrás mientras haya
     * datos: el primer año es el del primer mes con Cuquora. Si el año anterior empezó a medias, se comparan solo
     * los meses que hay en los dos.
     */
    public AnalyticsReport yearReportFor(Long centerId, Integer requestedYear) {
        Center center = centerService.getCenterById(centerId);
        LocalDateTime now = CenterClock.now(clock, center);
        Origin origin = origin(center, now);
        YearMonth start = origin.start();
        int firstYear = start.getYear();
        int currentYear = now.getYear();
        int year = requestedYear == null ? currentYear : Math.max(firstYear, Math.min(currentYear, requestedYear));

        LocalDateTime yearStart = LocalDate.of(year, 1, 1).atStartOfDay();
        LocalDateTime yearEnd = year == currentYear ? now : LocalDate.of(year, 12, 31).atTime(LocalTime.MAX);
        Window period = new Window(yearStart, yearEnd);

        Window current = period;
        Window previous = null;
        String comparisonNote = null;
        if (year - 1 >= firstYear) {
            LocalDateTime startOfData = start.atDay(1).atStartOfDay();
            LocalDateTime previousFrom = max(yearStart.minusYears(1), startOfData);
            LocalDateTime previousTo = yearEnd.minusYears(1);
            if (!previousFrom.isAfter(previousTo)) {
                previous = new Window(previousFrom, previousTo);
                current = new Window(previousFrom.plusYears(1), yearEnd);
                if (previousFrom.isAfter(yearStart.minusYears(1))) {
                    comparisonNote = "Solo se comparan los meses que hay en los dos años: el centro empezó con Cuquora en "
                            + monthName(start).toLowerCase(ES) + " de " + start.getYear() + ".";
                }
            }
        }

        // El año pedido y el anterior (el gráfico pone cada mes junto al mismo mes del año antes); del año en curso,
        // hasta el final del mes de hoy
        YearMonth lastLoaded = year == currentYear ? YearMonth.from(now) : YearMonth.of(year, 12);
        CenterData data = load(center, now, origin, yearStart.minusYears(1), lastLoaded.plusMonths(1).atDay(1).atStartOfDay());

        return build(data, new View(
                0, year,
                year - 1 >= firstYear ? year - 1 : null,
                year + 1 <= currentYear ? year + 1 : null,
                year == currentYear ? year + " hasta hoy" : "Año " + year,
                previous == null ? null : "Comparado con " + spanLabel(previous),
                comparisonNote,
                "Primer año con Cuquora: aún no hay con qué comparar",
                year == currentYear ? "Año " + year + " hasta hoy" : "Año " + year,
                String.valueOf(year), String.valueOf(year - 1),
                period, current, previous, previous == null ? null : current,
                YearMonth.of(year, 1), YearMonth.of(year, 12), true,
                0, 0,
                year == currentYear));
    }

    /**
     * Las tres cifras del resumen del mes del panel del dueño (ingresos, visitas y clientes nuevos del mes en curso
     * frente al mismo tramo del anterior): las mismas que las tres primeras de {@link #reportFor}, pero leyendo solo
     * esos dos meses y, de antes, la primera visita de sus clientes y la fecha del primer dato del centro.
     */
    public MonthSummary monthSummary(Long centerId) {
        Center center = centerService.getCenterById(centerId);
        LocalDateTime now = CenterClock.now(clock, center);
        YearMonth currentMonth = YearMonth.from(now);
        LocalDateTime monthStart = currentMonth.atDay(1).atStartOfDay();
        Window current = new Window(monthStart, now);
        // Hay mes anterior con el que comparar si el centro ya usaba Cuquora antes de este mes (ver origin)
        Window previous = usedBefore(center, now, monthStart) ? previousMonthSpan(now) : null;
        LocalDateTime from = previous == null ? monthStart : previous.from();

        List<AppointmentRow> visits = appointments.findVisitRows(centerId, MAYBE_VISIT, from, now).stream()
                .filter(visit -> visit.isVisitAt(now))
                .toList();
        Map<Long, LocalDateTime> firstVisit = firstVisitOf(centerId, now, from, visits);

        MainFigures shown = mainFigures(centerId, visits, firstVisit, current);
        MainFigures before = previous == null ? null : mainFigures(centerId, visits, firstVisit, previous);
        return new MonthSummary(monthHeadline(currentMonth),
                previous == null ? null : monthComparisonLabel(previous),
                FIRST_MONTH_TEXT,
                mainKpis(shown, before != null ? before : shown, before != null));
    }

    /** Ingresos, visitas y clientes nuevos de {@code window} con las visitas ya leídas y lo vendido en ese tramo. */
    private MainFigures mainFigures(Long centerId, List<AppointmentRow> visits, Map<Long, LocalDateTime> firstVisit,
                                    Window window) {
        double revenue = 0;
        int count = 0;
        Set<Long> newClients = new HashSet<>();
        for (AppointmentRow visit : visits) {
            if (window.contains(visit.dateTime())) {
                revenue += visit.amount();
                count++;
                if (window.contains(firstVisit.get(visit.clientId()))) {
                    newClients.add(visit.clientId());
                }
            }
        }
        Double sold = sales.sumAmount(centerId, window.from(), window.to());
        return new MainFigures(revenue + (sold != null ? sold : 0), count, newClients.size());
    }

    /**
     * Primera visita en el centro de cada cliente de {@code visits} (las de desde {@code from}), con todo su historial:
     * la completada más antigua, agrupada en la base de datos, y las confirmadas anteriores que ya han terminado aunque el
     * programador aún no las haya marcado.
     */
    private Map<Long, LocalDateTime> firstVisitOf(Long centerId, LocalDateTime now, LocalDateTime from,
                                                  List<AppointmentRow> visits) {
        Map<Long, LocalDateTime> first = new HashMap<>();
        visits.forEach(visit -> first.merge(visit.clientId(), visit.dateTime(), AnalyticsService::min));
        if (first.isEmpty()) {
            return first;
        }
        for (Object[] row : appointments.firstDateByClient(centerId, first.keySet(), Set.of(AppointmentStatus.COMPLETED))) {
            first.merge((Long) row[0], (LocalDateTime) row[1], AnalyticsService::min);
        }
        for (AppointmentRow visit : appointments.findVisitRowsBefore(centerId, Set.of(AppointmentStatus.CONFIRMED), from)) {
            if (first.containsKey(visit.clientId()) && visit.isVisitAt(now)) {
                first.merge(visit.clientId(), visit.dateTime(), AnalyticsService::min);
            }
        }
        return first;
    }

    /**
     * Primer mes con Cuquora: el del alta del centro o, si es anterior (centros demo o migrados), el de su primera cita
     * o venta. Lo leen dos consultas agregadas, sin cargar el historial.
     */
    private Origin origin(Center center, LocalDateTime now) {
        LocalDateTime first = center.getRegisteredAt() != null ? center.getRegisteredAt() : now;
        LocalDateTime firstAppointment = appointments.findFirstDateTime(center.getId());
        LocalDateTime firstSale = sales.findFirstSoldAt(center.getId());
        if (firstAppointment != null) {
            first = min(first, firstAppointment);
        }
        if (firstSale != null) {
            first = min(first, firstSale);
        }
        return new Origin(YearMonth.from(first), firstSale != null);
    }

    /** El primer momento con Cuquora (ver {@link #origin}) es anterior a {@code moment}, con las menos consultas posibles. */
    private boolean usedBefore(Center center, LocalDateTime now, LocalDateTime moment) {
        LocalDateTime registered = center.getRegisteredAt() != null ? center.getRegisteredAt() : now;
        if (registered.isBefore(moment)) {
            return true;
        }
        LocalDateTime firstAppointment = appointments.findFirstDateTime(center.getId());
        if (firstAppointment != null && firstAppointment.isBefore(moment)) {
            return true;
        }
        LocalDateTime firstSale = sales.findFirstSoldAt(center.getId());
        return firstSale != null && firstSale.isBefore(moment);
    }

    /** El mismo tramo del mes anterior: del día 1 al de hoy, hasta esta hora. */
    private static Window previousMonthSpan(LocalDateTime now) {
        LocalDateTime monthStart = YearMonth.from(now).atDay(1).atStartOfDay();
        return new Window(monthStart.minusMonths(1), now.minusMonths(1));
    }

    private static String monthHeadline(YearMonth month) {
        return monthName(month) + " hasta hoy";
    }

    private static String monthComparisonLabel(Window previous) {
        return "Comparado con el " + dayRange(previous);
    }

    private AnalyticsReport build(CenterData data, View view) {
        Window period = view.period();
        PeriodFigures shown = figures(data, view.current());
        PeriodFigures before = view.previous() == null ? null : figures(data, view.previous());
        Occupancy periodOccupancy = occupancy(data, period);
        List<Kpi> kpis = kpis(shown, before);

        List<Appointment> periodVisits = visitsIn(data, period);
        List<ProductSale> periodSales = salesIn(data, period);
        // Las diferencias de los listados se calculan sobre los tramos comparables (en el caso normal, el mismo periodo)
        List<Appointment> comparedVisits = view.previous() == null ? null : visitsIn(data, view.current());
        List<Appointment> previousVisits = view.previous() == null ? null : visitsIn(data, view.previous());
        List<ProductSale> comparedSales = view.previous() == null ? null : salesIn(data, view.current());
        List<ProductSale> previousSales = view.previous() == null ? null : salesIn(data, view.previous());

        List<MonthPoint> monthly = monthly(data, view.firstMonth(), view.lastMonth(), view.withPreviousYear());
        double maxRevenue = monthly.stream()
                .flatMap(p -> Stream.of(p.revenue(), p.previousRevenue() == null ? 0 : p.previousRevenue()))
                .mapToDouble(Double::doubleValue).max().orElse(0);
        int maxVisits = monthly.stream()
                .flatMap(p -> Stream.of(p.visits(), p.previousVisits() == null ? 0 : p.previousVisits()))
                .mapToInt(Integer::intValue).max().orElse(0);
        double periodRevenue = periodVisits.stream().mapToDouble(AnalyticsService::price).sum()
                + periodSales.stream().mapToDouble(AnalyticsService::amount).sum();

        ChangeBreakdown changes = view.changeWindow() == null || before == null ? null
                : changes(shown, before, comparedVisits, previousVisits);
        LocalDateTime sourcesSince = appointments.findFirstSourcedRequest(data.centerId());
        List<SourceRow> sources = sources(data, period, view.current(), view.previous(), sourcesSince);

        return new AnalyticsReport(
                view.months(), view.year() != null, view.year(), view.previousYear(), view.nextYear(),
                view.headline(), view.comparisonLabel(), view.comparisonNote(), view.noComparisonText(),
                view.periodLabel(), view.currentSeriesLabel(), view.previousSeriesLabel(),
                monthName(data.start()).toLowerCase(ES) + " de " + data.start().getYear(),
                kpis,
                view.bookedRestOfMonth(), view.bookedRevenueRestOfMonth(),
                monthly, maxRevenue, maxVisits,
                periodVisits.size(), periodRevenue,
                (int) periodVisits.stream().map(a -> a.getClient().getId()).distinct().count(),
                (int) data.firstVisit().values().stream().filter(period::contains).count(),
                changes,
                topClients(periodVisits, periodSales),
                view.showWinBack() ? clientsToWinBack(data) : List.of(),
                view.showWinBack(),
                treatmentRanking(periodVisits, comparedVisits, previousVisits),
                productRanking(periodSales, comparedSales, previousSales),
                team(data, period, periodVisits, comparedVisits, previousVisits, periodOccupancy),
                weekdays(periodVisits),
                busiestHour(periodVisits),
                periodOccupancy.share(),
                sources,
                sources.stream().mapToInt(SourceRow::count).sum(),
                sourcesSince == null ? null : dayLabel(sourcesSince.toLocalDate()),
                sourcesSince != null && period.from().isBefore(sourcesSince),
                data.hasData());
    }

    /**
     * Lo que necesita una vista de «Análisis». Las citas y ventas, enteras, solo de [{@code from}, {@code to}): los
     * meses que se enseñan y el tramo con el que se comparan. Del resto del historial solo hace falta, por cliente,
     * cuántas visitas tiene, la primera y la última y lo que ha dejado («cliente nuevo», «clientes a recuperar»), y
     * eso lo agrupa la base de datos.
     */
    private CenterData load(Center center, LocalDateTime now, Origin origin, LocalDateTime from, LocalDateTime to) {
        Long centerId = center.getId();
        List<Appointment> all = appointments.findByCenterIdAndDateTimeGreaterThanEqualAndDateTimeLessThanOrderByDateTimeDesc(
                centerId, from, to);
        List<ProductSale> centerSales = sales.findByCenterIdAndSoldAtGreaterThanEqualAndSoldAtLessThanOrderByIdAsc(
                centerId, from, to);
        List<Appointment> visits = all.stream()
                .filter(a -> a.statusAt(now) == AppointmentStatus.COMPLETED && a.getClient() != null)
                .sorted(Comparator.comparing(Appointment::getDateTime))
                .toList();

        Map<Long, ClientHistory> history = clientHistory(centerId, now);
        Map<Long, LocalDateTime> firstVisit = new HashMap<>();
        history.forEach((clientId, client) -> firstVisit.put(clientId, client.firstVisit()));
        // Por si una cita ha cambiado entre una consulta y otra: cada visita leída tiene su primera visita
        visits.forEach(visit -> firstVisit.merge(visit.getClient().getId(), visit.getDateTime(), AnalyticsService::min));
        boolean hasData = !history.isEmpty() || origin.hasSales();

        LocalDateTime startOfData = origin.start().atDay(1).atStartOfDay();
        Map<BookingSource, List<LocalDateTime>> sourced = new EnumMap<>(BookingSource.class);
        for (Object[] row : appointments.findSourcesRequestedBetween(centerId, from, to)) {
            sourced.computeIfAbsent((BookingSource) row[0], s -> new ArrayList<>()).add((LocalDateTime) row[1]);
        }
        return new CenterData(centerId, now, all, visits, centerSales, firstVisit, history, sourced, hasData, origin.start(),
                center.getCabins() != null ? Math.max(1, center.getCabins()) : 1,
                openingHours.forCenter(centerId), workerHours.forCenter(centerId),
                users.findByCenterIdAndRole(centerId, Role.WORKER),
                blocks.findByCenterIdAndEndsAtAfterAndStartsAtBeforeOrderByStartsAtAsc(centerId,
                        max(startOfData, from), now));
    }

    /**
     * Visitas de cada cliente en todo el historial del centro: las completadas, agrupadas en la base de datos, más las
     * confirmadas que ya han terminado y el programador aún no ha marcado (normalmente ninguna).
     */
    private Map<Long, ClientHistory> clientHistory(Long centerId, LocalDateTime now) {
        Map<Long, ClientHistory> history = new HashMap<>();
        for (Object[] row : appointments.summarizeByClient(centerId, AppointmentStatus.COMPLETED)) {
            Long clientId = (Long) row[0];
            history.put(clientId, new ClientHistory(clientId, (String) row[1], row[2] != null,
                    ((Number) row[3]).intValue(), (LocalDateTime) row[4], (LocalDateTime) row[5],
                    row[6] != null ? ((Number) row[6]).doubleValue() : 0));
        }
        List<AppointmentRow> unmarked = appointments.findVisitRowsBefore(centerId, Set.of(AppointmentStatus.CONFIRMED), now)
                .stream()
                .filter(visit -> visit.isVisitAt(now))
                .toList();
        if (unmarked.isEmpty()) {
            return history;
        }
        Set<Long> unknown = new HashSet<>();
        unmarked.forEach(visit -> {
            if (!history.containsKey(visit.clientId())) {
                unknown.add(visit.clientId());
            }
        });
        Map<Long, User> clients = new HashMap<>();
        users.findAllById(unknown).forEach(client -> clients.put(client.getId(), client));
        for (AppointmentRow visit : unmarked) {
            ClientHistory known = history.get(visit.clientId());
            if (known == null) {
                User client = clients.get(visit.clientId());
                known = new ClientHistory(visit.clientId(), client != null ? client.getName() : null,
                        client != null && client.isDeleted(), 0, visit.dateTime(), visit.dateTime(), 0);
            }
            history.put(visit.clientId(), known.plus(visit));
        }
        return history;
    }

    private static List<Kpi> kpis(PeriodFigures shown, PeriodFigures before) {
        PeriodFigures base = before != null ? before : shown;
        boolean compare = before != null;
        List<Kpi> kpis = new ArrayList<>(mainKpis(shown.main(), base.main(), compare));
        kpis.addAll(List.of(
                Kpi.of("Ticket medio", "lucide-receipt", shown.averageTicket(), base.averageTicket(), Format.MONEY, true, compare),
                Kpi.of("Ocupación de la agenda", "lucide-gauge", shown.occupancy(), base.occupancy(), Format.PERCENT, true, compare),
                Kpi.of("Clientes atendidos", "lucide-users", shown.clients(), base.clients(), Format.NUMBER, true, compare),
                Kpi.of("Visitas de clientes que repiten", "lucide-repeat", shown.returningShare(), base.returningShare(), Format.PERCENT, true, compare),
                Kpi.of("Anuladas, rechazadas o no vino", "lucide-calendar-x-2", shown.cancelledShare(), base.cancelledShare(), Format.PERCENT, false, compare)));
        return List.copyOf(kpis);
    }

    /** Las tres primeras cifras: las de «Análisis» y las del resumen del mes del panel del dueño. */
    private static List<Kpi> mainKpis(MainFigures shown, MainFigures base, boolean compare) {
        return List.of(
                Kpi.of("Ingresos", "lucide-wallet", shown.revenue(), base.revenue(), Format.MONEY, true, compare),
                Kpi.of("Visitas", "lucide-calendar-check-2", shown.visits(), base.visits(), Format.NUMBER, true, compare),
                Kpi.of("Clientes nuevos", "lucide-user-plus", shown.newClients(), base.newClients(), Format.NUMBER, true, compare));
    }

    private static PeriodFigures figures(CenterData data, Window window) {
        Occupancy occupancy = occupancy(data, window);
        List<Appointment> inWindow = visitsIn(data, window);
        double revenue = inWindow.stream().mapToDouble(AnalyticsService::price).sum()
                + salesIn(data, window).stream().mapToDouble(AnalyticsService::amount).sum();
        int newClients = (int) data.firstVisit().values().stream().filter(window::contains).count();
        int returningVisits = (int) inWindow.stream().filter(a -> !isFirstVisit(data, a)).count();

        // Solo cuentan las citas que llegaron a decidirse; las solicitudes y propuestas abiertas aún no son nada
        int decided = 0;
        int lost = 0;
        for (Appointment appointment : data.all()) {
            AppointmentStatus status = appointment.statusAt(data.now());
            if (!window.contains(appointment.getDateTime()) || status.isOpen()) {
                continue;
            }
            decided++;
            if (LOST.contains(status)) {
                lost++;
            }
        }
        return new PeriodFigures(revenue, inWindow.size(), newClients,
                inWindow.isEmpty() ? 0 : revenue / inWindow.size(),
                inWindow.isEmpty() ? 0 : 100.0 * returningVisits / inWindow.size(),
                decided == 0 ? 0 : 100.0 * lost / decided,
                (int) inWindow.stream().map(a -> a.getClient().getId()).distinct().count(),
                occupancy.share() == null ? 0 : occupancy.share());
    }

    /**
     * Tiempo con cita frente al que se podía atender en {@code window} (ver la nota de la clase), en total y por
     * profesional. Las franjas que aún no han terminado no cuentan.
     */
    static Occupancy occupancy(CenterData data, Window window) {
        OpeningHours hours = data.hours();
        int slot = hours.slotMinutes();
        long capacity = 0;
        Map<Long, Long> onDuty = new HashMap<>();
        for (LocalDate day = window.from().toLocalDate(); !day.isAfter(window.to().toLocalDate()); day = day.plusDays(1)) {
            for (OpeningHours.Period period : hours.periodsOn(day)) {
                for (int minute = period.opensMinute(); minute + slot <= period.closesMinute(); minute += slot) {
                    LocalDateTime start = day.atStartOfDay().plusMinutes(minute);
                    LocalDateTime end = start.plusMinutes(slot);
                    if (start.isBefore(window.from()) || end.isAfter(window.to()) || closed(data, start, end)) {
                        continue;
                    }
                    int working = 0;
                    for (User worker : data.team()) {
                        if (works(data, worker.getId(), start, end)) {
                            working++;
                            onDuty.merge(worker.getId(), (long) slot, Long::sum);
                        }
                    }
                    capacity += (long) Math.min(data.cabins(), working) * slot;
                }
            }
        }
        long booked = 0;
        Map<Long, Long> bookedByWorker = new HashMap<>();
        for (Appointment appointment : data.all()) {
            if (!OCCUPYING.contains(appointment.statusAt(data.now())) || !window.contains(appointment.getDateTime())
                    || appointment.getTreatment() == null) {
                continue;
            }
            long minutes = appointment.getDurationMinutes();
            booked += minutes;
            if (appointment.getWorker() != null) {
                bookedByWorker.merge(appointment.getWorker().getId(), minutes, Long::sum);
            }
        }
        Map<Long, Integer> byWorker = new HashMap<>();
        onDuty.forEach((workerId, minutes) -> byWorker.put(workerId, share(bookedByWorker.getOrDefault(workerId, 0L), minutes)));
        return new Occupancy(capacity == 0 ? null : share(booked, capacity), byWorker);
    }

    private static boolean closed(CenterData data, LocalDateTime start, LocalDateTime end) {
        return data.blocks().stream().anyMatch(b -> b.isWholeCenter() && b.overlaps(start, end));
    }

    /** El profesional trabaja en la franja: dentro de su horario (si tiene uno propio) y sin un bloqueo suyo. */
    private static boolean works(CenterData data, Long workerId, LocalDateTime start, LocalDateTime end) {
        OpeningHours own = data.workerHours().get(workerId);
        if (own != null && !own.covers(start, end)) {
            return false;
        }
        return data.blocks().stream().noneMatch(b -> !b.isWholeCenter() && b.getWorker() != null
                && workerId.equals(b.getWorker().getId()) && b.overlaps(start, end));
    }

    /** Porcentaje entero, como mucho 100 (una cita puesta fuera de horario no debe pasar del lleno). */
    private static int share(long part, long whole) {
        return whole <= 0 ? 0 : (int) Math.min(100, Math.round(100.0 * part / whole));
    }

    /**
     * Un punto por mes. Los meses anteriores al primer mes con Cuquora y los que aún no han llegado no tienen datos
     * (no son meses a cero). Con {@code withPreviousYear}, cada mes lleva también el mismo mes del año anterior.
     */
    private static List<MonthPoint> monthly(CenterData data, YearMonth first, YearMonth last, boolean withPreviousYear) {
        Map<YearMonth, MonthTotals> totals = new HashMap<>();
        for (Appointment visit : data.visits()) {
            MonthTotals month = totals.computeIfAbsent(YearMonth.from(visit.getDateTime()), m -> new MonthTotals());
            month.treatments += price(visit);
            if (isFirstVisit(data, visit)) {
                month.newVisits++;
            } else {
                month.returningVisits++;
            }
        }
        for (ProductSale sale : data.sales()) {
            totals.computeIfAbsent(YearMonth.from(sale.getSoldAt()), m -> new MonthTotals()).products += amount(sale);
        }

        YearMonth currentMonth = YearMonth.from(data.now());
        List<MonthPoint> points = new ArrayList<>();
        for (YearMonth month = first; !month.isAfter(last); month = month.plusMonths(1)) {
            String emptyNote = null;
            if (month.isBefore(data.start())) {
                emptyNote = "Sin datos: el centro aún no usaba Cuquora";
            } else if (month.isAfter(currentMonth)) {
                emptyNote = "Todavía no ha llegado";
            }
            MonthTotals values = emptyNote == null ? totals.getOrDefault(month, new MonthTotals()) : new MonthTotals();
            YearMonth sameMonthBefore = month.minusYears(1);
            MonthTotals previous = withPreviousYear && !sameMonthBefore.isBefore(data.start())
                    ? totals.getOrDefault(sameMonthBefore, new MonthTotals())
                    : null;
            points.add(new MonthPoint(shortMonthName(month), monthName(month) + " " + month.getYear(),
                    values.treatments + values.products, values.treatments, values.products,
                    values.newVisits + values.returningVisits, values.newVisits, values.returningVisits,
                    emptyNote, month.equals(data.start()),
                    previous == null ? null : previous.treatments + previous.products,
                    previous == null ? null : previous.newVisits + previous.returningVisits));
        }
        return points;
    }

    /**
     * Por qué cambian los ingresos: visitas por ticket medio, qué clientes han dejado de venir y qué tratamientos
     * suben o bajan. Siempre sobre los dos tramos comparables.
     */
    private static ChangeBreakdown changes(PeriodFigures now, PeriodFigures before, List<Appointment> currentVisits,
                                           List<Appointment> previousVisits) {
        Integer revenueChange = percentChange(now.revenue(), before.revenue());
        Integer visitsChange = percentChange(now.visits(), before.visits());
        Integer ticketChange = percentChange(now.averageTicket(), before.averageTicket());

        Set<Long> currentClients = new HashSet<>();
        currentVisits.forEach(v -> currentClients.add(v.getClient().getId()));
        Map<Long, ClientAccumulator> previousClients = new LinkedHashMap<>();
        for (Appointment visit : previousVisits) {
            ClientAccumulator acc = previousClients.computeIfAbsent(visit.getClient().getId(), id -> new ClientAccumulator(visit.getClient()));
            acc.visits++;
            acc.spent += price(visit);
            acc.lastVisit = max(acc.lastVisit, visit.getDateTime());
        }
        int returning = (int) previousClients.keySet().stream().filter(currentClients::contains).count();
        List<ClientRow> lost = previousClients.values().stream()
                .filter(c -> !currentClients.contains(c.client.getId()))
                .sorted(Comparator.comparingDouble((ClientAccumulator c) -> c.spent).reversed())
                .map(c -> new ClientRow(cardId(c.client), c.client.getName(), c.visits, c.spent,
                        c.lastVisit.toLocalDate(), null, null))
                .toList();
        int gained = (int) currentClients.stream().filter(id -> !previousClients.containsKey(id)).count();

        Map<String, Integer> treatmentsNow = countByTreatment(currentVisits);
        Map<String, Integer> treatmentsBefore = countByTreatment(previousVisits);
        Set<String> names = new HashSet<>(treatmentsNow.keySet());
        names.addAll(treatmentsBefore.keySet());
        List<DiffRow> diffs = names.stream()
                .map(name -> new DiffRow(name, treatmentsBefore.getOrDefault(name, 0), treatmentsNow.getOrDefault(name, 0)))
                .filter(row -> row.diff() != 0)
                .toList();
        List<DiffRow> drops = diffs.stream().filter(r -> r.diff() < 0)
                .sorted(Comparator.comparingInt(DiffRow::diff).thenComparing(DiffRow::name)).limit(CHANGE_LIST_SIZE).toList();
        List<DiffRow> gains = diffs.stream().filter(r -> r.diff() > 0)
                .sorted(Comparator.comparingInt(DiffRow::diff).reversed().thenComparing(DiffRow::name)).limit(CHANGE_LIST_SIZE).toList();

        return new ChangeBreakdown(revenueChange, visitsChange, ticketChange,
                verdict(revenueChange, visitsChange, ticketChange),
                returning, lost.size(), gained, lost.stream().limit(CHANGE_LIST_SIZE + 2).toList(), drops, gains);
    }

    /** Una frase que dice qué pesa más en el cambio de ingresos: cuánta gente viene o cuánto deja cada visita. */
    public static String verdict(Integer revenue, Integer visits, Integer ticket) {
        if (revenue == null) {
            return null;
        }
        if (revenue == 0) {
            return "Los ingresos están igual que en el mismo tramo del año anterior.";
        }
        String direction = revenue > 0 ? "suben" : "bajan";
        int v = visits == null ? 0 : visits;
        int t = ticket == null ? 0 : ticket;
        String driver = Math.abs(v) >= Math.abs(t)
                ? (v > 0 ? "viene más gente" : v < 0 ? "viene menos gente" : "cada visita deja " + (t > 0 ? "más" : "menos"))
                : (t > 0 ? "cada visita deja más dinero" : "cada visita deja menos dinero");
        return "Los ingresos " + direction + " un " + Math.abs(revenue) + " %, sobre todo porque " + driver + ".";
    }

    private static Map<String, Integer> countByTreatment(List<Appointment> visits) {
        Map<String, Integer> counts = new HashMap<>();
        visits.forEach(v -> counts.merge(v.getTreatment().getName(), 1, Integer::sum));
        return counts;
    }

    /** Id para enlazar a la ficha, o nulo si el cliente ha borrado su cuenta (sigue contando, pero sin enlace). */
    private static Long cardId(User client) {
        return client.isDeleted() ? null : client.getId();
    }

    private static List<ClientRow> topClients(List<Appointment> periodVisits, List<ProductSale> periodSales) {
        Map<Long, ClientAccumulator> byClient = new HashMap<>();
        for (Appointment visit : periodVisits) {
            ClientAccumulator acc = byClient.computeIfAbsent(visit.getClient().getId(), id -> new ClientAccumulator(visit.getClient()));
            acc.visits++;
            acc.spent += price(visit);
            acc.lastVisit = max(acc.lastVisit, visit.getDateTime());
        }
        for (ProductSale sale : periodSales) {
            ClientAccumulator acc = byClient.get(sale.getClient().getId());
            if (acc != null) {
                acc.spent += amount(sale);
            }
        }
        return byClient.values().stream()
                .sorted(Comparator.comparingInt((ClientAccumulator c) -> c.visits).reversed()
                        .thenComparing(Comparator.comparingDouble((ClientAccumulator c) -> c.spent).reversed()))
                .limit(CLIENT_LIST_SIZE)
                .map(c -> new ClientRow(cardId(c.client), c.client.getName(), c.visits, c.spent,
                        c.lastVisit.toLocalDate(), null, null))
                .toList();
    }

    /**
     * Clientes que venían a menudo (dos visitas o más) y llevan mucho sin venir ni tener cita: los que conviene llamar.
     * «Mucho» es el doble de lo que suele tardar en volver, y nunca menos de {@link #MIN_DAYS_AWAY} días. Sale del
     * historial agrupado por cliente ({@link #clientHistory}), no de las citas del periodo.
     */
    private List<ClientRow> clientsToWinBack(CenterData data) {
        LocalDateTime now = data.now();
        Set<Long> withUpcoming = new HashSet<>(appointments.findClientIdsWithAppointmentsAfter(data.centerId(), now, UPCOMING));
        List<ClientRow> rows = new ArrayList<>();
        data.history().values().stream()
                // Quien ha borrado su cuenta no se puede recuperar: ya no hay forma de llamarle
                .filter(client -> client.visits() >= 2 && !withUpcoming.contains(client.clientId()) && !client.deleted())
                // A igual gasto, primero quien empezó a venir antes (el orden de siempre)
                .sorted(Comparator.comparingLong((ClientHistory client) -> Math.round(client.spent() * 100)).reversed()
                        .thenComparing(ClientHistory::firstVisit)
                        .thenComparing(ClientHistory::clientId))
                .forEach(client -> {
                    long usualGap = Duration.between(client.firstVisit(), client.lastVisit()).toDays() / (client.visits() - 1);
                    long daysAway = ChronoUnit.DAYS.between(client.lastVisit().toLocalDate(), now.toLocalDate());
                    if (rows.size() < CLIENT_LIST_SIZE && daysAway >= Math.max(MIN_DAYS_AWAY, 2 * usualGap)) {
                        rows.add(new ClientRow(client.clientId(), client.name(), client.visits(), client.spent(),
                                client.lastVisit().toLocalDate(), daysAway, Math.max(1, usualGap)));
                    }
                });
        return rows;
    }

    private static List<RankRow> treatmentRanking(List<Appointment> periodVisits, List<Appointment> compared,
                                                  List<Appointment> previous) {
        return ranking(treatmentTotals(periodVisits),
                compared == null ? null : treatmentTotals(compared),
                previous == null ? null : treatmentTotals(previous));
    }

    private static Map<String, double[]> treatmentTotals(List<Appointment> visits) {
        Map<String, double[]> byName = new HashMap<>();
        for (Appointment visit : visits) {
            double[] values = byName.computeIfAbsent(visit.getTreatment().getName(), name -> new double[2]);
            values[0]++;
            values[1] += price(visit);
        }
        return byName;
    }

    private static List<RankRow> productRanking(List<ProductSale> periodSales, List<ProductSale> compared,
                                                List<ProductSale> previous) {
        return ranking(productTotals(periodSales),
                compared == null ? null : productTotals(compared),
                previous == null ? null : productTotals(previous));
    }

    private static Map<String, double[]> productTotals(List<ProductSale> productSales) {
        Map<String, double[]> byName = new HashMap<>();
        for (ProductSale sale : productSales) {
            double[] values = byName.computeIfAbsent(sale.getProduct().getName(), name -> new double[2]);
            values[0] += sale.getQuantity();
            values[1] += amount(sale);
        }
        return byName;
    }

    /** {@code compared}/{@code previous}: totales de los tramos comparables, para la diferencia (null = sin comparar). */
    private static List<RankRow> ranking(Map<String, double[]> byName, Map<String, double[]> compared,
                                         Map<String, double[]> previous) {
        double top = byName.values().stream().mapToDouble(v -> v[0]).max().orElse(0);
        return byName.entrySet().stream()
                .sorted(Comparator.comparingDouble((Map.Entry<String, double[]> e) -> e.getValue()[0]).reversed()
                        .thenComparing(e -> -e.getValue()[1]))
                .limit(RANKING_SIZE)
                .map(e -> new RankRow(e.getKey(), (int) e.getValue()[0], e.getValue()[1], percent(e.getValue()[0], top),
                        previous == null ? null
                                : (int) (compared.getOrDefault(e.getKey(), new double[2])[0]
                                        - previous.getOrDefault(e.getKey(), new double[2])[0])))
                .toList();
    }

    /**
     * Reservas pedidas desde la web en el periodo, por origen y de más a menos. La diferencia compara los tramos
     * comparables, pero solo si el anterior ya es de cuando se apuntaba el origen: si no, saldría a cero y parecería
     * que crece.
     */
    private static List<SourceRow> sources(CenterData data, Window period, Window compared, Window previous,
                                           LocalDateTime since) {
        Map<BookingSource, Integer> counts = sourceCounts(data, period);
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        int top = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        boolean compare = previous != null && since != null && !previous.from().isBefore(since);
        Map<BookingSource, Integer> comparedCounts = compare ? sourceCounts(data, compared) : Map.of();
        Map<BookingSource, Integer> previousCounts = compare ? sourceCounts(data, previous) : Map.of();
        return counts.entrySet().stream()
                .sorted(Map.Entry.<BookingSource, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(e -> new SourceRow(e.getKey(), e.getValue(), percent(e.getValue(), total), percent(e.getValue(), top),
                        compare ? comparedCounts.getOrDefault(e.getKey(), 0) - previousCounts.getOrDefault(e.getKey(), 0) : null))
                .toList();
    }

    private static Map<BookingSource, Integer> sourceCounts(CenterData data, Window window) {
        Map<BookingSource, Integer> counts = new EnumMap<>(BookingSource.class);
        data.sourced().forEach((source, requests) -> {
            int inWindow = (int) requests.stream().filter(window::contains).count();
            if (inWindow > 0) {
                counts.put(source, inWindow);
            }
        });
        return counts;
    }

    private List<TeamRow> team(CenterData data, Window period, List<Appointment> periodVisits, List<Appointment> compared,
                               List<Appointment> previous, Occupancy occupancy) {
        Map<Long, Integer> visitsByWorker = visitsByWorker(periodVisits);
        Map<Long, Integer> comparedByWorker = compared == null ? null : visitsByWorker(compared);
        Map<Long, Integer> previousByWorker = previous == null ? null : visitsByWorker(previous);
        Map<Long, Double> revenueByWorker = new HashMap<>();
        Map<Long, Set<Long>> clientsByWorker = new HashMap<>();
        for (Appointment visit : periodVisits) {
            if (visit.getWorker() != null) {
                revenueByWorker.merge(visit.getWorker().getId(), price(visit), Double::sum);
                clientsByWorker.computeIfAbsent(visit.getWorker().getId(), id -> new HashSet<>()).add(visit.getClient().getId());
            }
        }
        Map<Long, Integer> noShows = new HashMap<>();
        for (Appointment appointment : data.all()) {
            if (appointment.statusAt(data.now()) == AppointmentStatus.NO_SHOW && appointment.getWorker() != null
                    && period.contains(appointment.getDateTime())) {
                noShows.merge(appointment.getWorker().getId(), 1, Integer::sum);
            }
        }
        Map<Long, double[]> ratings = new HashMap<>();
        for (Object[] row : reviews.ratingByWorker(data.centerId(), period.from(), period.to())) {
            ratings.put((Long) row[0], new double[]{((Number) row[1]).doubleValue(), ((Number) row[2]).doubleValue()});
        }
        double top = revenueByWorker.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        return data.team().stream()
                .map(worker -> {
                    double revenue = revenueByWorker.getOrDefault(worker.getId(), 0.0);
                    int visits = visitsByWorker.getOrDefault(worker.getId(), 0);
                    double[] rating = ratings.get(worker.getId());
                    return new TeamRow(worker.getName(), visits,
                            clientsByWorker.getOrDefault(worker.getId(), Set.of()).size(), revenue, percent(revenue, top),
                            previousByWorker == null ? null
                                    : comparedByWorker.getOrDefault(worker.getId(), 0) - previousByWorker.getOrDefault(worker.getId(), 0),
                            visits == 0 ? 0 : revenue / visits,
                            occupancy.byWorker().get(worker.getId()),
                            noShows.getOrDefault(worker.getId(), 0),
                            rating == null ? null : rating[0],
                            rating == null ? 0 : (int) rating[1]);
                })
                .sorted(Comparator.comparingDouble(TeamRow::revenue).reversed().thenComparing(TeamRow::name))
                .toList();
    }

    private static Map<Long, Integer> visitsByWorker(List<Appointment> visits) {
        Map<Long, Integer> counts = new HashMap<>();
        visits.stream().filter(v -> v.getWorker() != null).forEach(v -> counts.merge(v.getWorker().getId(), 1, Integer::sum));
        return counts;
    }

    private static List<WeekdayRow> weekdays(List<Appointment> periodVisits) {
        Map<DayOfWeek, Integer> counts = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            counts.put(day, 0);
        }
        periodVisits.forEach(visit -> counts.merge(visit.getDateTime().getDayOfWeek(), 1, Integer::sum));
        int top = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        return counts.entrySet().stream()
                .map(e -> new WeekdayRow(capitalize(e.getKey().getDisplayName(TextStyle.FULL, ES)),
                        capitalize(e.getKey().getDisplayName(TextStyle.SHORT, ES)).replace(".", ""),
                        e.getValue(), percent(e.getValue(), top), top > 0 && e.getValue() == top))
                .toList();
    }

    /** Hora en punto en la que empiezan más visitas (null si no hay ninguna). */
    private static Integer busiestHour(List<Appointment> periodVisits) {
        Map<Integer, Integer> byHour = new HashMap<>();
        periodVisits.forEach(visit -> byHour.merge(visit.getDateTime().getHour(), 1, Integer::sum));
        return byHour.entrySet().stream()
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private static List<Appointment> visitsIn(CenterData data, Window window) {
        return data.visits().stream().filter(a -> window.contains(a.getDateTime())).toList();
    }

    private static List<ProductSale> salesIn(CenterData data, Window window) {
        return data.sales().stream().filter(s -> window.contains(s.getSoldAt())).toList();
    }

    private static boolean isFirstVisit(CenterData data, Appointment visit) {
        return !data.firstVisit().get(visit.getClient().getId()).isBefore(visit.getDateTime());
    }

    private static double price(Appointment appointment) {
        return appointment.getPrice() != null ? appointment.getPrice() : 0;
    }

    private static double amount(ProductSale sale) {
        return sale.getQuantity() * sale.getUnitPrice();
    }

    private static int percent(double value, double top) {
        return top <= 0 ? 0 : (int) Math.round(100 * value / top);
    }

    private static Integer percentChange(double value, double previous) {
        return previous == 0 ? null : (int) Math.round(100 * (value - previous) / previous);
    }

    private static LocalDateTime max(LocalDateTime a, LocalDateTime b) {
        return a == null || b.isAfter(a) ? b : a;
    }

    private static LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        return b == null || a.isBefore(b) ? a : b;
    }

    /** «15 dic de 2026». */
    private static String dayLabel(LocalDate day) {
        return day.getDayOfMonth() + " " + shortMonthName(YearMonth.from(day)) + " de " + day.getYear();
    }

    /** «1-18 sept», o «1 sept» el primer día del mes. */
    private static String dayRange(Window window) {
        int from = window.from().getDayOfMonth();
        int to = window.to().getDayOfMonth();
        return (from == to ? String.valueOf(from) : from + "-" + to) + " " + shortMonthName(YearMonth.from(window.from()));
    }

    /** «2025» si es el año entero; si no, «el 1 ago-18 oct de 2025». */
    private static String spanLabel(Window window) {
        LocalDate from = window.from().toLocalDate();
        LocalDate to = window.to().toLocalDate();
        if (from.getDayOfYear() == 1 && to.getMonthValue() == 12 && to.getDayOfMonth() == 31) {
            return String.valueOf(from.getYear());
        }
        return "el " + from.getDayOfMonth() + " " + shortMonthName(YearMonth.from(from)) + "-"
                + to.getDayOfMonth() + " " + shortMonthName(YearMonth.from(to)) + " de " + to.getYear();
    }

    private static String monthName(YearMonth month) {
        return capitalize(month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, ES));
    }

    private static String shortMonthName(YearMonth month) {
        return month.getMonth().getDisplayName(TextStyle.SHORT_STANDALONE, ES).replace(".", "");
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** Intervalo cerrado [from, to] en hora del centro. */
    record Window(LocalDateTime from, LocalDateTime to) {
        boolean contains(LocalDateTime moment) {
            return moment != null && !moment.isBefore(from) && !moment.isAfter(to);
        }
    }

    /**
     * Lo del centro que hace falta para una vista. {@code all}, {@code visits} y {@code sales}: solo los meses que se
     * leen (ver {@link #load}); {@code firstVisit} y {@code history}: todo el historial, por cliente; {@code sourced}:
     * cuándo se pidió cada reserva con origen de esos meses; {@code hasData}: alguna visita o venta en todo el
     * historial; {@code start}: primer mes con Cuquora.
     */
    record CenterData(Long centerId, LocalDateTime now, List<Appointment> all, List<Appointment> visits,
                      List<ProductSale> sales, Map<Long, LocalDateTime> firstVisit, Map<Long, ClientHistory> history,
                      Map<BookingSource, List<LocalDateTime>> sourced, boolean hasData, YearMonth start,
                      int cabins, OpeningHours hours, Map<Long, OpeningHours> workerHours, List<User> team,
                      List<AgendaBlock> blocks) {
    }

    /** Primer mes con Cuquora y si el centro ha vendido algo alguna vez. */
    private record Origin(YearMonth start, boolean hasSales) {
    }

    /** Visitas de un cliente en todo el historial del centro: cuántas, la primera y la última, y lo que ha dejado. */
    record ClientHistory(Long clientId, String name, boolean deleted, int visits, LocalDateTime firstVisit,
                         LocalDateTime lastVisit, double spent) {
        ClientHistory plus(AppointmentRow visit) {
            return new ClientHistory(clientId, name, deleted, visits + 1, min(firstVisit, visit.dateTime()),
                    max(lastVisit, visit.dateTime()), spent + visit.amount());
        }
    }

    /** {@code share}: % de ocupación del centro (null si no había nada que atender); {@code byWorker}: el de cada uno. */
    record Occupancy(Integer share, Map<Long, Integer> byWorker) {
    }

    /**
     * Qué enseña cada vista. {@code current}/{@code previous}: tramos de las cifras de arriba y de las diferencias
     * ({@code previous} null = sin comparación); {@code changeWindow} no nulo = se enseña «Qué ha cambiado».
     */
    private record View(int months, Integer year, Integer previousYear, Integer nextYear,
                        String headline, String comparisonLabel, String comparisonNote, String noComparisonText,
                        String periodLabel, String currentSeriesLabel, String previousSeriesLabel,
                        Window period, Window current, Window previous, Window changeWindow,
                        YearMonth firstMonth, YearMonth lastMonth, boolean withPreviousYear,
                        int bookedRestOfMonth, double bookedRevenueRestOfMonth, boolean showWinBack) {
    }

    private record PeriodFigures(double revenue, int visits, int newClients, double averageTicket,
                                 double returningShare, double cancelledShare, int clients, double occupancy) {
        MainFigures main() {
            return new MainFigures(revenue, visits, newClients);
        }
    }

    /** Ingresos, visitas y clientes nuevos de un tramo. */
    private record MainFigures(double revenue, int visits, int newClients) {
    }

    private static final class MonthTotals {
        private double treatments;
        private double products;
        private int newVisits;
        private int returningVisits;
    }

    private static final class ClientAccumulator {
        private final User client;
        private int visits;
        private double spent;
        private LocalDateTime lastVisit;

        private ClientAccumulator(User client) {
            this.client = client;
        }
    }

    public enum Format { MONEY, NUMBER, PERCENT }

    /**
     * Resumen del mes del panel del dueño: el titular («Diciembre hasta hoy»), con qué se compara (null si es el primer
     * mes con Cuquora: entonces {@code noComparisonText}) y las tres primeras cifras de «Análisis».
     */
    public record MonthSummary(String headline, String comparisonLabel, String noComparisonText, List<Kpi> kpis) {
    }

    /**
     * Cifra del periodo frente al tramo comparable. {@code change}: variación en % (o en puntos si la cifra ya es un
     * porcentaje); null si no hay con qué comparar.
     */
    public record Kpi(String label, String icon, double value, double previous, Format format, Integer change,
                      boolean higherIsBetter) {

        static Kpi of(String label, String icon, double value, double previous, Format format, boolean higherIsBetter,
                      boolean compare) {
            Integer change = null;
            if (compare && format == Format.PERCENT) {
                change = (int) Math.round(value - previous);
            } else if (compare) {
                change = percentChange(value, previous);
            }
            return new Kpi(label, icon, value, previous, format, change, higherIsBetter);
        }

        /** El cambio es una mejora (sube lo que conviene que suba o baja lo que conviene que baje). */
        public boolean isImprovement() {
            return change != null && change != 0 && (change > 0) == higherIsBetter;
        }

        public boolean isWorsening() {
            return change != null && change != 0 && (change > 0) != higherIsBetter;
        }

        public String displayValue() {
            return display(value);
        }

        public String displayPrevious() {
            return display(previous);
        }

        private String display(double amount) {
            return switch (format) {
                case MONEY -> money(amount, amount > 0 && amount < 100 ? 2 : 0);
                case NUMBER -> String.format(ES, "%,d", Math.round(amount));
                case PERCENT -> Math.round(amount) + " %";
            };
        }

        /** «+12 %», «-3 pts» o «Igual»; null si no hay con qué comparar. */
        public String changeLabel() {
            if (change == null) {
                return null;
            }
            if (change == 0) {
                return "Igual";
            }
            String sign = change > 0 ? "+" : "−";
            return sign + Math.abs(change) + (format == Format.PERCENT ? " pts" : " %");
        }
    }

    /** Importe en euros al estilo español: «1.234 €» o «32,50 €». */
    public static String money(double amount, int decimals) {
        return String.format(ES, "%,." + decimals + "f €", amount);
    }

    /** «+5», «−3» o «=»: diferencia de una cantidad frente al año anterior. */
    public static String signed(int diff) {
        return diff == 0 ? "=" : (diff > 0 ? "+" : "−") + Math.abs(diff);
    }

    /**
     * Un mes del gráfico. {@code emptyNote}: por qué no tiene datos (antes de Cuquora o aún no ha llegado), null si los
     * tiene. {@code cuquoraStart}: primer mes con Cuquora. {@code previous*}: el mismo mes del año anterior (null si
     * no se compara o entonces aún no se usaba Cuquora).
     */
    public record MonthPoint(String shortLabel, String label, double revenue, double treatmentRevenue,
                             double productRevenue, int visits, int newVisits, int returningVisits,
                             String emptyNote, boolean cuquoraStart, Double previousRevenue, Integer previousVisits) {

        public boolean hasData() {
            return emptyNote == null;
        }

        /** Inicial del mes («E», «F»…): en móvil no caben los doce nombres. */
        public String initial() {
            return shortLabel.substring(0, 1).toUpperCase(ES);
        }

        /** «−12 %» frente al mismo mes del año anterior; null si entonces no había datos o estaba a cero. */
        public String revenueChangeLabel() {
            return previousRevenue == null || previousRevenue == 0 || !hasData() ? null
                    : ChangeBreakdown.changeText(percentChange(revenue, previousRevenue));
        }

        public String visitsChangeLabel() {
            return previousVisits == null || previousVisits == 0 || !hasData() ? null
                    : ChangeBreakdown.changeText(percentChange(visits, previousVisits));
        }
    }

    /**
     * {@code daysAway} y {@code usualGapDays} solo se rellenan en «clientes a recuperar». {@code id} es nulo si el cliente
     * ha borrado su cuenta: sale como «Cliente eliminado», sin enlace a la ficha.
     */
    public record ClientRow(Long id, String name, int visits, double spent, LocalDate lastVisit,
                            Long daysAway, Long usualGapDays) {

        public String awayLabel() {
            return daysAway == null ? null : "Hace " + spanOf(daysAway);
        }

        public String usualGapLabel() {
            return usualGapDays == null ? null : "Venía cada " + spanOf(usualGapDays);
        }

        private static String spanOf(long days) {
            if (days < 14) {
                return days == 1 ? "1 día" : days + " días";
            }
            if (days < 60) {
                return Math.round(days / 7.0) + " semanas";
            }
            long months = Math.round(days / 30.0);
            return months == 1 ? "1 mes" : months + " meses";
        }
    }

    /** {@code share}: % frente al primero de la lista, para el largo de la barra. {@code diff}: frente al año anterior. */
    public record RankRow(String name, int count, double revenue, int share, Integer diff) {
        public String diffLabel() {
            return diff == null ? null : signed(diff);
        }
    }

    /**
     * Reservas pedidas desde la web que llegaron por un sitio. {@code percent}: % del total de reservas con origen;
     * {@code share}: % frente al primero, para el largo de la barra; {@code diff}: frente al tramo anterior (null si no
     * se compara).
     */
    public record SourceRow(BookingSource source, int count, int percent, int share, Integer diff) {
        public String label() {
            return source.label();
        }

        public String icon() {
            return source.icon();
        }

        public String diffLabel() {
            return diff == null ? null : signed(diff);
        }
    }

    /**
     * Rendimiento de un profesional en el periodo. {@code occupancy}: % de su tiempo de trabajo con cita (null si no
     * trabajó ninguna franja); {@code rating}: nota media de las reseñas de sus citas (null si no tiene).
     */
    public record TeamRow(String name, int visits, int clients, double revenue, int share, Integer diff,
                          double averageTicket, Integer occupancy, int noShows, Double rating, int reviewCount) {
        public String diffLabel() {
            return diff == null ? null : signed(diff);
        }

        public String ratingLabel() {
            return rating == null ? null : String.format(ES, "%.1f", rating);
        }
    }

    public record WeekdayRow(String name, String shortName, int visits, int share, boolean busiest) {
    }

    /** Visitas de un tratamiento en el tramo anterior ({@code before}) y en el actual ({@code after}). */
    public record DiffRow(String name, int before, int after) {
        public int diff() {
            return after - before;
        }

        public String diffLabel() {
            return signed(diff());
        }
    }

    /** «Qué ha cambiado» en la vista por año. Variaciones en %, null si el tramo anterior estaba a cero. */
    public record ChangeBreakdown(Integer revenueChange, Integer visitsChange, Integer ticketChange, String verdict,
                                  int returningClients, int lostClients, int gainedClients, List<ClientRow> lostTopClients,
                                  List<DiffRow> treatmentDrops, List<DiffRow> treatmentGains) {

        public String revenueLabel() {
            return changeText(revenueChange);
        }

        public String visitsLabel() {
            return changeText(visitsChange);
        }

        public String ticketLabel() {
            return changeText(ticketChange);
        }

        static String changeText(Integer change) {
            if (change == null) {
                return "Sin datos";
            }
            return change == 0 ? "Igual" : (change > 0 ? "+" : "−") + Math.abs(change) + " %";
        }
    }

    public record AnalyticsReport(
            int months,
            boolean yearView,
            Integer year,
            Integer previousYear,
            Integer nextYear,
            String headline,
            String comparisonLabel,
            String comparisonNote,
            String noComparisonText,
            String periodLabel,
            String currentSeriesLabel,
            String previousSeriesLabel,
            String cuquoraStartLabel,
            List<Kpi> kpis,
            int bookedRestOfMonth,
            double bookedRevenueRestOfMonth,
            List<MonthPoint> monthly,
            double maxMonthlyRevenue,
            int maxMonthlyVisits,
            int periodVisits,
            double periodRevenue,
            int periodClients,
            int periodNewClients,
            ChangeBreakdown changes,
            List<ClientRow> topClients,
            List<ClientRow> clientsToWinBack,
            boolean showWinBack,
            List<RankRow> treatments,
            List<RankRow> products,
            List<TeamRow> team,
            List<WeekdayRow> weekdays,
            Integer busiestHour,
            Integer occupancy,
            List<SourceRow> sources,
            int sourcedBookings,
            String sourcesSinceLabel,
            boolean sourcesPartial,
            boolean hasData) {

        /** Alto de cada barra del gráfico mensual, en % del mes más alto (de los dos años si se comparan). */
        public int revenueHeight(MonthPoint point) {
            return height(point.revenue(), maxMonthlyRevenue);
        }

        public int previousRevenueHeight(MonthPoint point) {
            return point.previousRevenue() == null ? 0 : height(point.previousRevenue(), maxMonthlyRevenue);
        }

        public int visitsHeight(MonthPoint point) {
            return height(point.visits(), maxMonthlyVisits);
        }

        public int previousVisitsHeight(MonthPoint point) {
            return point.previousVisits() == null ? 0 : height(point.previousVisits(), maxMonthlyVisits);
        }

        public int newVisitsHeight(MonthPoint point) {
            return height(point.newVisits(), maxMonthlyVisits);
        }

        public int returningVisitsHeight(MonthPoint point) {
            return height(point.returningVisits(), maxMonthlyVisits);
        }

        public double periodAverageTicket() {
            return periodVisits == 0 ? 0 : periodRevenue / periodVisits;
        }

        /** Los orígenes llevan diferencia frente al tramo anterior: el subtítulo explica el paréntesis. */
        public boolean sourcesCompared() {
            return !sources.isEmpty() && sources.getFirst().diff() != null;
        }

        /** Hay reservas sin etiqueta ni pista: se explica qué es «Enlace directo». */
        public boolean sourcesIncludeDirect() {
            return sources.stream().anyMatch(row -> row.source() == BookingSource.DIRECT);
        }

        /** Algún mes visible es el primero con Cuquora: se explica la bolita en la leyenda. */
        public boolean showsCuquoraStart() {
            return monthly.stream().anyMatch(MonthPoint::cuquoraStart);
        }

        private static int height(double value, double max) {
            return max <= 0 ? 0 : (int) Math.round(100 * value / max);
        }
    }
}
