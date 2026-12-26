package com.alexxlpz.crm_cbelleza.services;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Caché corta de lo más caro de la agenda pública: el «Primer hueco» de cada centro en el buscador
 * ({@link #FIRST_SLOT_TTL}) y los huecos llenos del selector de hora ({@link #AVAILABILITY_TTL}). Las dos son públicas
 * y sin ella cada visita al buscador o cada cambio de servicio en la reserva recalculaba la agenda de meses.
 * <p>
 * Cada centro lleva un número de versión que sube cuando se confirma un cambio en su agenda: citas, horas propuestas,
 * bloqueos, horario semanal y especial, horario de los profesionales, equipo, tratamientos y datos del centro (cabinas,
 * antelación mínima, zona horaria, publicado). Lo apunta {@code config.AgendaChangeListener} para cualquier cambio que
 * pase por JPA, y {@link #centerChanged} a mano donde se borra con una consulta directa. Lo guardado con otra versión ya
 * no vale, así que tras un cambio la siguiente petición ya lo ve. El tiempo de vida es solo una red por si algo cambiara
 * la base de datos por fuera de la app.
 * <p>
 * Solo se usa dentro de transacciones de solo lectura (las peticiones públicas): una transacción que escribe puede ver
 * sus propios cambios sin confirmar y no debe guardarlos ni leer lo de otras. Lo que depende de quién pregunta (la cita
 * que la clienta está cambiando) va en la clave, ya comprobado que es suyo, y lo que depende de la hora (lo que ya ha
 * pasado y la antelación mínima) se aplica en cada petición fuera de la caché.
 */
@Component
public class AgendaCache {

    /** «Primer hueco» de cada centro en el buscador. */
    public static final Duration FIRST_SLOT_TTL = Duration.ofSeconds(60);
    /** Huecos llenos del selector de hora (por centro, servicio, profesional y cita que se cambia). */
    public static final Duration AVAILABILITY_TTL = Duration.ofSeconds(30);
    /** Combinaciones guardadas como mucho en cada caché: al llenarse se tiran las caducadas (o todas). */
    static final int MAX_ENTRIES = 500;

    private final AtomicLong everything = new AtomicLong();
    private final Map<Long, AtomicLong> versions = new ConcurrentHashMap<>();
    private final Store firstSlots = new Store(FIRST_SLOT_TTL);
    private final Store availability = new Store(AVAILABILITY_TTL);
    private final LongSupplier nanoTime;

    @Autowired
    public AgendaCache() {
        this(System::nanoTime);
    }

    AgendaCache(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    /**
     * «Primer hueco» del centro guardado con la clave {@code key} si sigue valiendo ({@code stillValid}), o el que
     * calcula {@code compute}.
     */
    public <V> V firstSlot(Long centerId, Object key, Predicate<V> stillValid, Supplier<V> compute) {
        return firstSlots.get(centerId, key, stillValid, compute);
    }

    /** Huecos del selector de hora guardados con la clave {@code key} si siguen valiendo, o los que calcula {@code compute}. */
    public <V> V availability(Long centerId, Object key, Predicate<V> stillValid, Supplier<V> compute) {
        return availability.get(centerId, key, stillValid, compute);
    }

    /** Algo de la agenda del centro ha cambiado: lo guardado deja de valer cuando se confirme la transacción. */
    public void centerChanged(Long centerId) {
        if (centerId == null) {
            everythingChanged();
        } else {
            afterCommit(centerId);
        }
    }

    /** Ha cambiado algo de lo que no se sabe el centro: no vale nada de lo guardado (al confirmar la transacción). */
    public void everythingChanged() {
        afterCommit(null);
    }

    /** Vacía las dos cachés. */
    public void clear() {
        firstSlots.entries.clear();
        availability.entries.clear();
    }

    private Stamp stamp(Long centerId) {
        return new Stamp(everything.get(), versions.computeIfAbsent(centerId, id -> new AtomicLong()).get());
    }

    private void bump(Long centerId) {
        if (centerId == null) {
            everything.incrementAndGet();
        } else {
            versions.computeIfAbsent(centerId, id -> new AtomicLong()).incrementAndGet();
        }
    }

    /**
     * Sube la versión al confirmarse la transacción en curso (una sola vez por centro), o ya si no hay ninguna. Antes de
     * confirmar no: otra petición podría guardar la agenda vieja con la versión nueva. Los centros se apuntan en una
     * sincronización de la propia transacción (no en un recurso del hilo), así que una transacción anidada que se
     * confirma por su cuenta (REQUIRES_NEW) avisa al confirmarse ella, aunque la de fuera se deshaga.
     */
    private void afterCommit(Long centerId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            bump(centerId);
            return;
        }
        PendingChanges pending = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(PendingChanges.class::isInstance).map(PendingChanges.class::cast)
                .filter(changes -> changes.cache() == this)
                .findFirst()
                .orElseGet(() -> {
                    PendingChanges changes = new PendingChanges(this);
                    TransactionSynchronizationManager.registerSynchronization(changes);
                    return changes;
                });
        pending.centers().add(centerId);
    }

    /**
     * Centros cambiados en una transacción (nulo = todos): suben de versión al confirmarse. Clase y no record: Spring la
     * guarda en un conjunto y el {@code hashCode} de un record cambiaría al ir apuntando centros.
     */
    private static final class PendingChanges implements TransactionSynchronization {
        private final AgendaCache cache;
        private final Set<Long> centers = new HashSet<>();

        PendingChanges(AgendaCache cache) {
            this.cache = cache;
        }

        AgendaCache cache() {
            return cache;
        }

        Set<Long> centers() {
            return centers;
        }

        @Override
        public void afterCommit() {
            centers.forEach(cache::bump);
        }
    }

    /** Versión de todo y del centro cuando se calculó algo. */
    private record Stamp(long everything, long center) {
    }

    private record Entry(Stamp stamp, long storedAt, Object value) {
    }

    /** Una caché con su tiempo de vida. */
    private final class Store {

        private final long ttlNanos;
        private final Map<Object, Entry> entries = new ConcurrentHashMap<>();

        Store(Duration ttl) {
            this.ttlNanos = ttl.toNanos();
        }

        @SuppressWarnings("unchecked")
        <V> V get(Long centerId, Object key, Predicate<V> stillValid, Supplier<V> compute) {
            if (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                return compute.get();
            }
            // La versión se lee antes de calcular: si la agenda cambia mientras tanto, lo guardado ya nace viejo
            Stamp stamp = stamp(centerId);
            long now = nanoTime.getAsLong();
            Entry entry = entries.get(key);
            if (entry != null && entry.stamp().equals(stamp) && now - entry.storedAt() < ttlNanos
                    && stillValid.test((V) entry.value())) {
                return (V) entry.value();
            }
            V value = compute.get();
            if (entries.size() >= MAX_ENTRIES && !entries.containsKey(key)) {
                entries.values().removeIf(old -> now - old.storedAt() >= ttlNanos);
                if (entries.size() >= MAX_ENTRIES) {
                    entries.clear();
                }
            }
            entries.put(key, new Entry(stamp, now, value));
            return value;
        }
    }
}
