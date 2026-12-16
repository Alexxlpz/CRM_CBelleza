package com.alexxlpz.crm_cbelleza.forms;

/**
 * Día (o días seguidos) con horario especial tal como llega de «Ajustes» > Horario: fecha de inicio, fecha de fin
 * opcional («del 22 al 31»), nombre opcional, si cierra y, si abre, uno o dos tramos ("09:00"), y si ya ha aceptado
 * lo que pasa con los días que tenían horario especial.
 * La validación está en {@code OpeningHoursService.parseSpecialDays}.
 */
public record SpecialDayForm(String dateFrom, String dateTo, String label, Boolean closed,
                             String from1, String to1, Boolean split, String from2, String to2, Boolean overlapAccepted) {

    /** Ha aceptado la ventana de días que ya tenían horario especial («Aceptar»). */
    public boolean overlapAcceptedFlag() {
        return Boolean.TRUE.equals(overlapAccepted);
    }

    /** Cerrado todo el día (sin marcar, abre con otro horario). */
    public boolean closedDay() {
        return Boolean.TRUE.equals(closed);
    }

    /** Jornada partida: dos tramos. */
    public boolean splitDay() {
        return Boolean.TRUE.equals(split);
    }
}
