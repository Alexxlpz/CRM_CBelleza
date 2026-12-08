-- Denunciar reseñas (auditoría del 7 dic 2026, P3). Antes una reseña con insultos o datos de otras personas solo se
-- podía quitar tocando la base de datos. Ahora el dueño del centro la denuncia con un motivo, administración recibe un
-- correo y, desde su sesión, la oculta o la deja publicada.
--  · reported_at / report_reason / reported_by_id: la denuncia del centro (una abierta a la vez).
--  · report_resolved_at: cuándo la revisó administración (nulo = pendiente).
--  · hidden_at: oculta por administración. No sale en la ficha pública ni cuenta en la nota; el centro la sigue viendo.

ALTER TABLE reviews ADD COLUMN reported_at TIMESTAMP(6);
ALTER TABLE reviews ADD COLUMN report_reason VARCHAR(500);
ALTER TABLE reviews ADD COLUMN reported_by_id BIGINT;
ALTER TABLE reviews ADD COLUMN report_resolved_at TIMESTAMP(6);
ALTER TABLE reviews ADD COLUMN hidden_at TIMESTAMP(6);
ALTER TABLE reviews ADD CONSTRAINT fk_reviews_reported_by FOREIGN KEY (reported_by_id) REFERENCES users (id) ON DELETE SET NULL;
