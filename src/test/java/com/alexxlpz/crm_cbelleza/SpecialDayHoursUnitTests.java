package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.BookingProperties;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours.SpecialDay;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Horario especial por día (Nochebuena, Navidad...): ese día manda sobre el horario semanal para reservas,
 * «Abierto ahora» y los datos de los calendarios. Horario semanal de por defecto: lunes a viernes de 9 a 20.
 */
class SpecialDayHoursUnitTests {

    /** Jueves 24 de diciembre de 2026. */
    private static final LocalDate CHRISTMAS_EVE = LocalDate.of(2026, 12, 24);
    /** Viernes 25 de diciembre de 2026. */
    private static final LocalDate CHRISTMAS = LocalDate.of(2026, 12, 25);
    /** Sábado 26 de diciembre de 2026 (cerrado en el horario semanal). */
    private static final LocalDate SATURDAY = LocalDate.of(2026, 12, 26);

    private static OpeningHours christmas() {
        return new BookingProperties().defaultHours().withSpecialDays(List.of(
                SpecialDay.open(CHRISTMAS_EVE, "Nochebuena", List.<LocalTime[]>of(new LocalTime[]{LocalTime.of(9, 0), LocalTime.of(14, 0)})),
                SpecialDay.closed(CHRISTMAS, "Navidad"),
                SpecialDay.open(SATURDAY, null, List.of(
                        new LocalTime[]{LocalTime.of(10, 0), LocalTime.of(13, 0)},
                        new LocalTime[]{LocalTime.of(16, 0), LocalTime.of(18, 0)}))));
    }

    @Test
    void specialDayReplacesWeeklyHoursForBookings() {
        OpeningHours hours = christmas();
        assertTrue(hours.fits(CHRISTMAS_EVE.atTime(13, 0), 60), "13:00 + 60 min acaba justo al cierre especial");
        assertFalse(hours.fits(CHRISTMAS_EVE.atTime(14, 0), 30), "Nochebuena cierra a las 14");
        assertFalse(hours.fits(CHRISTMAS.atTime(10, 0), 30), "Navidad cerrado");
        assertTrue(hours.fits(SATURDAY.atTime(16, 30), 60), "sábado abre ese día aunque no abra los sábados");
        assertFalse(hours.fits(SATURDAY.atTime(12, 30), 60), "no cabe en el primer tramo");
        assertTrue(hours.fits(CHRISTMAS_EVE.plusDays(7).atTime(18, 0), 60), "el jueves siguiente vuelve el horario semanal");
    }

    @Test
    void coversAndPeriodsUseTheDate() {
        OpeningHours hours = christmas();
        assertFalse(hours.covers(CHRISTMAS_EVE.atTime(15, 0), CHRISTMAS_EVE.atTime(16, 0)));
        assertTrue(hours.covers(CHRISTMAS_EVE.atTime(9, 10), CHRISTMAS_EVE.atTime(9, 50)));
        assertEquals(1, hours.periodsOn(CHRISTMAS_EVE).size());
        assertTrue(hours.periodsOn(CHRISTMAS).isEmpty());
        assertEquals(2, hours.periodsOn(SATURDAY).size());
        assertEquals(1, hours.periodsOn(CHRISTMAS_EVE.minusDays(1)).size(), "el miércoles anterior, horario semanal");
        assertEquals("09:00 - 14:00", hours.hoursOn(CHRISTMAS_EVE));
        assertNull(hours.hoursOn(CHRISTMAS));
    }

    @Test
    void openNowFollowsSpecialDays() {
        OpeningHours hours = christmas();
        OpeningHours.OpenState state = hours.stateAt(CHRISTMAS_EVE.atTime(13, 0), List.of());
        assertTrue(state.open());
        assertEquals(CHRISTMAS_EVE.atTime(14, 0), state.changesAt(), "cierra a las 14 en Nochebuena");
        OpeningHours.OpenState afterClose = hours.stateAt(CHRISTMAS_EVE.atTime(15, 0), List.of());
        assertFalse(afterClose.open());
        assertEquals(SATURDAY.atTime(10, 0), afterClose.changesAt(), "Navidad cerrado: abre el sábado especial");
    }

