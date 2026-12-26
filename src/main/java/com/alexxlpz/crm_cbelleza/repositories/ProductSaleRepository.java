package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.ProductSale;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProductSaleRepository extends JpaRepository<ProductSale, Long> {

    @EntityGraph(attributePaths = {"product", "worker"})
    List<ProductSale> findByCenterIdAndClientIdOrderBySoldAtDesc(Long centerId, Long clientId);

    /**
     * Ventas del centro en [desde, hasta), en el orden en que se apuntaron, con producto y cliente (pantalla «Análisis»:
     * solo los meses que enseña).
     */
    @EntityGraph(attributePaths = {"product", "client"})
    List<ProductSale> findByCenterIdAndSoldAtGreaterThanEqualAndSoldAtLessThanOrderByIdAsc(Long centerId, LocalDateTime from,
                                                                                         LocalDateTime to);

    /** Fecha de la primera venta del centro, o null si no ha vendido nada. */
    @Query("select min(s.soldAt) from ProductSale s where s.center.id = :centerId")
    LocalDateTime findFirstSoldAt(@Param("centerId") Long centerId);

    /** Lo vendido por el centro entre dos momentos (ambos incluidos), a su precio de venta; null si no vendió nada. */
    @Query("select sum(s.quantity * s.unitPrice) from ProductSale s where s.center.id = :centerId"
            + " and s.soldAt >= :from and s.soldAt <= :to")
    Double sumAmount(@Param("centerId") Long centerId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @EntityGraph(attributePaths = {"product"})
    Optional<ProductSale> findByIdAndCenterIdAndClientId(Long id, Long centerId, Long clientId);

    /** Compras de un cliente en todos los centros, con producto y centro (descargar sus datos). */
    @EntityGraph(attributePaths = {"product", "center"})
    List<ProductSale> findByClientIdOrderBySoldAtDesc(Long clientId);
}
