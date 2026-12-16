package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.CenterSpecialHours;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface CenterSpecialHoursRepository extends JpaRepository<CenterSpecialHours, Long> {

    List<CenterSpecialHours> findByCenterIdOrderByDayAscOpensAtAsc(Long centerId);

    /** Días especiales de varios centros entre dos fechas, en una sola consulta (buscador). */
    @Query("SELECT s FROM CenterSpecialHours s JOIN FETCH s.center WHERE s.center.id IN :centerIds AND s.day BETWEEN :from AND :to")
    List<CenterSpecialHours> findByCentersBetween(@Param("centerIds") Collection<Long> centerIds,
                                                  @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Modifying
    @Query("DELETE FROM CenterSpecialHours s WHERE s.center.id = :centerId AND s.day = :day")
    int deleteDay(@Param("centerId") Long centerId, @Param("day") LocalDate day);
}
