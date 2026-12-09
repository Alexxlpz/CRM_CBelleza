-- Confirmar asistencia (S2 del plan de mejoras, 9 dic 2026). El recordatorio de las 24 h trae «Confirmo» y «No puedo ir»
-- con un enlace secreto que no pide iniciar sesión (también sirve a las clientas sin cuenta). La agenda marca quién ha
-- confirmado y «No puedo ir» anula la cita y avisa al centro, como si la anulara desde «Mis citas».
--  · attendance_token_hash: huella SHA-256 del enlace del último recordatorio (nunca el enlace). Vale hasta la hora de la
--    cita; si la cita cambia de hora se borra junto con la confirmación, y el recordatorio de la hora nueva trae otro.
--  · attendance_confirmed_at: cuándo pulsó «Confirmo» (nulo = no ha contestado).

ALTER TABLE appointments ADD COLUMN attendance_token_hash VARCHAR(64);
ALTER TABLE appointments ADD COLUMN attendance_confirmed_at TIMESTAMP(6);
ALTER TABLE appointments ADD CONSTRAINT uk_appointments_attendance_token UNIQUE (attendance_token_hash);
