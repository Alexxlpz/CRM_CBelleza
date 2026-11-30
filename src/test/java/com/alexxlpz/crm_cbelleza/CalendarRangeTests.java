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
import com.alexxlpz.crm_cbelleza.services.AppointmentService.CalendarRange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La agenda pide solo los días que enseña (no todo el historial del centro) y, si nada ha cambiado desde la última
 * vez, el servidor contesta 304 sin cuerpo.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CalendarRangeTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private TreatmentRepository treatments;
    @Autowired
    private AppointmentRepository appointments;

    private Appointment farAppointment(LocalDateTime at, User client) {
        User carlos = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow();
        Center center = carlos.getCenter();
        Treatment treatment = treatments.findByCenterId(center.getId()).getFirst();
        return appointments.saveAndFlush(Appointment.builder()
                .dateTime(at).treatment(treatment).center(center).client(client).worker(carlos)
                .status(AppointmentStatus.CONFIRMED).price(treatment.getPrice()).workerMessage("")
                .createdAt(LocalDateTime.now()).build());
    }

    private User newClient() {
        return users.save(User.builder().name("Lejana " + UUID.randomUUID())
                .email(UUID.randomUUID() + "@ejemplo.com").role(Role.CLIENT).build());
    }

    @Test
    void calendarDataOnlyBringsTheRequestedDays() throws Exception {
        User client = newClient();
        LocalDate far = LocalDate.now(ZoneId.of("Europe/Madrid")).plusDays(200);
        farAppointment(far.atTime(10, 0), client);

        // Sin rango: el mes actual con una semana de margen, así que la de dentro de 200 días no viene
        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(client.getName()))));
        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("desde", far.minusDays(3).toString()).param("hasta", far.plusDays(3).toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(client.getName())))
                .andExpect(content().string(containsString("\"from\":\"" + far.minusDays(3) + "\"")));
    }

    @Test
    void unchangedDataAnswersNotModified() throws Exception {
        MvcResult first = mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(status().isOk())
                .andReturn();
        String etag = first.getResponse().getHeader("ETag");
        assertNotNull(etag);

        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .header("If-None-Match", etag))
                .andExpect(status().isNotModified())
                .andExpect(content().string(""));

        // Una cita nueva en esos días cambia la huella
        farAppointment(LocalDate.now(ZoneId.of("Europe/Madrid")).plusDays(1).atTime(23, 0), newClient());
        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .header("If-None-Match", etag))
                .andExpect(status().isOk());
    }

    @Test
    void rangesThatAreTooLongOrBackwardsAreRefused() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Madrid"));
        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("desde", today.toString()).param("hasta", today.plusDays(400).toString()))
                .andExpect(status().is4xxClientError());
        mvc.perform(get("/worker/calendar/data").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1))
                        .param("desde", today.toString()).param("hasta", today.minusDays(1).toString()))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void monthRangeCoversTheMonthGridAndAWeekAround() {
        CalendarRange range = CalendarRange.around(LocalDate.of(2026, 11, 30));
        assertEquals(LocalDate.of(2026, 10, 25), range.from());
        assertEquals(LocalDate.of(2026, 12, 7), range.to());
    }
}
