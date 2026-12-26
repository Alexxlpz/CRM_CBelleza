package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.TreatmentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface TreatmentRepository extends JpaRepository<Treatment, Long> {

    List<Treatment> findByCenterId(Long centerId);

    long countByCenterId(Long centerId);

    /** Tratamientos que salen en la carta (sin los ocultos). */
    long countByCenterIdAndHiddenFalse(Long centerId);

    /**
     * Tratamientos con oferta y en la carta de esos centros (también vencidas: quien llama decide con el «hoy» de cada
     * centro), por orden de alta.
     */
    @Query("SELECT t FROM Treatment t WHERE t.offerPrice IS NOT NULL AND t.hidden = false AND t.center.id IN :centerIds ORDER BY t.id")
    List<Treatment> findOffersOfCenters(@Param("centerIds") Collection<Long> centerIds);

    Optional<Treatment> findByIdAndCenterId(Long id, Long centerId);

    @Query("SELECT DISTINCT t.center.id FROM Treatment t WHERE t.type = :type AND t.hidden = false")
    Set<Long> findCenterIdsOfferingType(@Param("type") TreatmentType type);
}
