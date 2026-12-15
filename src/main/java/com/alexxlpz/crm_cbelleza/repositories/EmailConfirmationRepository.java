package com.alexxlpz.crm_cbelleza.repositories;

import com.alexxlpz.crm_cbelleza.entities.EmailConfirmation;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface EmailConfirmationRepository extends JpaRepository<EmailConfirmation, Long> {

    @EntityGraph(attributePaths = {"user"})
    Optional<EmailConfirmation> findByTokenHash(String tokenHash);

    /** Enlaces sin usar de una cuenta: al mandar otro, los anteriores dejan de valer. */
    List<EmailConfirmation> findByUserIdAndUsedAtIsNull(Long userId);

    /** Cuántos correos se han mandado a una cuenta desde ese momento (tope por hora). */
    long countByUserIdAndCreatedAtAfter(Long userId, LocalDateTime since);

    /** El último que se mandó a una cuenta (el único que vale). */
    Optional<EmailConfirmation> findFirstByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    /** Todos los enlaces de una cuenta (se borran con la cuenta). */
    List<EmailConfirmation> findByUserId(Long userId);
}
