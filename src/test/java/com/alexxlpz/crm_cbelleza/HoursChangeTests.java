package com.alexxlpz.crm_cbelleza;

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
import com.alexxlpz.crm_cbelleza.services.OpeningHoursService;
import com.alexxlpz.crm_cbelleza.services.WorkerHoursService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cambiar el horario del centro o de un profesional avisa de las citas por venir que quedan fuera antes de guardar;
 * con «Guardar igualmente» se rechazan las solicitudes, se recortan las propuestas y las confirmadas se quedan.
 * Centro Histórico abre de lunes a viernes de 9 a 20 y el sábado de 10 a 14.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class HoursChangeTests {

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
    private WorkerHoursService workerHours;

    private User carlos;
    private User lucia;
    private Center center;
    private Treatment treatment;
    /** Un lunes dentro de dos semanas, lejos de las citas de demostración de hoy y mañana. */
    private LocalDate monday;

    @BeforeEach
    void setUp() {
        carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        lucia = users.findByEmailIgnoreCase(LUCIA).orElseThrow();
        center = carlos.getCenter();
        treatment = treatments.findByCenterId(center.getId()).stream()
                .filter(t -> t.getDuration() <= 60).findFirst().orElseThrow();
        monday = LocalDate.now(ZoneId.of("Europe/Madrid")).plusWeeks(2).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private User newClient(String name) {
        return users.save(User.builder().name(name + " " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").role(Role.CLIENT).build());
    }

    private Appointment save(User client, User worker, LocalTime at, AppointmentStatus status) {
        return appointments.saveAndFlush(Appointment.builder()
                .dateTime(monday.atTime(at)).treatment(treatment).center(center).client(client).worker(worker)
                .status(status).price(treatment.getPrice()).workerMessage("").createdAt(LocalDateTime.now())
                .build());
    }

    /** Lunes a viernes de 9 a 14 (sin tardes ni sábado). */
    private MvcResult postMorningsOnly(boolean confirmed) throws Exception {
        return mvc.perform(post("/worker/center/hours").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("hoursDay", "1", "2", "3", "4", "5")
                        .param("hoursFrom", "09:00", "09:00", "09:00", "09:00", "09:00")
                        .param("hoursTo", "14:00", "14:00", "14:00", "14:00", "14:00")
                        .param("confirmed", String.valueOf(confirmed)))
                .andExpect(status().is3xxRedirection())
                .andReturn();
    }

    @SuppressWarnings("unchecked")
    private static List<OutsideHoursLine> outside(MvcResult result) {
        return (List<OutsideHoursLine>) result.getFlashMap().get("hoursOutside");
    }

    @Test
    void centerHoursThatLeaveAppointmentsOutsideAreNotSavedUntilConfirmed() throws Exception {
        User confirmedClient = newClient("Confirmada");
        User pendingClient = newClient("Pendiente");
        User morningClient = newClient("Mañana");
        save(confirmedClient, carlos, LocalTime.of(17, 0), AppointmentStatus.CONFIRMED);
        save(pendingClient, carlos, LocalTime.of(18, 0), AppointmentStatus.PENDING);
        save(morningClient, carlos, LocalTime.of(10, 0), AppointmentStatus.CONFIRMED);

        List<OutsideHoursLine> lines = outside(postMorningsOnly(false));

        assertTrue(lines.stream().anyMatch(l -> l.client().equals(confirmedClient.getName()) && l.confirmed()));
        assertTrue(lines.stream().anyMatch(l -> l.client().equals(pendingClient.getName()) && !l.confirmed()));
        assertTrue(lines.stream().noneMatch(l -> l.client().equals(morningClient.getName())), "La de las 10:00 cabe");
        // Sin guardar: el lunes sigue cerrando a las 20:00
        assertEquals("09:00 - 20:00", openingHours.forCenter(center.getId()).hoursOf(DayOfWeek.MONDAY));
    }

    @Test
    void confirmingRejectsRequestsAndKeepsConfirmedAppointments() throws Exception {
        Appointment confirmed = save(newClient("Confirmada"), carlos, LocalTime.of(17, 0), AppointmentStatus.CONFIRMED);
        Appointment pending = save(newClient("Pendiente"), carlos, LocalTime.of(18, 0), AppointmentStatus.PENDING);

        MvcResult result = postMorningsOnly(true);

        assertNull(outside(result));
        assertEquals("Horario guardado. Los clientes ya solo pueden reservar dentro de él.", result.getFlashMap().get("hoursMessage"));
        assertEquals("09:00 - 14:00", openingHours.forCenter(center.getId()).hoursOf(DayOfWeek.MONDAY));
        assertEquals(AppointmentStatus.CONFIRMED, appointments.findById(confirmed.getId()).orElseThrow().getStatus());
        Appointment rejected = appointments.findById(pending.getId()).orElseThrow();
        assertEquals(AppointmentStatus.REJECTED, rejected.getStatus());
        assertTrue(rejected.getWorkerMessage().contains("ha cambiado su horario"));
    }

    @Test
    void workerHoursOnlyLookAtThatWorkersAppointments() throws Exception {
        User luciaClient = newClient("De Lucía");
        User carlosClient = newClient("De Carlos");
        Appointment luciaPending = save(luciaClient, lucia, LocalTime.of(16, 0), AppointmentStatus.PENDING);
        save(carlosClient, carlos, LocalTime.of(16, 0), AppointmentStatus.CONFIRMED);

        MvcResult first = mvc.perform(post("/worker/center/team/" + lucia.getId() + "/horario").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("custom", "true")
                        .param("hoursDay", "1").param("hoursFrom", "09:00").param("hoursTo", "13:00"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("hoursOutside"))
                .andReturn();
        List<OutsideHoursLine> lines = outside(first);
        assertTrue(lines.stream().anyMatch(l -> l.client().equals(luciaClient.getName())));
        assertTrue(lines.stream().noneMatch(l -> l.client().equals(carlosClient.getName())));
        assertTrue(workerHours.forWorker(lucia.getId()).isEmpty(), "Sin confirmar no se guarda");

        mvc.perform(post("/worker/center/team/" + lucia.getId() + "/horario").with(csrf())
                        .with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("custom", "true").param("confirmed", "true")
                        .param("hoursDay", "1").param("hoursFrom", "09:00").param("hoursTo", "13:00"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("teamMessage"));
        assertFalse(workerHours.forWorker(lucia.getId()).isEmpty());
        assertEquals(AppointmentStatus.REJECTED, appointments.findById(luciaPending.getId()).orElseThrow().getStatus());
    }

    @Test
    void hoursThatLeaveNothingOutsideSaveStraightAway() throws Exception {
        // Más horas que ahora y todos los días: ninguna cita queda fuera. Con el sábado hasta las 15:00 fallaba en las
        // semanas en que los datos de ejemplo ponen una cita el sábado por la tarde
        MvcResult result = mvc.perform(post("/worker/center/hours").with(csrf()).with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("hoursDay", "1", "2", "3", "4", "5", "6", "7")
                        .param("hoursFrom", "08:00", "08:00", "08:00", "08:00", "08:00", "08:00", "08:00")
                        .param("hoursTo", "21:00", "21:00", "21:00", "21:00", "21:00", "21:00", "21:00"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertNull(outside(result));
        assertEquals("08:00 - 21:00", openingHours.forCenter(center.getId()).hoursOf(DayOfWeek.MONDAY));
    }
}
