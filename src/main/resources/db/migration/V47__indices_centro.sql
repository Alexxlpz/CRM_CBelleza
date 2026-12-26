-- Índices para las consultas que hace cada pantalla del centro.
-- users.center_id: el equipo del centro se busca en casi todas las páginas de /worker y en el buscador; PostgreSQL
-- no crea índice para una clave ajena.
-- appointments (center_id, date_time): la agenda, el panel y la disponibilidad piden las citas de un centro entre dos
-- fechas; con un índice para cada columna por separado solo se aprovecha uno.
CREATE INDEX ix_users_center ON users (center_id);
CREATE INDEX ix_appointments_center_date ON appointments (center_id, date_time);
