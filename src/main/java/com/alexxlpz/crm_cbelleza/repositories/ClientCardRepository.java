package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.ClientCard;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ClientCardRepository extends JpaRepository<ClientCard, Long> {

    @EntityGraph(attributePaths = {"updatedBy", "healthConsentBy"})
    Optional<ClientCard> findByCenterIdAndClientId(Long centerId, Long clientId);

    boolean existsByCenterIdAndClientId(Long centerId, Long clientId);

    @EntityGraph(attributePaths = {"client", "updatedBy"})
    List<ClientCard> findByCenterId(Long centerId);

    List<ClientCard> findByCenterIdAndClientIdIn(Long centerId, Collection<Long> clientIds);

    /** Fichas de un cliente en todos los centros, con el centro (descargar sus datos o borrar su cuenta). */
    @EntityGraph(attributePaths = {"center"})
    List<ClientCard> findByClientId(Long clientId);

    /** Centros a los que el cliente ha dado consentimiento para su ficha técnica (su perfil lo enseña para retirarlo). */
    @EntityGraph(attributePaths = {"center"})
    List<ClientCard> findByClientIdAndHealthConsentAtIsNotNullOrderByHealthConsentAtDesc(Long clientId);
}
