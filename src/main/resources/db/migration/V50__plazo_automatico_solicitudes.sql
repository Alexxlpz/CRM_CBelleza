-- Plazo automático para contestar las solicitudes (Ajustes > Reservas). En vez de que el dueño adivine si su equipo
-- contesta en 2, 6, 12 o 24 h, Cuquora lo calcula con lo que tarda de verdad en contestar (ResponseTimeService).
--  · centers.request_response_auto: el plazo sale de esos tiempos (por defecto). Si es FALSE, manda
--    request_response_hours, que sigue siendo lo que elige el dueño a mano.
--  · appointments.awaiting_since: desde cuándo espera la solicitud respuesta del centro (hora del servidor, como
--    last_change_at). Vuelve a empezar si la clienta cambia la hora o el centro retira su propuesta; nulo al contestarla.
--  · appointments.response_minutes: lo que tardó el centro en contestar (aceptar, rechazar o proponer otra hora). Si
--    venció sin respuesta, todo el plazo que tuvo: así el cálculo sube cuando no les da tiempo.
-- Las solicitudes pendientes que ya existían empiezan a contar desde que se pidieron. No se reconstruyen tiempos de antes
-- de esta versión: last_change_at se pisa con cada cambio y no dice cuándo se contestó.

ALTER TABLE centers ADD COLUMN request_response_auto BOOLEAN DEFAULT TRUE NOT NULL;

ALTER TABLE appointments ADD COLUMN awaiting_since TIMESTAMP(6);
ALTER TABLE appointments ADD COLUMN response_minutes INT;
ALTER TABLE appointments ADD CONSTRAINT ck_appointments_response_minutes CHECK (response_minutes >= 0);
CREATE INDEX ix_appointments_center_response ON appointments (center_id, created_at, response_minutes);

UPDATE appointments SET awaiting_since = created_at WHERE status = 'PENDING' AND response_due_at IS NOT NULL;
