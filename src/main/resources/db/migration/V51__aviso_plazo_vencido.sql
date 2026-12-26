-- Una solicitud sin contestar ya no se rechaza al vencer su plazo (appointments.response_due_at): ese momento se avisa a
-- la clienta de que el centro aún no ha contestado (puede seguir esperando, pedir otra hora o anularla) y al centro de que
-- todavía puede aceptarla. Se rechaza sola 2 h antes de la cita (BookingService.RESPONSE_MARGIN_HOURS), o a su hora si
-- se pidió con menos margen. Así un día en que nadie mira el móvil a tiempo no hace perder una cita que se podía coger.
--  · appointments.overdue_notice_sent_at: cuándo se avisó de que había pasado el plazo (un solo aviso por plazo; vuelve
--    a nulo si la clienta cambia la hora o el centro retira su propuesta, que dan plazo nuevo).

ALTER TABLE appointments ADD COLUMN overdue_notice_sent_at TIMESTAMP(6);
