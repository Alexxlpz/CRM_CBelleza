package com.alexxlpz.crm_cbelleza.entities;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Código de 6 cifras (y enlace de un clic) del correo «Confirma tu correo de Cuquora» que recibe quien se registra. */
@Entity
@Table(name = "email_confirmations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailConfirmation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Huella SHA-256 del enlace: si se filtra la base de datos, los enlaces no sirven. */
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    /** Hash BCrypt del código de 6 cifras. */
    @Column(name = "code_hash", nullable = false, length = 100)
    private String codeHash;

    /** Códigos mal escritos; al llegar a EmailConfirmationService.MAX_ATTEMPTS deja de valer. */
    @Column(name = "failed_attempts", nullable = false)
    @Builder.Default
    private int failedAttempts = 0;

    /** Página a la que se vuelve al abrir el enlace (la reserva del centro donde estaba); nula = la de siempre. */
    @Column(name = "return_path", length = 200)
    private String returnPath;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** Cuándo se confirmó con él; uno usado ya no vale. */
    @Column(name = "used_at")
    private LocalDateTime usedAt;

    public boolean isUsable(LocalDateTime now) {
        return usedAt == null && now.isBefore(expiresAt);
    }
}
