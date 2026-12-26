-- Índices para la campana del equipo (se pinta en cada página de /worker), el resumen del mes del panel del dueño y
-- «Análisis», que ahora leen solo las citas y ventas que enseñan en vez de todo el historial del centro.
--  · appointments (center_id, status, date_time): citas de un centro en un estado entre dos fechas (visitas del mes,
--    solicitudes pendientes, confirmadas de hoy y mañana, confirmadas que el programador aún no ha completado).
--  · appointments (center_id, last_change_at): citas que han cambiado en las últimas 24 h, sea cual sea su fecha.
--  · product_sales (center_id, sold_at): lo vendido por el centro en un tramo; solo había índice por cliente.
CREATE INDEX ix_appointments_center_status_date ON appointments (center_id, status, date_time);
CREATE INDEX ix_appointments_center_last_change ON appointments (center_id, last_change_at);
CREATE INDEX ix_product_sales_center_sold ON product_sales (center_id, sold_at);
