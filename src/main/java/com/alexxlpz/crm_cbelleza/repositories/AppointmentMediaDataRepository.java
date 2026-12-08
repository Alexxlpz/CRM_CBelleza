package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.AppointmentMediaData;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AppointmentMediaDataRepository extends JpaRepository<AppointmentMediaData, Long> {

    /** Tamaño del fichero en bytes, sin leerlo. */
    @Query(value = "SELECT CAST(OCTET_LENGTH(data) AS BIGINT) FROM appointment_media_data WHERE media_id = :id", nativeQuery = true)
    Optional<Long> sizeOf(@Param("id") Long mediaId);

    /**
     * Un trozo del fichero ({@code from} empieza en 1, como SUBSTRING en SQL): un vídeo se pide por partes (Range) y antes
     * cada parte leía el vídeo entero, hasta 30 MB, en la memoria de la app.
     */
    @Query(value = "SELECT SUBSTRING(data FROM :from FOR :length) FROM appointment_media_data WHERE media_id = :id", nativeQuery = true)
    byte[] chunk(@Param("id") Long mediaId, @Param("from") int from, @Param("length") int length);
}
