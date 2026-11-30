package com.alexxlpz.crm_cbelleza.exceptions;

import com.alexxlpz.crm_cbelleza.services.BookingService.OutsideHoursLine;

import java.io.Serial;
import java.util.List;

/**
 * El horario nuevo deja fuera citas por venir: no se guarda hasta que el dueño lo confirme. Lleva las citas para
 * enseñarlas en el aviso de la pantalla del horario.
 */
public class OutsideHoursException extends BusinessRuleException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final transient List<OutsideHoursLine> lines;

    public OutsideHoursException(List<OutsideHoursLine> lines) {
        super(lines.size() == 1
                ? "Con este horario queda fuera 1 cita. Revísala antes de guardar."
                : "Con este horario quedan fuera " + lines.size() + " citas. Revísalas antes de guardar.");
        this.lines = List.copyOf(lines);
    }

    public List<OutsideHoursLine> getLines() {
        return lines;
    }
}