    @Test
    void upcomingSpecialDaysAndJsonForCalendars() {
        OpeningHours hours = christmas();
        assertEquals(List.of(CHRISTMAS_EVE, CHRISTMAS, SATURDAY),
                hours.specialDaysBetween(CHRISTMAS_EVE, SATURDAY).stream().map(SpecialDay::date).toList());
        assertEquals(List.of(CHRISTMAS), hours.specialDaysBetween(CHRISTMAS, CHRISTMAS).stream().map(SpecialDay::date).toList());
        assertEquals("Cerrado", hours.specialDay(CHRISTMAS).orElseThrow().hoursText());

        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> special = (Map<String, Map<String, Object>>) hours.toJson().get("special");
        assertEquals("Nochebuena", special.get("2026-12-24").get("label"));
        assertEquals(List.of(), special.get("2026-12-25").get("periods"));
        assertEquals(2, ((List<?>) special.get("2026-12-26").get("periods")).size());
    }

    @Test
    void withoutSpecialDaysNothingChanges() {
        OpeningHours hours = new BookingProperties().defaultHours();
        assertTrue(hours.specialDaysBetween(CHRISTMAS_EVE, SATURDAY).isEmpty());
        assertTrue(hours.fits(CHRISTMAS.atTime(18, 0), 60));
        assertEquals(Map.of(), hours.toJson().get("special"));
    }

    private static SpecialDay open(String label, int from, int to, boolean fromRange) {
        return SpecialDay.open(CHRISTMAS_EVE, label, List.<LocalTime[]>of(new LocalTime[]{LocalTime.of(from, 0), LocalTime.of(to, 0)}))
                .withFromRange(fromRange);
    }

    @Test
    void mostRestrictiveKeepsOnlyTheCommonHours() {
        SpecialDay merged = SpecialDay.mostRestrictive(open("Nochebuena", 9, 14, false), open("Vacaciones", 10, 20, true));
        assertEquals("10:00 - 14:00", merged.hoursText());
        assertTrue(merged.fromRange());
        assertEquals(CHRISTMAS_EVE, merged.date());
    }

    @Test
    void mostRestrictiveClosedWinsAndNoCommonHoursMeansClosed() {
        SpecialDay closed = SpecialDay.closed(CHRISTMAS_EVE, "Cerrado por obras").withFromRange(true);
        SpecialDay merged = SpecialDay.mostRestrictive(open("Nochebuena", 9, 14, false), closed);
        assertTrue(merged.isClosed());
        assertEquals("Cerrado por obras", merged.label());

        SpecialDay none = SpecialDay.mostRestrictive(open("Mañana", 9, 12, false), open("Tarde", 16, 20, true));
        assertTrue(none.isClosed(), "sin horas en común, cierra");
    }

    @Test
    void mostRestrictiveNameComesFromTheShorterDayOrTheNewOneOnATie() {
        assertEquals("Nochebuena", SpecialDay.mostRestrictive(open("Nochebuena", 10, 14, false), open("Vacaciones", 9, 20, true)).label());
        assertEquals("Vacaciones", SpecialDay.mostRestrictive(open("Nochebuena", 9, 20, false), open("Vacaciones", 10, 14, true)).label());
        assertEquals("Nuevo", SpecialDay.mostRestrictive(open("Viejo", 9, 14, true), open("Nuevo", 9, 14, false)).label());
        assertEquals("Viejo", SpecialDay.mostRestrictive(open("Viejo", 9, 14, true), open(null, 9, 14, false)).label(),
                "si el nuevo no tiene nombre se queda el que había");
    }

    @Test
    void splitDaysIntersectEachPeriod() {
        SpecialDay split = SpecialDay.open(CHRISTMAS_EVE, null, List.of(
                new LocalTime[]{LocalTime.of(9, 0), LocalTime.of(13, 0)}, new LocalTime[]{LocalTime.of(16, 0), LocalTime.of(20, 0)}));
        SpecialDay merged = SpecialDay.mostRestrictive(split, open(null, 10, 18, true));
        assertEquals("10:00 - 13:00 y 16:00 - 18:00", merged.hoursText());
    }
}
