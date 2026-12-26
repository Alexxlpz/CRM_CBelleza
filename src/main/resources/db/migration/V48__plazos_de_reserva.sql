-- Plazos de las reservas desde la web (Ajustes > Reservas).
--  · centers.request_response_hours: horas que tiene el centro para contestar una solicitud desde que la clienta la
--    pide. Antes no había plazo: si nadie la contestaba, a la clienta no le llegaba nada y al llegar la hora quedaba
--    «Sin respuesta». 12 por defecto, también en los centros que ya existían.
--  · centers.min_notice_hours: antelación mínima para pedir o cambiar una cita desde la web (el equipo no tiene mínimo
--    en la agenda). 0 en los centros que ya existían, como hasta ahora; los que se dan de alta desde hoy nacen con 2
--    (CenterRegistrationService).
--  · appointments.response_due_at: hasta cuándo (hora local del centro, como date_time) puede el centro contestar la
--    solicitud; después se rechaza sola y se avisa a la clienta. Nulo en lo que no es una solicitud.
--  · appointments.response_reminder_sent_at: cuándo se avisó al centro de que la solicitud vence pronto (un solo correo).
-- Las solicitudes pendientes que ya existían reciben el plazo desde ahora (12 h, o 2 h antes de la cita si es antes; si
-- tampoco da tiempo, la hora de la cita), contado con la hora de la conexión, que es la del servidor: en un centro de
-- otra zona horaria el primer plazo puede quedar unas horas más largo o más corto.

ALTER TABLE centers ADD COLUMN request_response_hours INT DEFAULT 12 NOT NULL;
ALTER TABLE centers ADD CONSTRAINT ck_centers_request_response_hours CHECK (request_response_hours > 0);
ALTER TABLE centers ADD COLUMN min_notice_hours INT DEFAULT 0 NOT NULL;
ALTER TABLE centers ADD CONSTRAINT ck_centers_min_notice_hours CHECK (min_notice_hours >= 0);

ALTER TABLE appointments ADD COLUMN response_due_at TIMESTAMP(6);
ALTER TABLE appointments ADD COLUMN response_reminder_sent_at TIMESTAMP(6);
CREATE INDEX ix_appointments_status_response_due ON appointments (status, response_due_at);

UPDATE appointments
SET response_due_at = CASE
        WHEN date_time - INTERVAL '2' HOUR > LOCALTIMESTAMP
            THEN LEAST(LOCALTIMESTAMP + INTERVAL '12' HOUR, date_time - INTERVAL '2' HOUR)
        ELSE date_time
    END
WHERE status = 'PENDING' AND date_time > LOCALTIMESTAMP;
