package com.alexxlpz.crm_cbelleza.exceptions;

import java.io.Serial;

/** Una clienta que aún no ha confirmado su correo intenta pedir cita (EmailConfirmationService). */
public class EmailNotConfirmedException extends BusinessRuleException {
    @Serial
    private static final long serialVersionUID = 1L;

    public EmailNotConfirmedException(String email) {
        super("Antes de pedir cita, confirma tu correo con el código que te enviamos a " + email + ".");
    }
}
