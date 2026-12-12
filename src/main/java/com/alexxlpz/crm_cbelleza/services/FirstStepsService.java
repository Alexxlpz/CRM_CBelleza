package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.repositories.AccountInvitationRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.TreatmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * «Primeros pasos» del panel de un centro nuevo: carta, foto, equipo, enlace compartido y reserva de prueba.
 * El horario no es un paso: el alta ya lo exige.
 * Cada paso desaparece de la tarjeta en cuanto está hecho; cuando están los cinco (o el dueño la oculta), la tarjeta se
 * da por terminada ({@code centers.first_steps_done_at}) y no vuelve aunque luego falte algo (p. ej. se borra la foto).
 */
@Service
@Transactional
public class FirstStepsService {

    private final CenterRepository centers;
    private final TreatmentRepository treatments;
    private final UserRepository users;
    private final AccountInvitationRepository invitations;
    private final Clock clock;

    public FirstStepsService(CenterRepository centers, TreatmentRepository treatments, UserRepository users,
                             AccountInvitationRepository invitations, Clock clock) {
        this.centers = centers;
        this.treatments = treatments;
        this.users = users;
        this.invitations = invitations;
        this.clock = clock;
    }

    /** Los pasos de la tarjeta, o vacío si ya terminó. Al completar el último se apunta que ha terminado. */
    public Optional<FirstSteps> pendingFor(Long centerId) {
        Center center = find(centerId);
        if (center.getFirstStepsDoneAt() != null) {
            return Optional.empty();
        }
        FirstSteps steps = stepsOf(center);
        if (steps.done()) {
            center.setFirstStepsDoneAt(LocalDateTime.now(clock));
            return Optional.empty();
        }
        return Optional.of(steps);
    }

    /** Lo que lleva hecho el centro, termine o no la tarjeta. */
    @Transactional(readOnly = true)
    public FirstSteps stepsFor(Long centerId) {
        return stepsOf(find(centerId));
    }

    /**
     * El dueño ha copiado el enlace de reservar. Con el centro sin publicar o sin carta no cuenta: el enlace aún no
     * abre nada o abre una ficha sin nada que reservar, y sus clientas lo verían así desde Instagram.
     */
    public void markLinkShared(Long centerId) {
        Center center = find(centerId);
        if (center.isPublished() && center.getLinkSharedAt() == null
                && treatments.countByCenterIdAndHiddenFalse(centerId) > 0) {
            center.setLinkSharedAt(LocalDateTime.now(clock));
        }
    }

    /** «No tengo equipo»: el paso de invitar al equipo queda hecho. */
    public void markWorksAlone(Long centerId) {
        find(centerId).setWorksAlone(true);
    }

    /** «Ocultar»: la tarjeta no vuelve a salir aunque falten pasos. */
    public void hide(Long centerId) {
        Center center = find(centerId);
        if (center.getFirstStepsDoneAt() == null) {
            center.setFirstStepsDoneAt(LocalDateTime.now(clock));
        }
    }

    private FirstSteps stepsOf(Center center) {
        Long id = center.getId();
        return new FirstSteps(
                treatments.countByCenterIdAndHiddenFalse(id) > 0,
                center.getPhotoUrl() != null,
                // Quien ya tenía cuenta no entra en el equipo hasta aceptar: su invitación pendiente ya cuenta
                center.isWorksAlone() || users.countByCenterIdAndRole(id, Role.WORKER) > 1
                        || invitations.existsByCenterIdAndUsedAtIsNullAndExpiresAtAfter(id, LocalDateTime.now(clock)),
                center.getLinkSharedAt() != null,
                center.getFirstClientBookingAt() != null,
                center.isPublished(),
                center.isAutoAcceptBookings());
    }

    private Center find(Long centerId) {
        return centers.findById(centerId).orElseThrow(() -> new ResourceNotFoundException("Centro no encontrado."));
    }

    /**
     * Estado de cada paso. El enlace y la reserva de prueba solo se pueden hacer con el centro publicado
     * ({@link #waitsForPublishing()}) y con la carta hecha ({@link #waitsForMenu()}): antes, el enlace no abre nada o
     * abre una ficha sin tratamientos que reservar.
     */
    public record FirstSteps(boolean hasTreatments, boolean hasPhoto, boolean hasTeam, boolean linkShared,
                             boolean testBooked, boolean published, boolean autoAccept) {

        public static final int TOTAL = 5;

        public int doneCount() {
            int count = 0;
            for (boolean step : new boolean[]{hasTreatments, hasPhoto, hasTeam, linkShared, testBooked}) {
                if (step) {
                    count++;
                }
            }
            return count;
        }

        public int total() {
            return TOTAL;
        }

        public int remaining() {
            return TOTAL - doneCount();
        }

        public boolean done() {
            return doneCount() == TOTAL;
        }

        public boolean waitsForPublishing() {
            return !published;
        }

        public boolean waitsForMenu() {
            return published && !hasTreatments;
        }

        /** El enlace y la reserva de prueba se pueden hacer ya. */
        public boolean canShare() {
            return published && hasTreatments;
        }
    }
}
