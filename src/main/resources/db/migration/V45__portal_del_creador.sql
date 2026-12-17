-- Portal del creador (AdminPortalController): estadísticas generales de Cuquora.
--  · users.created_at: cuándo se creó cada cuenta (para «clientes nuevos»). Las de antes de esta versión se quedan
--    sin fecha: cuentan en los totales, pero no como nuevas en ningún periodo (una fecha inventada falsearía las gráficas).
--  · user_activity_days: una fila por cuenta y día en que la usó con la sesión iniciada (UserActivityService), para
--    contar los usuarios activos de cada día. No guarda qué hizo ni a qué hora. Se borra con la cuenta.

ALTER TABLE users ADD COLUMN created_at TIMESTAMP(6);

CREATE TABLE user_activity_days (
    user_id BIGINT NOT NULL,
    day     DATE   NOT NULL,
    CONSTRAINT pk_user_activity_days PRIMARY KEY (user_id, day),
    CONSTRAINT fk_user_activity_days_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

CREATE INDEX ix_user_activity_days_day ON user_activity_days (day);
