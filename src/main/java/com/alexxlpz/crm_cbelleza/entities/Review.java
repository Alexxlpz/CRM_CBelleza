package com.alexxlpz.crm_cbelleza.entities;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Reseña verificada: la deja el cliente de una cita completada (una por cita). El centro puede responderla
 * en público, pero no borrarla.
 */
@Entity
@Table(name = "reviews")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Review {

    public static final int MAX_TEXT = 1000;
    public static final int MAX_REPORT_REASON = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "appointment_id", nullable = false, unique = true)
    private Appointment appointment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "center_id", nullable = false)
    private Center center;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id", nullable = false)
    private User client;

    /** De 1 a 5 estrellas. */
    @Column(nullable = false)
    private Integer rating;

    @Column(length = MAX_TEXT)
    private String comment;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Respuesta pública del centro; nula si aún no ha respondido. */
    @Column(length = MAX_TEXT)
    private String reply;

    @Column(name = "replied_at")
    private LocalDateTime repliedAt;

    /** Denuncia del centro (V37): cuándo, por qué y quién. Una abierta a la vez. */
    @Column(name = "reported_at")
    private LocalDateTime reportedAt;

    @Column(name = "report_reason", length = MAX_REPORT_REASON)
    private String reportReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reported_by_id")
    private User reportedBy;

    /** Cuándo la revisó administración; nulo con la denuncia aún pendiente. */
    @Column(name = "report_resolved_at")
    private LocalDateTime reportResolvedAt;

    /** Oculta por administración: fuera de la ficha pública y de la nota del centro. */
    @Column(name = "hidden_at")
    private LocalDateTime hiddenAt;

    /**
     * «Sofía M.»: el nombre y la inicial del apellido, que es lo que se enseña en público. Si ha borrado su cuenta, solo
     * «Cliente» (la reseña se queda, sin su nombre: lo dice la política de privacidad).
     */
    public String getAuthorName() {
        String name = client != null && client.getName() != null && !client.isDeleted() ? client.getName().trim() : "";
        if (name.isEmpty()) {
            return "Cliente";
        }
        String[] parts = name.split("\\s+");
        return parts.length == 1 ? parts[0] : parts[0] + " " + parts[1].substring(0, 1).toUpperCase() + ".";
    }

    public boolean hasReply() {
        return reply != null && !reply.isBlank();
    }

    public boolean isHidden() {
        return hiddenAt != null;
    }

    /** Denunciada y aún sin revisar por administración. */
    public boolean isReportPending() {
        return reportedAt != null && reportResolvedAt == null;
    }
}
