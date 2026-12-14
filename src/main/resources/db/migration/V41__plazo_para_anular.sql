-- Plazo mínimo para anular desde la web (Ajustes > Reservas).
--  · centers.client_cancel_hours: hasta cuántas horas antes de una cita confirmada puede la clienta anularla ella misma
--    desde «Mis citas» o con «No puedo ir» del recordatorio. Pasado el plazo tiene que llamar al centro.
--    0 = hasta que empieza (como hasta ahora, y así siguen todos los centros que ya existían).

ALTER TABLE centers ADD COLUMN client_cancel_hours INT DEFAULT 0 NOT NULL;
ALTER TABLE centers ADD CONSTRAINT ck_centers_client_cancel_hours CHECK (client_cancel_hours >= 0);
