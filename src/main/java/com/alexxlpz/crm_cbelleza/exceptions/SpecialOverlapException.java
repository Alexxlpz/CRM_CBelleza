package com.alexxlpz.crm_cbelleza.exceptions;

import com.alexxlpz.crm_cbelleza.services.HoursChangeService.SpecialOverlapLine;

import java.io.Serial;
import java.util.List;

/**
 * Algún día del horario especial nuevo ya tenía uno: no se guarda hasta que el dueño acepte lo que va a pasar con
 * cada uno (ventana «Aceptar / Cancelar» de Ajustes → Centro).
 */
public class SpecialOverlapException extends BusinessRuleException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final transient List<SpecialOverlapLine> lines;

    public SpecialOverlapException(List<SpecialOverlapLine> lines) {
        super(lines.size() == 1
                ? "Ese día ya tiene horario especial."
                : lines.size() + " de esos días ya tienen horario especial.");
        this.lines = List.copyOf(lines);
    }

    public List<SpecialOverlapLine> getLines() {
        return lines;
    }
}
