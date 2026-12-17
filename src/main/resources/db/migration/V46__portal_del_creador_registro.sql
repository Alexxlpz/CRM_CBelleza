-- Portal del creador, segunda parte (revisión del 17 dic):
--  · users.registered_at: cuándo la persona creó o activó su cuenta (contraseña o Google). Un cliente que un centro
--    apunta a mano tiene created_at desde entonces, pero registered_at solo cuando activa la cuenta: así cuenta como
--    cliente nuevo ese día y no el día en que lo apuntaron. Para las cuentas creadas desde V45 se copia created_at; las
--    de antes se quedan sin fecha, como en V45.
--  · admin_actions: registro de lo que se hace en el portal (entradas, altas publicadas o rechazadas, reseñas
--    moderadas, cierres por intentos fallidos), con la hora y la IP. Se borra a los 365 días (AdminActionLog).
--  · Índice de appointments.created_at: el portal cuenta las citas pedidas por fecha de creación (date_time ya tiene).

ALTER TABLE users ADD COLUMN registered_at TIMESTAMP(6);

UPDATE users SET registered_at = created_at
WHERE created_at IS NOT NULL AND (password IS NOT NULL OR google_id IS NOT NULL OR deleted_at IS NOT NULL);

CREATE INDEX ix_users_registered_at ON users (registered_at);

CREATE TABLE admin_actions (
    id          BIGSERIAL    PRIMARY KEY,
    action      VARCHAR(40)  NOT NULL,
    target_id   BIGINT,
    target_name VARCHAR(255),
    ip          VARCHAR(64),
    created_at  TIMESTAMP(6) NOT NULL
);

CREATE INDEX ix_admin_actions_created_at ON admin_actions (created_at);

CREATE INDEX IF NOT EXISTS ix_appointments_created_at ON appointments (created_at);
