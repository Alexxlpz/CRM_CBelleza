package com.alexxlpz.crm_cbelleza.config;

import com.alexxlpz.crm_cbelleza.entities.AgendaBlock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentProposal;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.CenterOpeningPeriod;
import com.alexxlpz.crm_cbelleza.entities.CenterSpecialHours;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.Treatment;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.entities.WorkerHoursPeriod;
import com.alexxlpz.crm_cbelleza.services.AgendaCache;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.AbstractCollectionEvent;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostCollectionRecreateEvent;
import org.hibernate.event.spi.PostCollectionRecreateEventListener;
import org.hibernate.event.spi.PostCollectionRemoveEvent;
import org.hibernate.event.spi.PostCollectionRemoveEventListener;
import org.hibernate.event.spi.PostCollectionUpdateEvent;
import org.hibernate.event.spi.PostCollectionUpdateEventListener;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.proxy.HibernateProxy;
import org.springframework.stereotype.Component;

/**
 * Avisa a {@link AgendaCache} de cualquier cambio que afecte a los huecos libres de un centro, venga de donde venga
 * (reservas, agenda, «Mi Centro», equipo, carta, el programador de cada minuto...): Hibernate lo llama al escribir citas,
 * horas propuestas, bloqueos, horarios del centro y de los profesionales, tratamientos (y quién los hace), centros y
 * trabajadores. La caché sube la versión del centro al confirmarse la transacción.
 * <p>
 * No ve los borrados con una consulta directa ({@code @Modifying}): los servicios que los hacen sobre la agenda llaman a
 * {@link AgendaCache#centerChanged} ellos mismos. Si no se sabe el centro sin cargar algo de la base de datos (una
 * referencia aún sin leer, un trabajador que ya no tiene centro), se da por cambiado todo.
 */
@Component
public class AgendaChangeListener implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener,
        PostCollectionRecreateEventListener, PostCollectionUpdateEventListener, PostCollectionRemoveEventListener {

    private final EntityManagerFactory entityManagerFactory;
    private final AgendaCache cache;

    public AgendaChangeListener(EntityManagerFactory entityManagerFactory, AgendaCache cache) {
        this.entityManagerFactory = entityManagerFactory;
        this.cache = cache;
    }

    @PostConstruct
    void register() {
        EventListenerRegistry registry = entityManagerFactory.unwrap(SessionFactoryImplementor.class).getEventListenerRegistry();
        registry.appendListeners(EventType.POST_INSERT, this);
        registry.appendListeners(EventType.POST_UPDATE, this);
        registry.appendListeners(EventType.POST_DELETE, this);
        registry.appendListeners(EventType.POST_COLLECTION_RECREATE, this);
        registry.appendListeners(EventType.POST_COLLECTION_UPDATE, this);
        registry.appendListeners(EventType.POST_COLLECTION_REMOVE, this);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        changed(event.getEntity());
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        changed(event.getEntity());
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        changed(event.getEntity());
    }

    @Override
    public void onPostRecreateCollection(PostCollectionRecreateEvent event) {
        collectionChanged(event);
    }

    @Override
    public void onPostUpdateCollection(PostCollectionUpdateEvent event) {
        collectionChanged(event);
    }

    @Override
    public void onPostRemoveCollection(PostCollectionRemoveEvent event) {
        collectionChanged(event);
    }

    /** Se avisa ya al escribir: la caché espera a que se confirme la transacción. */
    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    /** Quién hace un tratamiento ({@code treatment_workers}) y las horas de una propuesta son colecciones. */
    private void collectionChanged(AbstractCollectionEvent event) {
        Object owner = event.getAffectedOwnerOrNull();
        if (owner instanceof Treatment || owner instanceof Appointment) {
            changed(owner);
        }
    }

    void changed(Object entity) {
        switch (entity) {
            case Appointment appointment -> cache.centerChanged(idOf(appointment.getCenter()));
            case AppointmentProposal proposal -> appointmentChanged(proposal.getAppointment());
            case AgendaBlock block -> cache.centerChanged(idOf(block.getCenter()));
            case CenterOpeningPeriod period -> cache.centerChanged(idOf(period.getCenter()));
            case CenterSpecialHours day -> cache.centerChanged(idOf(day.getCenter()));
            case WorkerHoursPeriod period -> workerChanged(period.getWorker());
            case Treatment treatment -> cache.centerChanged(idOf(treatment.getCenter()));
            case Center center -> cache.centerChanged(center.getId());
            case User user when user.getRole() == Role.WORKER -> workerChanged(user);
            case null, default -> {
                // Lo demás (clientes, fichas, ventas, reseñas...) no cambia los huecos libres
            }
        }
    }

    private void appointmentChanged(Appointment appointment) {
        if (appointment == null || !Hibernate.isInitialized(appointment)) {
            cache.everythingChanged();
        } else {
            cache.centerChanged(idOf(appointment.getCenter()));
        }
    }

    /** Un trabajador que ya no tiene centro (le han sacado del equipo) cambiaba la agenda del que tenía: no se sabe cuál. */
    private void workerChanged(User worker) {
        if (worker == null || !Hibernate.isInitialized(worker) || worker.getCenter() == null) {
            cache.everythingChanged();
        } else {
            cache.centerChanged(idOf(worker.getCenter()));
        }
    }

    /** Id de una entidad o de una referencia sin leer, sin ir a la base de datos. */
    private static Long idOf(Center center) {
        if (center == null) {
            return null;
        }
        if (center instanceof HibernateProxy proxy) {
            return (Long) proxy.getHibernateLazyInitializer().getIdentifier();
        }
        return center.getId();
    }
}
