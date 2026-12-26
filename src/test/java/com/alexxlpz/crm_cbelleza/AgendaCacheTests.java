package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours;
import com.alexxlpz.crm_cbelleza.booking.OpeningHours.SpecialDay;
import com.alexxlpz.crm_cbelleza.entities.AgendaBlock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.forms.OpeningHoursForm;
import com.alexxlpz.crm_cbelleza.repositories.AgendaBlockRepository;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.services.AgendaCache;
import com.alexxlpz.crm_cbelleza.services.CenterService;
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import com.alexxlpz.crm_cbelleza.services.TreatmentService;
import com.alexxlpz.crm_cbelleza.services.WorkerHoursService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Caché de los huecos libres ({@link AgendaCache}): el buscador y el selector de hora ven al momento cualquier cambio de
 * la agenda (bloqueos, citas, quién hace un tratamiento, horario del centro, días especiales, horario de un profesional,
 * antelación mínima) y nunca enseñan a una clienta lo que depende de otra.
 * <p>
 * Sin {@code @Transactional} a propósito: la caché solo trabaja en transacciones de solo lectura (las de las peticiones
 * públicas) y se vacía al confirmarse un cambio. Cada test deja la agenda de Centro Histórico como estaba.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AgendaCacheTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CenterRepository centers;
    @Autowired
    private AgendaBlockRepository blocks;
    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private TreatmentService treatmentService;
    @Autowired
    private OpeningHoursService openingHours;
    @Autowired
    private WorkerHoursService workerHours;
    @Autowired
    private CenterService centerService;
    @Autowired
    private AgendaCache cache;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private Center center;
    private User carlos;
    private User lucia;
    /** Un lunes de dentro de unos cuatro meses: sin citas ni bloqueos de los datos de ejemplo ni de otros tests. */
    private LocalDate monday;
    private final List<Long> createdBlocks = new ArrayList<>();
    private final List<Long> createdAppointments = new ArrayList<>();

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        lucia = users.findByEmailIgnoreCase("lucia.romero@cbelleza.com").orElseThrow();
        center = centers.findById(carlos.getCenter().getId()).orElseThrow();
        LocalDate day = CenterClock.now(clock, center).toLocalDate().plusDays(120);
        while (day.getDayOfWeek() != DayOfWeek.MONDAY) {
            day = day.plusDays(1);
        }
        monday = day;
    }

    @AfterEach
    void tearDown() {
        createdBlocks.forEach(blocks::deleteById);
        createdAppointments.forEach(appointments::deleteById);
        cache.clear();
    }

    @Test
    void aBlockTakesAndFreesTheSlotAtOnce() throws Exception {
        String ten = slot(monday, 10, 0);
        assertFalse(occupied("", null).contains(ten));

        AgendaBlock block = blocks.save(AgendaBlock.builder().center(center).startsAt(monday.atTime(10, 0))
                .endsAt(monday.atTime(11, 0)).reason("Revisión de la caldera").build());
        createdBlocks.add(block.getId());
        List<String> afterBlock = occupied("", null);
        assertTrue(afterBlock.contains(ten), "el bloqueo se ve en la siguiente petición");
        assertTrue(afterBlock.contains(slot(monday, 10, 30)));

        blocks.deleteById(block.getId());
        createdBlocks.remove(block.getId());
        assertFalse(occupied("", null).contains(ten), "y al quitarlo vuelve a estar libre");
    }

    @Test
    void theSecondRequestComesFromTheCache() throws Exception {
        String ten = slot(monday, 10, 0);
        assertFalse(occupied("", null).contains(ten));
        // Escrito por fuera de la app (sin pasar por Hibernate): la caché no se entera hasta que se vacía
        jdbc.update("INSERT INTO agenda_blocks (center_id, starts_at, ends_at, reason) VALUES (?, ?, ?, 'Por fuera')",
                center.getId(), monday.atTime(10, 0), monday.atTime(11, 0));
        try {
            assertFalse(occupied("", null).contains(ten), "la segunda petición sale de la caché");
            cache.clear();
            assertTrue(occupied("", null).contains(ten));
        } finally {
            jdbc.update("DELETE FROM agenda_blocks WHERE center_id = ? AND reason = 'Por fuera'", center.getId());
        }
    }

    @Test
    void aNewAppointmentAndWhoDoesTheTreatmentChangeTheSlots() throws Exception {
        Treatment treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> !t.isHidden() && t.getWorkerIds().isEmpty()).findFirst().orElseThrow();
        String query = "treatmentId=" + treatment.getId();
        // Lunes a las 16:00 Lucía tiene la agenda bloqueada, pero Carlos está libre
        String four = slot(monday, 16, 0);
        AgendaBlock luciaBusy = blocks.save(AgendaBlock.builder().center(center).worker(lucia)
                .startsAt(monday.atTime(16, 0)).endsAt(monday.atTime(17, 0)).reason("Formación").build());
        createdBlocks.add(luciaBusy.getId());
        assertFalse(occupied(query, null).contains(four));

        // Solo lo hace Lucía (cambia la colección treatment_workers): a las 16:00 ya no hay nadie
        treatmentService.setWorkers(center.getId(), treatment.getId(), List.of(lucia.getId()));
        try {
            assertTrue(occupied(query, null).contains(four));
        } finally {
            treatmentService.setWorkers(center.getId(), treatment.getId(), List.of());
        }
        assertFalse(occupied(query, null).contains(four));

        // Una cita confirmada de Carlos a esa hora la ocupa para quien le pide a él
        String withCarlos = "workerId=" + carlos.getId();
        assertFalse(occupied(withCarlos, null).contains(four));
        Appointment taken = appointments.save(Appointment.builder().dateTime(monday.atTime(16, 0)).treatment(treatment)
                .center(center).client(users.findByEmailIgnoreCase("sofia@gmail.com").orElseThrow()).worker(carlos)
                .status(AppointmentStatus.CONFIRMED).createdAt(LocalDateTime.now(clock)).build());
        createdAppointments.add(taken.getId());
        assertTrue(occupied(withCarlos, null).contains(four));
    }

    @Test
    void changingHoursSpecialDaysAndWorkerHoursIsSeenAtOnce() throws Exception {
        // Día especial (y quitarlo, que se borra con una consulta directa)
        LocalDate special = monday.plusDays(1);
        assertFalse(specialDays().containsKey(special.toString()));
        openingHours.saveSpecialDays(center.getId(), List.of(SpecialDay.closed(special, "Fiesta local")));
        try {
            assertTrue(specialDays().containsKey(special.toString()));
        } finally {
            openingHours.removeSpecialDay(center.getId(), special);
        }
        assertFalse(specialDays().containsKey(special.toString()));

        // Horario de Lucía: con uno propio de mañanas, a las 16:00 ya no está; al quitárselo (borrado directo, sin
        // pasar por Hibernate) vuelve a trabajar todo el horario del centro
        String withLucia = "workerId=" + lucia.getId();
        String four = slot(monday, 16, 0);
        assertTrue(workerHours.forWorker(lucia.getId()).isEmpty());
        assertFalse(occupied(withLucia, null).contains(four));
        List<OpeningHours.Period> mornings = new ArrayList<>();
        for (DayOfWeek day : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)) {
            mornings.add(new OpeningHours.Period(day, LocalTime.of(9, 0), LocalTime.of(15, 0)));
        }
        workerHours.replace(center.getId(), lucia.getId(), true, formOf(new OpeningHours(30, mornings)));
        try {
            assertTrue(occupied(withLucia, null).contains(four));
        } finally {
            workerHours.replace(center.getId(), lucia.getId(), false, null);
        }
        assertFalse(occupied(withLucia, null).contains(four));

        // Horario semanal del centro: el lunes abre solo por la mañana
        OpeningHours weekly = openingHours.forCenter(center.getId());
        List<OpeningHours.Period> mondayMorning = new ArrayList<>(weekly.periods().stream()
                .filter(p -> p.day() != DayOfWeek.MONDAY).toList());
        mondayMorning.add(new OpeningHours.Period(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)));
        assertEquals(List.of(List.of(540, 1200)), days().get("1"));
        openingHours.save(center.getId(), new OpeningHours(weekly.slotMinutes(), mondayMorning));
        try {
            assertEquals(List.of(List.of(540, 840)), days().get("1"));
        } finally {
            openingHours.save(center.getId(), new OpeningHours(weekly.slotMinutes(), weekly.periods()));
        }
        assertEquals(List.of(List.of(540, 1200)), days().get("1"));
    }

    @Test
    void minimumNoticeIsAppliedOnEveryRequest() throws Exception {
        int before = occupied("", null).size();
        centerService.setMinNoticeHours(center.getId(), 48);
        try {
            String body = body("", null);
            assertEquals(48, (Integer) JsonPath.read(body, "$.minNoticeHours"));
            assertTrue(((List<?>) JsonPath.read(body, "$.occupied")).size() > before);
        } finally {
            centerService.setMinNoticeHours(center.getId(), 0);
        }
        assertEquals(before, occupied("", null).size());
    }

    @Test
    void theAppointmentBeingChangedOnlyFreesItsOwnersSlot() throws Exception {
        User sofia = users.findByEmailIgnoreCase("sofia@gmail.com").orElseThrow();
        Treatment treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> !t.isHidden() && t.getWorkerIds().isEmpty()).findFirst().orElseThrow();
        Appointment mine = appointments.save(Appointment.builder().dateTime(monday.atTime(10, 0)).treatment(treatment)
                .center(center).client(sofia).worker(carlos).status(AppointmentStatus.CONFIRMED)
                .createdAt(LocalDateTime.now(clock)).build());
        createdAppointments.add(mine.getId());
        String query = "workerId=" + carlos.getId() + "&changing=" + mine.getId();
        String ten = slot(monday, 10, 0);

        // Sofía mueve su cita: su hueco cuenta como libre (y queda guardado para ella)
        assertFalse(occupied(query, TestUsers.as(users, "sofia@gmail.com")).contains(ten));
        // Nadie más lo ve libre, aunque mande el mismo parámetro
        assertTrue(occupied(query, null).contains(ten));
        assertTrue(occupied(query, TestUsers.as(users, "lucia@gmail.com")).contains(ten));
        assertFalse(occupied(query, TestUsers.as(users, "sofia@gmail.com")).contains(ten));
    }

    @Test
    void theFirstSlotInTheSearchFollowsTheAgenda() throws Exception {
        String before = (String) card().get("firstSlot");
        assertNotNull(before);
        LocalDateTime now = CenterClock.now(clock, center);
        AgendaBlock closed = blocks.save(AgendaBlock.builder().center(center).startsAt(now.minusHours(1))
                .endsAt(now.plusDays(16)).reason("Obras").build());
        createdBlocks.add(closed.getId());
        assertNull(card().get("firstSlot"));

        blocks.deleteById(closed.getId());
        createdBlocks.remove(closed.getId());
        assertEquals(before, card().get("firstSlot"));
    }

    // ------------------------------------------------------------------

    private static String slot(LocalDate day, int hour, int minute) {
        return day.atTime(hour, minute).toString();
    }

    private String body(String query, RequestPostProcessor who) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/centers/" + center.getId() + "/availability" + (query.isEmpty() ? "" : "?" + query));
        if (who != null) {
            request.with(who);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return response.getContentAsString();
    }

    private List<String> occupied(String query, RequestPostProcessor who) throws Exception {
        return JsonPath.read(body(query, who), "$.occupied");
    }

    private Map<String, Object> specialDays() throws Exception {
        return JsonPath.read(body("", null), "$.special");
    }

    private Map<String, List<List<Integer>>> days() throws Exception {
        return JsonPath.read(body("", null), "$.days");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> card() throws Exception {
        List<Map<String, Object>> all = JsonPath.read(mvc.perform(get("/api/centers?size=50"))
                .andReturn().getResponse().getContentAsString(), "$");
        return all.stream().filter(c -> center.getId().equals(((Number) c.get("id")).longValue())).findFirst().orElseThrow();
    }

    private static OpeningHoursForm formOf(OpeningHours hours) {
        List<Integer> days = new ArrayList<>();
        List<String> from = new ArrayList<>();
        List<String> to = new ArrayList<>();
        hours.periods().forEach(p -> {
            days.add(p.day().getValue());
            from.add(p.opens().toString());
            to.add(p.closes().toString());
        });
        return new OpeningHoursForm(days, from, to);
    }
}
