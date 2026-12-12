-- «Primeros pasos» del panel de un centro nuevo (carta, foto, horario, equipo, enlace y reserva de prueba).
-- Casi todo se deduce de otras tablas; aquí va lo que no:
--   link_shared_at: el dueño copió el enlace de reservar con el centro ya publicado.
--   works_alone: el dueño ha dicho que no tiene equipo (el paso «Invita a tu equipo» queda hecho).
--   first_client_booking_at: primera cita que pidió una clienta desde la web (la de prueba o una de verdad).
--   first_steps_done_at: la tarjeta terminó (o el dueño la ocultó) y ya no vuelve aunque luego falte algún paso.
ALTER TABLE centers ADD COLUMN link_shared_at TIMESTAMP(6);
ALTER TABLE centers ADD COLUMN works_alone BOOLEAN DEFAULT FALSE NOT NULL;
ALTER TABLE centers ADD COLUMN first_client_booking_at TIMESTAMP(6);
ALTER TABLE centers ADD COLUMN first_steps_done_at TIMESTAMP(6);

-- Los centros que ya no veían la tarjeta (publicados y con algo en la carta) no la vuelven a ver con los pasos nuevos
UPDATE centers SET first_steps_done_at = CURRENT_TIMESTAMP
WHERE published = TRUE
  AND EXISTS (SELECT 1 FROM treatments t WHERE t.center_id = centers.id AND t.hidden = FALSE);
