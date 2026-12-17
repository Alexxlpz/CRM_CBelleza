package com.alexxlpz.crm_cbelleza.adminportal;

import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.CenterRow;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Figure;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Point;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.RiskRow;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Share;
import com.alexxlpz.crm_cbelleza.adminportal.AdminStatsService.Stats;
import com.alexxlpz.crm_cbelleza.services.AnalyticsCsv;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * El portal del creador en CSV, como «Análisis» de cada centro (AnalyticsCsv): punto y coma, marca UTF-8 al principio
 * para que Excel lea las tildes y celdas que no se pueden leer como fórmula. Bloques: cifras del periodo, las dos
 * gráficas, embudo, clientes que trae cada centro, centros sin citas, estado de las citas y origen de las reservas.
 */
public final class AdminPortalCsv {

    private static final String BOM = "﻿";
    private static final String LINE = "\r\n";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private AdminPortalCsv() {
    }

    public static String fileName(Stats stats) {
        return "cuquora-portal-" + stats.span().code() + "-" + stats.to() + ".csv";
    }

    public static String of(Stats stats) {
        StringBuilder csv = new StringBuilder(BOM);
        row(csv, "Cuquora", "Del " + stats.from().format(DATE) + " al " + stats.to().format(DATE),
                "Días en hora del servidor (" + stats.serverZone() + ")");
        csv.append(LINE);

        row(csv, "Cifra", "Periodo", "Periodo anterior");
        figure(csv, "Clientes nuevos", stats.newClients());
        row(csv, "  de ellos, los había apuntado antes un centro", String.valueOf(stats.newFromManual()));
        figure(csv, "Apuntados por los centros", stats.manualClients());
        row(csv, "Cuentas de cliente", String.valueOf(stats.clientAccounts()));
        row(csv, "Cuentas de cliente sin confirmar el correo", String.valueOf(stats.unconfirmedAccounts()));
        row(csv, "Trabajadores con cuenta en centros publicados", String.valueOf(stats.workerAccounts()));
        row(csv, "Usuarios activos hoy", String.valueOf(stats.activeToday()));
        row(csv, "  clientes", String.valueOf(stats.activeTodayClients()));
        row(csv, "  equipo", String.valueOf(stats.activeTodayWorkers()));
        figure(csv, "Usuarios distintos activos en el periodo", stats.activeInSpan());
        row(csv, "Usuarios activos en los últimos 7 días", String.valueOf(stats.weeklyActive()));
        row(csv, "Usuarios activos en los últimos 30 días", String.valueOf(stats.monthlyActive()));
        row(csv, "Centros publicados", String.valueOf(stats.publishedCenters()));
        row(csv, "Centros con citas en los últimos " + AdminStatsService.ACTIVE_CENTER_DAYS + " días", String.valueOf(stats.activeCenters()));
        row(csv, "Altas pendientes de revisar", String.valueOf(stats.pendingCenters()));
        figure(csv, "Altas de centros pedidas", stats.centerRequests());
        figure(csv, "Citas pedidas", stats.appointments());
        figure(csv, "Citas pedidas desde la web", stats.onlineAppointments());
        figure(csv, "Visitas completadas", stats.completedVisits());
        csv.append(LINE);

        String unit = stats.span().byMonth() ? "Mes" : "Día";
        row(csv, unit, "Clientes nuevos", "Los había apuntado un centro", "Usuarios activos", "Del equipo");
        List<Point> created = stats.newClientsSeries().points();
        List<Point> active = stats.activeSeries().points();
        for (int i = 0; i < created.size(); i++) {
            Point c = created.get(i);
            Point a = active.get(i);
            row(csv, c.longLabel(), tracked(c, c.value()), tracked(c, c.part()), tracked(a, a.value()), tracked(a, a.part()));
        }
        csv.append(LINE);

        row(csv, "Embudo de las cuentas nuevas del periodo", "Cuentas", "% de las nuevas");
        var funnel = stats.funnel();
        row(csv, "Creadas (siguen activas)", String.valueOf(funnel.registered()), "100");
        row(csv, "Con el correo confirmado", String.valueOf(funnel.confirmed()), String.valueOf(funnel.percent(funnel.confirmed())));
        row(csv, "Con alguna cita", String.valueOf(funnel.booked()), String.valueOf(funnel.percent(funnel.booked())));
        row(csv, "Con alguna visita completada", String.valueOf(funnel.visited()), String.valueOf(funnel.percent(funnel.visited())));
        csv.append(LINE);

        row(csv, "Centro", "Traídos en el periodo", "De ellos, por la web", "Traídos en total", "Clientes con visita",
                "Repiten", "% que repite", "Citas pedidas en el periodo", "Última cita pedida");
        for (CenterRow center : stats.centers()) {
            row(csv, center.name(), String.valueOf(center.broughtInSpan()), String.valueOf(center.broughtOnlineInSpan()),
                    String.valueOf(center.broughtTotal()), String.valueOf(center.visitedClients()),
                    String.valueOf(center.repeatClients()), String.valueOf(center.repeatPercent()),
                    String.valueOf(center.appointmentsInSpan()), date(center.lastAppointmentAt()));
        }
        csv.append(LINE);

        row(csv, "Centros sin citas en " + AdminStatsService.RISK_DAYS + " días", "Teléfono", "Correo", "Última cita pedida", "Alta");
        if (stats.atRisk().isEmpty()) {
            row(csv, "Ninguno");
        }
        for (RiskRow center : stats.atRisk()) {
            row(csv, center.name(), center.phone(), center.email(), date(center.lastAppointmentAt()), date(center.registeredAt()));
        }
        csv.append(LINE);

        shares(csv, "Estado de las citas pedidas", stats.statuses());
        csv.append(LINE);
        shares(csv, "Origen de las reservas web", stats.sources());
        return csv.toString();
    }

    private static void figure(StringBuilder csv, String label, Figure figure) {
        row(csv, label, String.valueOf(figure.value()), figure.comparable() ? String.valueOf(figure.previous()) : "sin datos");
    }

    private static String tracked(Point point, long value) {
        return point.tracked() ? String.valueOf(value) : "";
    }

    private static void shares(StringBuilder csv, String title, List<Share> shares) {
        row(csv, title, "Citas", "%");
        if (shares.isEmpty()) {
            row(csv, "Ninguna en el periodo");
        }
        for (Share share : shares) {
            row(csv, share.label(), String.valueOf(share.count()), String.valueOf(share.percent()));
        }
    }

    private static String date(LocalDateTime when) {
        return when == null ? "" : when.format(DATE);
    }

    private static void row(StringBuilder csv, String... cells) {
        csv.append(Stream.of(cells).map(AnalyticsCsv::cell).collect(Collectors.joining(";"))).append(LINE);
    }
}
