package com.alexxlpz.crm_cbelleza.entities;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Tramo de un día con horario especial (Nochebuena de 9 a 14...). Una fila sin horas es un día cerrado; dos filas
 * con horas, jornada partida. Manda sobre el horario semanal ({@link CenterOpeningPeriod}) en esa fecha.
 */
@Entity
@Table(name = "center_special_hours")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CenterSpecialHours {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "center_id", nullable = false)
    private Center center;

    @Column(name = "day", nullable = false)
    private LocalDate day;

    /** Nombre que le pone el dueño («Nochebuena»), opcional. */
    @Column(name = "label", length = 40)
    private String label;

    /** Null en un día cerrado. */
    @Column(name = "opens_at")
    private LocalTime opensAt;

    /** Null en un día cerrado. */
    @Column(name = "closes_at")
    private LocalTime closesAt;

    /** Se guardó como parte de varios días seguidos («del 22 al 31»). */
    @Column(name = "from_range", nullable = false)
    private boolean fromRange;
}
