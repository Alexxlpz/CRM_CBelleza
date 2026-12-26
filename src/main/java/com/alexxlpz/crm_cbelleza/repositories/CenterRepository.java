package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.Center;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CenterRepository extends JpaRepository<Center, Long> {

    /**
     * Bloquea la fila del centro durante la transacción. Se usa al reservar y al confirmar citas
     * para que dos peticiones simultáneas no puedan ocupar la misma franja.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Center c WHERE c.id = :id")
    Optional<Center> findByIdForUpdate(@Param("id") Long id);

    /** Altas pendientes de revisar en el portal del creador, de la más antigua a la más nueva. */
    List<Center> findByPublishedFalseAndApprovalTokenHashIsNotNullOrderByRegisteredAtAscIdAsc();

    /** Centro de un enlace corto guardado ({@code /c/<slug>}, en minúsculas). */
    Optional<Center> findBySlug(String slug);

    /** Centros publicados (buscador), por orden de alta. */
    List<Center> findByPublishedTrueOrderByIdAsc();

    /** Centros publicados dentro de un recuadro del mapa (con {@code west <= east}), por orden de alta. */
    @Query("SELECT c FROM Center c WHERE c.published = true AND c.latitude <= :north AND c.latitude >= :south"
            + " AND c.longitude >= :west AND c.longitude <= :east ORDER BY c.id")
    List<Center> findPublishedInside(@Param("north") double north, @Param("south") double south,
                                     @Param("west") double west, @Param("east") double east);

    /** Igual, para un recuadro que cruza el antimeridiano ({@code west > east}). */
    @Query("SELECT c FROM Center c WHERE c.published = true AND c.latitude <= :north AND c.latitude >= :south"
            + " AND (c.longitude >= :west OR c.longitude <= :east) ORDER BY c.id")
    List<Center> findPublishedInsideAcrossAntimeridian(@Param("north") double north, @Param("south") double south,
                                                       @Param("west") double west, @Param("east") double east);

    /** Dueño del centro (nulo si no tiene) sin cargar el centro entero: se consulta en cada petición del panel. */
    @Query("SELECT c.ownerId FROM Center c WHERE c.id = :id")
    Optional<Long> findOwnerId(@Param("id") Long id);
}
