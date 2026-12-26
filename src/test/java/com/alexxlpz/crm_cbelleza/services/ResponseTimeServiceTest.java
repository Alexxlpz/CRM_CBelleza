package com.alexxlpz.crm_cbelleza.services;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Cálculo del plazo automático para contestar las solicitudes (ResponseTimeService), sin base de datos. */
class ResponseTimeServiceTest {

    @Test
    void withFewerThanTenAnsweredThereIsNoUsualTime() {
        assertNull(ResponseTimeService.usualMinutes(List.of(30, 60, 90)));
    }

    @Test
    void theUsualTimeIsWhatNineOutOfTenTakeAtMost() {
        List<Integer> minutes = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            minutes.add(i * 10);   // de 10 a 200 min
        }
        Collections.shuffle(minutes);
        assertEquals(180, ResponseTimeService.usualMinutes(minutes), "el 18.º de 20");
    }

    @Test
    void theDeadlineAddsAQuarterAndStaysBetweenFourAndTwentyFourHours() {
        assertEquals(4, ResponseTimeService.automaticHours(120), "2 h + 25 % = 2,5 h, pero nunca menos de 4 h");
        assertEquals(5, ResponseTimeService.automaticHours(210), "3 h 30 min + 25 % = 4 h 23 min → 5 h");
        assertEquals(15, ResponseTimeService.automaticHours(720), "si vencen a las 12 h, sube a 15 h");
        assertEquals(24, ResponseTimeService.automaticHours(3000), "nunca más de 24 h");
    }

    @Test
    void usualTimeReadsLikeAPerson() {
        assertEquals("45 min", ResponseTimeService.durationText(43));
        assertEquals("5 min", ResponseTimeService.durationText(1));
        assertEquals("1 h 30 min", ResponseTimeService.durationText(82));
        assertEquals("3 h", ResponseTimeService.durationText(180));
        assertEquals("12 h", ResponseTimeService.durationText(717));
    }
}
