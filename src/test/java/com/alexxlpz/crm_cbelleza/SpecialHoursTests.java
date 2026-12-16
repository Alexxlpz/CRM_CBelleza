package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.BookingService.OutsideHoursLine;
import com.alexxlpz.crm_cbelleza.services.HoursChangeService.SpecialOverlapLine;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Horario especial por día: lo pone y lo quita solo el dueño en «Ajustes» > Centro > Horario, manda sobre el semanal
 * en esa fecha y, si deja fuera citas, avisa antes de guardar como el horario semanal. Centro Histórico abre de lunes
 * a viernes de 9 a 20 y el sábado de 10 a 14 (dueño: Carlos; Lucía es trabajadora estándar).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SpecialHoursTests {

    private static final String LUCIA = "lucia.romero@cbelleza.com";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private OpeningHoursService openingHours;
    @Autowired
    private CenterService centerService;

    private User carlos;
    private Center center;
    private Treatment treatment;
    /**
     * Un lunes sin citas en el centro ni el domingo de antes ni esa semana (otros tests que no son @Transactional
     * dejan citas por venir), a partir de dentro de tres semanas.
     */
    private LocalDate monday;

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        center = carlos.getCenter();
        treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> t.getDuration() <= 60).findFirst().orElseThrow();
        LocalDate candidate = LocalDate.now(ZoneId.of("Europe/Madrid")).plusWeeks(3).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<LocalDate> taken = appointments.findAll().stream()
                .filter(a -> a.getCenter().getId().equals(center.getId()))
                .map(a -> a.getDateTime().toLocalDate()).toList();
        while (true) {
            LocalDate from = candidate.minusDays(1);
            LocalDate to = candidate.plusDays(6);
            if (taken.stream().noneMatch(d -> !d.isBefore(from) && !d.isAfter(to))) {
                break;
            }
            candidate = candidate.plusWeeks(1);
        }
        monday = candidate;
    }

    private MockHttpServletRequestBuilder addSpecial(String who, LocalDate from, LocalDate to) {
        return post("/worker/center/special-hours").with(csrf()).with(TestUsers.as(users, who))
                .param("dateFrom", from.toString())
                .param("dateTo", to == null ? "" : to.toString());
    }

    /** Ese día (o días) de 9 a 14. */
    private MvcResult morningOnly(LocalDate from, LocalDate to, boolean confirmed) throws Exception {
        return mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, from, to)
                        .param("label", "Nochebuena").param("from1", "09:00").param("to1", "14:00")
                        .param("confirmed", String.valueOf(confirmed)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/worker/center/centro#horario-especial"))
                .andReturn();
    }

    private Appointment save(LocalDate day, LocalTime at, AppointmentStatus status) {
        User client = users.save(User.builder().name("Clienta " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").role(Role.CLIENT).build());
        return appointments.saveAndFlush(Appointment.builder()
                .dateTime(day.atTime(at)).treatment(treatment).center(center).client(client).worker(carlos)
                .status(status).price(treatment.getPrice()).workerMessage("").createdAt(LocalDateTime.now())
                .build());
    }

    @SuppressWarnings("unchecked")
    private static List<OutsideHoursLine> outside(MvcResult result) {
        return (List<OutsideHoursLine>) result.getFlashMap().get("specialOutside");
    }

    @Test
    void ownerAddsASpecialDayThatReplacesTheWeeklyHours() throws Exception {
        MvcResult result = morningOnly(monday, null, false);

        assertNotNull(result.getFlashMap().get("specialMessage"));
        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals("09:00 - 14:00", hours.hoursOn(monday));
        assertEquals("Nochebuena", hours.specialDay(monday).orElseThrow().label());
        assertFalse(hours.fits(monday.atTime(16, 0), 30), "por la tarde ya no se puede reservar");
        assertEquals("09:00 - 20:00", hours.hoursOn(monday.plusWeeks(1)), "el lunes siguiente, horario semanal");
        assertEquals("09:00 - 20:00", hours.hoursOf(DayOfWeek.MONDAY), "el horario semanal no cambia");
    }

    @Test
    void rangeCreatesOneDayPerDateAndClosedDaysHaveNoHours() throws Exception {
        LocalDate friday = monday.plusDays(4);
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, friday).param("label", "Vacaciones").param("closed", "true"))
                .andExpect(flash().attributeExists("specialMessage"));

        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals(5, hours.specialDaysBetween(monday, friday).size());
        assertTrue(hours.specialDaysBetween(monday, friday).stream().allMatch(OpeningHours.SpecialDay::isClosed));
        assertNull(hours.hoursOn(monday.plusDays(2)));
        assertTrue(hours.specialDay(friday.plusDays(1)).isEmpty());
    }

    @Test
    void aSundayCanOpenWithSplitHours() throws Exception {
        LocalDate sunday = monday.minusDays(1);
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, sunday, null)
                        .param("from1", "10:00").param("to1", "13:00")
                        .param("split", "true").param("from2", "16:00").param("to2", "19:00"))
                .andExpect(flash().attributeExists("specialMessage"));

        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals("10:00 - 13:00 y 16:00 - 19:00", hours.hoursOn(sunday));
        assertTrue(hours.fits(sunday.atTime(16, 0), 60));
        assertFalse(hours.isOpen(DayOfWeek.SUNDAY), "los demás domingos siguen cerrados");
    }

    @Test
    void invalidDaysAreNotSaved() throws Exception {
        LocalDate yesterday = LocalDate.now(ZoneId.of("Europe/Madrid")).minusDays(1);
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, yesterday, null).param("closed", "true"))
                .andExpect(flash().attribute("specialError", containsString("de hoy en adelante")));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, monday.minusDays(1)).param("closed", "true"))
                .andExpect(flash().attribute("specialError", containsString("fecha de fin")));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, monday.plusDays(70)).param("closed", "true"))
                .andExpect(flash().attribute("specialError", containsString("como mucho")));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, null).param("from1", "14:00").param("to1", "09:00"))
                .andExpect(flash().attribute("specialError", containsString("posterior")));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, null).param("from1", "09:15").param("to1", "14:00"))
                .andExpect(flash().attributeExists("specialError"));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, null).param("from1", "09:00").param("to1", "14:00")
                        .param("split", "true").param("from2", "13:00").param("to2", "18:00"))
                .andExpect(flash().attribute("specialError", containsString("se pisan")));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, monday, null).param("closed", "true").param("label", "x".repeat(41)))
                .andExpect(flash().attribute("specialError", containsString("40")));

        assertTrue(openingHours.forCenter(center.getId()).specialDaysBetween(yesterday, monday.plusDays(70)).isEmpty());
    }

    @Test
    void onlyTheOwnerCanAddOrRemoveSpecialDays() throws Exception {
        mvc.perform(addSpecial(LUCIA, monday, null).param("closed", "true"))
                .andExpect(redirectedUrl("/worker/center"))
                .andExpect(flash().attribute("errorMessage", containsString("Solo el dueño del centro")));
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isEmpty());

        morningOnly(monday, null, false);
        mvc.perform(post("/worker/center/special-hours/delete").with(csrf()).with(TestUsers.as(users, LUCIA))
                        .param("date", monday.toString()))
                .andExpect(redirectedUrl("/worker/center"));
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isPresent());
    }

    @Test
    void ownerRemovesASpecialDayAndTheWeeklyHoursComeBack() throws Exception {
        morningOnly(monday, null, false);

        mvc.perform(post("/worker/center/special-hours/delete").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("date", monday.toString()))
                .andExpect(redirectedUrl("/worker/center/centro#horario-especial"))
                .andExpect(flash().attributeExists("specialMessage"));

        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isEmpty());
        assertEquals("09:00 - 20:00", openingHours.forCenter(center.getId()).hoursOn(monday));
    }

    @Test
    void specialDayThatLeavesAppointmentsOutsideWarnsFirst() throws Exception {
        Appointment confirmed = save(monday, LocalTime.of(17, 0), AppointmentStatus.CONFIRMED);
        Appointment pending = save(monday, LocalTime.of(18, 0), AppointmentStatus.PENDING);
        Appointment morning = save(monday, LocalTime.of(10, 0), AppointmentStatus.CONFIRMED);

        List<OutsideHoursLine> lines = outside(morningOnly(monday, null, false));
        assertEquals(2, lines.size(), "la de las 10:00 cabe");
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isEmpty(), "sin confirmar no se guarda");

        MvcResult saved = morningOnly(monday, null, true);
        assertNull(outside(saved));
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isPresent());
        assertEquals(AppointmentStatus.CONFIRMED, appointments.findById(confirmed.getId()).orElseThrow().getStatus());
        assertEquals(AppointmentStatus.CONFIRMED, appointments.findById(morning.getId()).orElseThrow().getStatus());
        assertEquals(AppointmentStatus.REJECTED, appointments.findById(pending.getId()).orElseThrow().getStatus());
    }

    @Test
    void appointmentsOnOtherDaysDoNotCount() throws Exception {
        // Una solicitud del domingo anterior (el centro no abre los domingos) ya estaba fuera de horario: no es cosa
        // del horario especial del lunes y ni se avisa de ella ni se rechaza
        Appointment sunday = save(monday.minusDays(1), LocalTime.of(11, 0), AppointmentStatus.PENDING);

        MvcResult result = morningOnly(monday, null, false);

        assertNull(outside(result));
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isPresent());
        assertEquals(AppointmentStatus.PENDING, appointments.findById(sunday.getId()).orElseThrow().getStatus());
    }

    @Test
    void changingTheWeeklyHoursKeepsSpecialDays() throws Exception {
        // Un domingo abierto por horario especial con una cita: cambiar el horario semanal no la cuenta como fuera
        LocalDate sunday = monday.minusDays(1);
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, sunday, null).param("from1", "10:00").param("to1", "14:00"));
        Appointment sundayAppointment = save(sunday, LocalTime.of(11, 0), AppointmentStatus.CONFIRMED);

        // Otros tests pueden dejar citas en domingo que sí quedan fuera: lo que importa es que esta no sale en la lista
        MvcResult result = mvc.perform(post("/worker/center/hours").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("hoursDay", "1", "2", "3", "4", "5", "6", "7")
                        .param("hoursFrom", "08:00", "08:00", "08:00", "08:00", "08:00", "08:00", "12:00")
                        .param("hoursTo", "21:00", "21:00", "21:00", "21:00", "21:00", "21:00", "13:00")
                        .param("confirmed", "true"))
                .andReturn();
        assertNotNull(result.getFlashMap().get("hoursMessage"));
        assertEquals("12:00 - 13:00", openingHours.forCenter(center.getId()).hoursOf(DayOfWeek.SUNDAY));
        assertEquals("10:00 - 14:00", openingHours.forCenter(center.getId()).hoursOn(sunday), "el día especial se queda");
        assertEquals(AppointmentStatus.CONFIRMED, appointments.findById(sundayAppointment.getId()).orElseThrow().getStatus());
    }

    @Test
    void agendaAndBookingPickerReceiveTheSpecialDays() throws Exception {
        morningOnly(monday, null, false);

        mvc.perform(get("/api/centers/" + center.getId() + "/availability"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.special['" + monday + "'].label").value("Nochebuena"))
                .andExpect(jsonPath("$.special['" + monday + "'].hours").value("09:00 - 14:00"));
        mvc.perform(get("/worker/calendar").with(TestUsers.as(users, LUCIA)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nochebuena")));
    }

    @Test
    void ownerSeesTheUpcomingSpecialDaysInSettings() throws Exception {
        morningOnly(monday, null, false);
        mvc.perform(get("/worker/center/centro").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Días con horario especial")))
                .andExpect(content().string(containsString("Nochebuena")));
    }

    @Test
    void publicPageShowsUpcomingSpecialDays() throws Exception {
        LocalDate soon = LocalDate.now(ZoneId.of("Europe/Madrid")).plusDays(3);
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, soon, null).param("label", "Fiesta local").param("closed", "true").param("confirmed", "true"));
        mvc.perform(addSpecial(TestUsers.WORKER_CENTER_1, soon.plusDays(60), null).param("label", "Muy lejos").param("closed", "true").param("confirmed", "true"));

        String page = mvc.perform(get("/c/" + centerService.shortSlug(center)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(page.contains("Fiesta local"));
        assertFalse(page.contains("Muy lejos"), "solo los próximos 30 días");
    }

    @SuppressWarnings("unchecked")
    private static List<SpecialOverlapLine> overlaps(MvcResult result) {
        return (List<SpecialOverlapLine>) result.getFlashMap().get("specialOverlap");
    }

    private MvcResult add(LocalDate from, LocalDate to, String label, String opens, String closes, boolean accepted) throws Exception {
        MockHttpServletRequestBuilder request = addSpecial(TestUsers.WORKER_CENTER_1, from, to).param("label", label)
                .param("overlapAccepted", String.valueOf(accepted));
        if (opens == null) {
            request.param("closed", "true");
        } else {
            request.param("from1", opens).param("to1", closes);
        }
        return mvc.perform(request).andExpect(status().is3xxRedirection()).andReturn();
    }

    @Test
    void aDayOverAnotherDayAsksFirstAndKeepsTheNewOne() throws Exception {
        add(monday, null, "Nochebuena", "09:00", "14:00", false);

        MvcResult asked = add(monday, null, "Inventario", "10:00", "13:00", false);
        List<SpecialOverlapLine> lines = overlaps(asked);
        assertEquals(1, lines.size());
        assertFalse(lines.getFirst().rangeInvolved());
        assertEquals("09:00 - 14:00", lines.getFirst().before());
        assertEquals("10:00 - 13:00", lines.getFirst().after());
        assertEquals("09:00 - 14:00", openingHours.forCenter(center.getId()).hoursOn(monday), "sin aceptar no cambia nada");

        add(monday, null, "Inventario", "10:00", "13:00", true);
        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals("10:00 - 13:00", hours.hoursOn(monday));
        assertEquals("Inventario", hours.specialDay(monday).orElseThrow().label());
    }

    @Test
    void aRangeOverAnExistingDayKeepsTheMostRestrictiveThere() throws Exception {
        add(monday.plusDays(1), null, "Nochebuena", "09:00", "14:00", false);

        MvcResult asked = add(monday, monday.plusDays(2), "Vacaciones", "10:00", "20:00", false);
        List<SpecialOverlapLine> lines = overlaps(asked);
        assertEquals(1, lines.size(), "solo coincide el martes");
        assertTrue(lines.getFirst().rangeInvolved());
        assertEquals("10:00 - 14:00", lines.getFirst().after());
        assertTrue(openingHours.forCenter(center.getId()).specialDay(monday).isEmpty(), "sin aceptar no se guarda ningún día del rango");

        add(monday, monday.plusDays(2), "Vacaciones", "10:00", "20:00", true);
        OpeningHours hours = openingHours.forCenter(center.getId());
        assertEquals("10:00 - 20:00", hours.hoursOn(monday));
        assertEquals("10:00 - 14:00", hours.hoursOn(monday.plusDays(1)));
        assertEquals("Nochebuena", hours.specialDay(monday.plusDays(1)).orElseThrow().label());
        assertEquals("10:00 - 20:00", hours.hoursOn(monday.plusDays(2)));
    }

    @Test
    void aDayOverARangeKeepsTheMostRestrictiveAndClosedWins() throws Exception {
        add(monday, monday.plusDays(4), "Vacaciones", null, null, false);

        MvcResult asked = add(monday.plusDays(2), null, "Abrimos un rato", "10:00", "12:00", false);
        assertTrue(overlaps(asked).getFirst().rangeInvolved());
        assertEquals("Cerrado", overlaps(asked).getFirst().after());

        add(monday.plusDays(2), null, "Abrimos un rato", "10:00", "12:00", true);
        assertNull(openingHours.forCenter(center.getId()).hoursOn(monday.plusDays(2)), "sigue cerrado");
    }

    @Test
    void noOverlapSavesWithoutAsking() throws Exception {
        add(monday, null, "Nochebuena", "09:00", "14:00", false);
        MvcResult result = add(monday.plusDays(1), null, "Navidad", null, null, false);
        assertNull(overlaps(result));
        assertNotNull(result.getFlashMap().get("specialMessage"));
    }
}
