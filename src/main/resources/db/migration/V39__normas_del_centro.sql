-- Normas del centro: texto libre que escribe el dueño en «Mi Centro» > Reservas (avisar si no puede venir,
-- llegar unos minutos antes...). La clienta lo lee en la ficha pública del centro y antes de pedir la cita.
-- Nulo = el centro no tiene normas escritas.
ALTER TABLE centers ADD COLUMN booking_rules VARCHAR(1000);
