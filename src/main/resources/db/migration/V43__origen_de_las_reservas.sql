-- Origen de las reservas: por dónde llegó la clienta que pidió la cita desde la web (BookingSource: INSTAGRAM, GOOGLE,
-- WHATSAPP, FACEBOOK, TIKTOK, QR, CUQUORA, REPEAT o DIRECT si no se sabe). Las citas que crea el centro desde la agenda
-- y las de antes de esta versión se quedan sin origen (NULL) y «Análisis» no las cuenta.

ALTER TABLE appointments ADD COLUMN booking_source VARCHAR(20);
