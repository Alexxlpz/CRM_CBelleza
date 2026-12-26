package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.ClientCard;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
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

    /**
     * Fichas de clientes del centro con algo de contenido pero que no cumplen {@code surelyFilled}
     * ({@link com.alexxlpz.crm_cbelleza.services.ClientCardJson#SURELY_FILLED}): las únicas que la campana tiene que leer
     * para saber si están rellenas. [id del cliente, JSON de la ficha].
     */
    @Query("select cc.client.id, cc.dataJson from ClientCard cc where cc.center.id = :centerId and cc.client is not null"
            + " and length(cc.dataJson) >= :minLength and function('regexp_like', cc.dataJson, :surelyFilled) = false")
    List<Object[]> findUnclearCards(@Param("centerId") Long centerId, @Param("surelyFilled") String surelyFilled,
                                    @Param("minLength") int minLength);

    /** Fichas de un cliente en todos los centros, con el centro (descargar sus datos o borrar su cuenta). */
    @EntityGraph(attributePaths = {"center"})
    List<ClientCard> findByClientId(Long clientId);

    /** Centros a los que el cliente ha dado consentimiento para su ficha técnica (su perfil lo enseña para retirarlo). */
    @EntityGraph(attributePaths = {"center"})
    List<ClientCard> findByClientIdAndHealthConsentAtIsNotNullOrderByHealthConsentAtDesc(Long clientId);
}
