package com.alexxlpz.crm_cbelleza.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppointmentCalendarDTO {
    private Long id;
    private String dateTime;
    private String status;
    private String workerMessage;
    private Boolean isNewClient;
    private String guestName;
    private String guestPhone;
    private ClientDTO client;
    private WorkerDTO worker;
    private TreatmentDTO treatment;
    /** Lo que se cobra por la cita (puede no ser el precio de la carta). */
    private Double price;
    /** Hora anterior si el centro la movió. */
    private String previousDateTime;
    /** Horas propuestas al cliente (solo en citas PROPOSED). */
    private List<ProposalDTO> proposals;
    private String proposalExpiresAt;
    /** Solicitud: si nadie la contesta antes de esta hora, se rechaza sola y se avisa a la clienta. */
    private String responseDueAt;
    /** Plazo para contestar la solicitud y hasta cuándo se puede aceptar, ya escrito (RequestDeadlineText). */
    private String responseText;
    /** Resumen del tratamiento realizado y si es un aviso. */
    private String treatmentSummary;
    private boolean treatmentAlert;
    /** La cita ya ha empezado: se puede escribir su resumen. */
    private boolean summaryEditable;
    /** Fotos y vídeos del resumen (solo el equipo del centro). */
    private List<MediaDTO> media;
    /**
     * La clienta tiene cuenta y no ha dado su consentimiento al centro para guardar datos de salud: el modal del
     * resumen enseña la casilla (sin ella no se guarda texto nuevo ni fotos o vídeos; el precio sí).
     */
    private boolean healthConsentMissing;
    /** Avisos que el cliente tiene en otras citas del centro (reacciones, productos que no le sientan bien...). */
    private List<ClientAlertDTO> clientAlerts;
    /** Lo que dice de alergias la ficha técnica del cliente en el centro (nulo si nada). */
    private String clientAllergies;
    /** Citas del centro a las que el cliente no se presentó. */
    private int clientNoShows;
    /** Solicitud en la que el cliente ha elegido profesional (sale en «La atiende»). */
    private boolean workerChosenByClient;
    /** Abre WhatsApp con el chat del cliente y un saludo sobre esta cita (nulo si no hay un teléfono válido). */
    private String whatsAppUrl;
    /**
     * Le llegan los correos de sus citas (tiene correo de verdad, no ha borrado la cuenta y el centro está publicado):
     * la agenda dice tras cada cambio si se ha enterado o si hay que avisarle por WhatsApp.
     */
    private boolean clientGetsEmail;
    /** Ha pulsado «Confirmo» en el recordatorio de las 24 h. */
    private boolean attendanceConfirmed;
    /** Le ha llegado el recordatorio con «Confirmo» y «No puedo ir» y aún no ha contestado (cita por venir). */
    private boolean attendanceAwaited;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MediaDTO {
        private Long id;
        private boolean video;
        private String url;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ClientAlertDTO {
        private String dateTime;
        private String treatmentName;
        private String summary;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProposalDTO {
        private Long id;
        private String dateTime;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ClientDTO {
        private Long id;
        private String name;
        private String phone;
        /** Ha borrado su cuenta: sale como «Cliente eliminado» y su ficha ya no se puede abrir. */
        private boolean deleted;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WorkerDTO {
        private Long id;
        private String name;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TreatmentDTO {
        private Long id;
        private String name;
        private Double price;
        private Integer duration;
        /** Quién lo hace (vacío = todo el equipo): la agenda preselecciona a uno de ellos al aceptar una solicitud. */
        private List<Long> workerIds;
    }
}
