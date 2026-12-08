package com.alexxlpz.crm_cbelleza.mail;

import java.util.List;

/** Correo listo para enviar. {@code replyTo} es opcional; {@code attachments}, vacío si no lleva adjuntos. */
public record EmailMessage(String to, String replyTo, String replyToName, String subject, String htmlBody,
                           List<Attachment> attachments) {

    public EmailMessage {
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public EmailMessage(String to, String replyTo, String replyToName, String subject, String htmlBody) {
        this(to, replyTo, replyToName, subject, htmlBody, List.of());
    }

    /** Un archivo adjunto, p. ej. la cita en .ics para añadirla al calendario. */
    public record Attachment(String fileName, String contentType, byte[] content) {
    }
}
