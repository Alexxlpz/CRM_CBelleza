package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Inventory;
import com.alexxlpz.crm_cbelleza.entities.ProductSale;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.TreatmentType;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.InventoryRepository;
import com.alexxlpz.crm_cbelleza.repositories.ProductSaleRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService.AnalyticsReport;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService.Kpi;
import com.alexxlpz.crm_cbelleza.services.AnalyticsService.MonthSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Resumen del mes del panel del dueño ({@link AnalyticsService#monthSummary}): se calcula solo con este mes y el
 * anterior, pero tiene que dar lo mismo que las tres primeras cifras de «Análisis» ({@link AnalyticsService#reportFor}),
 * que leen todo el periodo.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MonthSummaryTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private AnalyticsService analytics;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private InventoryRepository inventories;
    @Autowired
    private ProductSaleRepository sales;
    @Autowired
    private Clock clock;

    private User carlos;
    private Center center;
    private Treatment treatment;
    private LocalDateTime now;
    private LocalDateTime monthStart;

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        treatment = treatments.findByCenterId(center.getId()).getFirst();
        now = CenterClock.now(clock, center);
        monthStart = YearMonth.from(now).atDay(1).atStartOfDay();
    }

    @Test
    void sameFiguresAsTheAnalyticsInEveryDemoCenter() {
        centers.findAll().forEach(c -> assertSameAsAnalytics(c.getId()));
    }

    @Test
    void visitsSalesNoShowsAndFutureAppointmentsCountLikeInTheAnalytics() {
        MonthSummary before = analytics.monthSummary(center.getId());

        // Primera visita este mes: cliente nuevo
        User fresh = newClient("Nueva Este Mes", "611900001");
        visit(fresh, thisMonth(60), AppointmentStatus.COMPLETED, 30);
        // Ya vino hace meses: visita, pero no cliente nuevo
        User regular = newClient("Habitual Antigua", "611900002");
        visit(regular, now.minusDays(100), AppointmentStatus.COMPLETED, 30);
        visit(regular, thisMonth(90), AppointmentStatus.COMPLETED, 30);
        // Confirmada que ya ha terminado aunque el programador no la haya marcado: cuenta como visita
        User unmarked = newClient("Sin Marcar", "611900003");
        visit(unmarked, thisMonth(180), AppointmentStatus.CONFIRMED, 30);
        // No cuentan: la que está en curso, la de quien no vino y las que aún no han llegado
        User other = newClient("No Cuenta", "611900004");
        visit(other, now.minusMinutes(5), AppointmentStatus.CONFIRMED, 60);
        visit(other, thisMonth(120), AppointmentStatus.NO_SHOW, 30);
        visit(other, now.plusDays(2), AppointmentStatus.CONFIRMED, 30);
        visit(other, now.plusDays(3), AppointmentStatus.PENDING, 30);
        // Venta de este mes y visita y venta en el mismo tramo del mes anterior
        sell(newClient("Compra Este Mes", "611900005"), thisMonth(30), 2, 12.5);
        User last = newClient("Vino El Mes Pasado", "611900006");
        visit(last, now.minusMonths(1).minusHours(3), AppointmentStatus.COMPLETED, 30);
        sell(last, now.minusMonths(1).minusHours(2), 1, 20.0);
        appointments.flush();

        assertSameAsAnalytics(center.getId());

        // Lejos del principio del mes, todas las citas de arriba caen en él: las cifras suben lo que deben
        if (now.isAfter(monthStart.plusHours(4))) {
            MonthSummary after = analytics.monthSummary(center.getId());
            assertEquals(value(before, 0) + 3 * treatment.getPrice() + 25.0, value(after, 0), 0.001);
            assertEquals(value(before, 1) + 3, value(after, 1), 0.001);
            assertEquals(value(before, 2) + 2, value(after, 2), 0.001);
        }
    }

    @Test
    void aCenterInItsFirstMonthHasNothingToCompareWith() {
        Center fresh = centers.saveAndFlush(Center.builder().name("Centro Recién Llegado").address("Calle Nueva 9, Madrid")
                .registeredAt(thisMonth(60)).build());
        Treatment own = treatments.saveAndFlush(Treatment.builder().name("Limpieza facial").description("Prueba")
                .price(40.0).duration(30).type(TreatmentType.FACIAL).center(fresh).build());

        MonthSummary summary = analytics.monthSummary(fresh.getId());
        assertNull(summary.comparisonLabel());
        assertEquals("Primer mes con Cuquora: aún no hay con qué comparar", summary.noComparisonText());
        assertTrue(summary.kpis().stream().allMatch(kpi -> kpi.change() == null && kpi.value() == 0));
        assertSameAsAnalytics(fresh.getId());

        // Una cita del mes pasado (centro migrado) adelanta el primer mes con Cuquora: ya hay con qué comparar
        appointments.saveAndFlush(Appointment.builder().center(fresh).client(newClient("Antes Del Alta", "611900007"))
                .treatment(own).dateTime(monthStart.minusDays(3).withHour(10)).status(AppointmentStatus.COMPLETED).build());
        assertNotNull(analytics.monthSummary(fresh.getId()).comparisonLabel());
        assertSameAsAnalytics(fresh.getId());
    }

    @Test
    void onlyTheOwnerSeesTheMonthSummaryOnTheDashboard() throws Exception {
        String headline = analytics.monthSummary(center.getId()).headline();
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"monthSummaryTitle\"")))
                .andExpect(content().string(containsString(headline)));
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, "lucia.romero@cbelleza.com")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"monthSummaryTitle\""))));
    }

    private void assertSameAsAnalytics(Long centerId) {
        AnalyticsReport report = analytics.reportFor(centerId, 3);
        MonthSummary summary = analytics.monthSummary(centerId);
        assertEquals(report.headline(), summary.headline());
        assertEquals(report.comparisonLabel(), summary.comparisonLabel());
        assertEquals(report.noComparisonText(), summary.noComparisonText());
        assertEquals(3, summary.kpis().size());
        for (int i = 0; i < 3; i++) {
            Kpi expected = report.kpis().get(i);
            Kpi actual = summary.kpis().get(i);
            assertEquals(expected.label(), actual.label());
            assertEquals(expected.icon(), actual.icon());
            assertEquals(expected.format(), actual.format());
            assertEquals(expected.value(), actual.value(), 0.001, expected.label());
            assertEquals(expected.previous(), actual.previous(), 0.001, expected.label());
            assertEquals(expected.change(), actual.change(), expected.label());
            assertEquals(expected.displayValue(), actual.displayValue());
        }
    }

    private static double value(MonthSummary summary, int index) {
        return summary.kpis().get(index).value();
    }

    /** Hace {@code minutes} minutos, sin salirse de este mes. */
    private LocalDateTime thisMonth(int minutes) {
        LocalDateTime at = now.minusMinutes(minutes).withSecond(0).withNano(0);
        return at.isBefore(monthStart) ? monthStart : at;
    }

    private User newClient(String name, String phone) {
        return users.save(User.builder().name(name).phone(phone)
                .email("cliente_" + phone + User.PLACEHOLDER_EMAIL_DOMAIN).role(Role.CLIENT).build());
    }

    private void visit(User client, LocalDateTime at, AppointmentStatus status, int minutes) {
        appointments.save(Appointment.builder().center(center).client(client).worker(carlos).treatment(treatment)
                .dateTime(at).durationMinutes(minutes).status(status).build());
    }

    private void sell(User client, LocalDateTime at, int quantity, double unitPrice) {
        Inventory item = inventories.findByCenterId(center.getId()).getFirst();
        sales.save(ProductSale.builder().center(center).client(client).product(item.getProduct()).worker(carlos)
                .quantity(quantity).unitPrice(unitPrice).soldAt(at).build());
    }
}
