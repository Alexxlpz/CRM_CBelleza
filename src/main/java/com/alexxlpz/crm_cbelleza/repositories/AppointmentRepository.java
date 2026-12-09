package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface AppointmentRepository extends JpaRepository<Appointment, Long> {

    /** Citas de cada tratamiento del centro (todas, de cualquier estado): [id del tratamiento, número de citas]. */
    @Query("select a.treatment.id, count(a) from Appointment a where a.center.id = :centerId group by a.treatment.id")
    List<Object[]> countByTreatmentOfCenter(@Param("centerId") Long centerId);

    long countByTreatmentId(Long treatmentId);

    /** Tiene citas en algún otro centro (de cualquier estado). */
    boolean existsByClientIdAndCenterIdNot(Long clientId, Long centerId);

    /** Carga también tratamiento, cliente y trabajador para evitar una consulta por cita al pintar listas. */
    @EntityGraph(attributePaths = {"treatment", "client", "worker"})
    List<Appointment> findByCenterIdOrderByDateTimeDesc(Long centerId);

    /** Citas del centro en un rango [desde, hasta) para la agenda: solo las semanas que se ven, no todo el historial. */
    @EntityGraph(attributePaths = {"treatment", "client", "worker"})
    List<Appointment> findByCenterIdAndDateTimeGreaterThanEqualAndDateTimeLessThanOrderByDateTimeDesc(
            Long centerId, LocalDateTime from, LocalDateTime to);

    /** Primera visita en el centro de cada cliente dado: [id del cliente, fecha]. Marca «Cliente nuevo» en la agenda. */
    @Query("select a.client.id, min(a.dateTime) from Appointment a where a.center.id = :centerId"
            + " and a.client.id in :clientIds and a.status in :statuses group by a.client.id")
    List<Object[]> firstDateByClient(@Param("centerId") Long centerId, @Param("clientIds") Collection<Long> clientIds,
                                     @Param("statuses") Collection<AppointmentStatus> statuses);

    /** Lo mismo para las citas sin cuenta de cliente, por teléfono: [teléfono, fecha]. */
    @Query("select a.guestPhone, min(a.dateTime) from Appointment a where a.center.id = :centerId and a.client is null"
            + " and a.guestPhone in :phones and a.status in :statuses group by a.guestPhone")
    List<Object[]> firstDateByGuestPhone(@Param("centerId") Long centerId, @Param("phones") Collection<String> phones,
                                         @Param("statuses") Collection<AppointmentStatus> statuses);

    /** Veces que cada cliente dado no se presentó en el centro: [id del cliente, número]. */
    @Query("select a.client.id, count(a) from Appointment a where a.center.id = :centerId"
            + " and a.client.id in :clientIds and a.status = :status group by a.client.id")
    List<Object[]> countByClientAndStatus(@Param("centerId") Long centerId, @Param("clientIds") Collection<Long> clientIds,
                                          @Param("status") AppointmentStatus status);

    /**
     * Lo que necesita la campana del equipo: las citas de hoy en adelante y las que han cambiado desde {@code changedSince}
     * (sin cargar todo el historial del centro en cada página).
     */
    @EntityGraph(attributePaths = {"treatment", "client"})
    @Query("select a from Appointment a where a.center.id = :centerId and (a.dateTime >= :from or a.lastChangeAt >= :changedSince)")
    List<Appointment> findForNotifications(@Param("centerId") Long centerId, @Param("from") LocalDateTime from,
                                           @Param("changedSince") LocalDateTime changedSince);

    /** Ids de los clientes con alguna visita (estado guardado {@code statuses}) antes de {@code before}, la más reciente primero. */
    @Query("select a.client.id from Appointment a where a.center.id = :centerId and a.client is not null"
            + " and a.status in :statuses and a.dateTime < :before group by a.client.id order by max(a.dateTime) desc")
    List<Long> findVisitClientIdsBefore(@Param("centerId") Long centerId,
                                        @Param("statuses") Collection<AppointmentStatus> statuses,
                                        @Param("before") LocalDateTime before);

    @EntityGraph(attributePaths = {"treatment", "center", "worker"})
    List<Appointment> findByClientIdOrderByDateTimeDesc(Long clientId);

    /**
     * Citas de la clienta desde {@code from} o cambiadas desde {@code changedSince}, la más reciente primero: lo que
     * miran su campana y «¿Qué tal tu cita?», sin leer todo su historial en cada página.
     */
    @EntityGraph(attributePaths = {"treatment", "center", "worker"})
    @Query("select a from Appointment a where a.client.id = :clientId"
            + " and (a.dateTime >= :from or a.lastChangeAt >= :changedSince) order by a.dateTime desc")
    List<Appointment> findRecentForClient(@Param("clientId") Long clientId, @Param("from") LocalDateTime from,
                                          @Param("changedSince") LocalDateTime changedSince);

    /** Centros en los que la clienta tiene o ha tenido una cita confirmada (estado guardado {@code statuses}). */
    @Query("select distinct a.center from Appointment a where a.client.id = :clientId and a.status in :statuses")
    List<com.alexxlpz.crm_cbelleza.entities.Center> findCentersOfClient(@Param("clientId") Long clientId,
                                                                        @Param("statuses") Collection<AppointmentStatus> statuses);

    @EntityGraph(attributePaths = {"treatment", "client", "worker", "summaryUpdatedBy"})
    List<Appointment> findByCenterIdAndClientIdOrderByDateTimeDesc(Long centerId, Long clientId);

    @EntityGraph(attributePaths = {"treatment"})
    List<Appointment> findByCenterIdAndStatusIn(Long centerId, Collection<AppointmentStatus> statuses);

    @EntityGraph(attributePaths = {"treatment"})
    List<Appointment> findByCenterIdAndStatusInAndDateTimeAfterOrderByDateTimeAsc(
            Long centerId, Collection<AppointmentStatus> statuses, LocalDateTime dateTime);

    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    Optional<Appointment> findByIdAndCenterId(Long id, Long centerId);

    @EntityGraph(attributePaths = {"treatment", "center", "worker"})
    Optional<Appointment> findByIdAndClientId(Long id, Long clientId);

    /** Solo el centro de una cita de la clienta, sin cargar la cita (BookingService la lee después de bloquear el centro). */
    @Query("select a.center.id from Appointment a where a.id = :id and a.client.id = :clientId")
    Optional<Long> findCenterIdByIdAndClientId(@Param("id") Long id, @Param("clientId") Long clientId);

    /** Citas confirmadas del centro en un rango (las que ocupan cabina y profesional). */
    @EntityGraph(attributePaths = {"treatment", "worker"})
    List<Appointment> findByCenterIdAndStatusAndDateTimeBetween(Long centerId, AppointmentStatus status,
                                                                 LocalDateTime from, LocalDateTime to);

    /** Propuestas abiertas del centro, con sus horas (reservan hueco hasta que el cliente responde). */
    @EntityGraph(attributePaths = {"treatment", "worker", "proposals"})
    List<Appointment> findByCenterIdAndStatus(Long centerId, AppointmentStatus status);

    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    List<Appointment> findByStatusAndProposalExpiresAtBefore(AppointmentStatus status, LocalDateTime moment);

    /** Citas confirmadas sin recordatorio enviado en un rango de fechas (recordatorio de 24 h). */
    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    List<Appointment> findByStatusAndReminderSentAtIsNullAndDateTimeBetween(AppointmentStatus status,
                                                                             LocalDateTime from, LocalDateTime to);

    /**
     * Apunta el recordatorio como enviado, en su propia transacción y solo si nadie lo ha hecho antes y la cita sigue
     * confirmada a la hora {@code dateTime} con la que se cargó: si el centro la ha movido o anulado entretanto, no sale
     * un recordatorio de la hora de antes. Devuelve 1 si lo ha apuntado esta llamada y 0 si no.
     */
    @Transactional
    @Modifying
    @Query("update Appointment a set a.reminderSentAt = :sentAt where a.id = :id and a.reminderSentAt is null"
            + " and a.status = :status and a.dateTime = :dateTime")
    int markReminderSent(@Param("id") Long id, @Param("sentAt") LocalDateTime sentAt,
                         @Param("status") AppointmentStatus status, @Param("dateTime") LocalDateTime dateTime);

    /** Deshace {@link #markReminderSent}: el correo no salió y el programador lo volverá a intentar. */
    @Transactional
    @Modifying
    @Query("update Appointment a set a.reminderSentAt = null where a.id = :id")
    int clearReminderSent(@Param("id") Long id);

    /** El recordatorio con «Confirmo / No puedo ir» ha salido: su enlace sustituye al del recordatorio anterior. */
    @Transactional
    @Modifying
    @Query("update Appointment a set a.attendanceTokenHash = :hash where a.id = :id")
    int setAttendanceToken(@Param("id") Long id, @Param("hash") String hash);

    @Query("select a.center.id from Appointment a where a.attendanceTokenHash = :hash")
    Optional<Long> findCenterIdByAttendanceTokenHash(@Param("hash") String attendanceTokenHash);

    /** La cita del enlace «Confirmo / No puedo ir» (se busca por la huella; el enlace nunca se guarda). */
    @EntityGraph(attributePaths = {"treatment", "center", "worker", "client"})
    Optional<Appointment> findByAttendanceTokenHash(String attendanceTokenHash);

    /** Carga todo lo que se escribe en el evento de Google Calendar. */
    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    Optional<Appointment> findWithDetailsById(Long id);

    /** Citas confirmadas de un trabajador desde una fecha (las que se copian al activar Google Calendar). */
    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    List<Appointment> findByWorkerIdAndStatusAndDateTimeAfter(Long workerId, AppointmentStatus status, LocalDateTime dateTime);

    List<Appointment> findByWorkerIdAndGoogleEventIdIsNotNull(Long workerId);

    /** Citas pendientes, propuestas o confirmadas de un trabajador que aún no han pasado (impiden quitarle del equipo). */
    long countByWorkerIdAndStatusInAndDateTimeAfter(Long workerId, Collection<AppointmentStatus> statuses, LocalDateTime dateTime);

    List<Appointment> findByGoogleEventOwnerId(Long workerId);

    /** Citas confirmadas de un cliente desde una fecha (las que se copian al activar Google Calendar). */
    @EntityGraph(attributePaths = {"treatment", "client", "worker", "center"})
    List<Appointment> findByClientIdAndStatusAndDateTimeAfter(Long clientId, AppointmentStatus status, LocalDateTime dateTime);

    List<Appointment> findByClientIdAndClientGoogleEventIdIsNotNull(Long clientId);

    /** Resúmenes marcados como aviso (se muestran en las demás citas del cliente). */
    @EntityGraph(attributePaths = {"treatment"})
    List<Appointment> findByCenterIdAndTreatmentAlertTrueOrderByDateTimeDesc(Long centerId);

    long countByClientId(Long clientId);

    long countByCenterIdAndClientIdAndStatus(Long centerId, Long clientId, AppointmentStatus status);

    boolean existsByCenterIdAndClientIdAndStatusIn(Long centerId, Long clientId, Collection<AppointmentStatus> statuses);

    long countByCenterIdAndClientIdAndStatusInAndDateTimeAfter(Long centerId, Long clientId,
                                                               Collection<AppointmentStatus> statuses, LocalDateTime dateTime);

    /** Citas de un cliente en cualquier centro entre dos horas: para no darle dos citas a la vez. */
    @EntityGraph(attributePaths = {"treatment", "center"})
    List<Appointment> findByClientIdAndStatusInAndDateTimeBetween(Long clientId, Collection<AppointmentStatus> statuses,
                                                                 LocalDateTime from, LocalDateTime to);

    /** Con el centro: cada cita se compara con la hora local de su centro. */
    @EntityGraph(attributePaths = {"treatment", "center"})
    List<Appointment> findByStatusAndDateTimeBefore(AppointmentStatus status, LocalDateTime dateTime);
}
