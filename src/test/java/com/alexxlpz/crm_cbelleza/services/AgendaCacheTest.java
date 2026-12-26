package com.alexxlpz.crm_cbelleza.services;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link AgendaCache} sin Spring: tiempo de vida, versión por centro (que sube solo al confirmarse la transacción que
 * cambia algo), uso solo en transacciones de solo lectura y tope de entradas. La transacción se simula con
 * {@link TransactionSynchronizationManager}.
 */
class AgendaCacheTest {

    private final AtomicLong nanos = new AtomicLong();
    private final AgendaCache cache = new AgendaCache(nanos::get);
    private final AtomicInteger computed = new AtomicInteger();

    @BeforeEach
    void readOnlyTransaction() {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
    }

    @AfterEach
    void clean() {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Supplier<Integer> compute() {
        return computed::incrementAndGet;
    }

    private int slot(long centerId, Object key) {
        return cache.firstSlot(centerId, key, value -> true, compute());
    }

    @Test
    void keepsTheValueUntilItExpires() {
        assertEquals(1, slot(1, "a"));
        nanos.addAndGet(AgendaCache.FIRST_SLOT_TTL.toNanos() - 1);
        assertEquals(1, slot(1, "a"));
        nanos.addAndGet(1);
        assertEquals(2, slot(1, "a"), "a los 60 s se calcula de nuevo");

        assertEquals(3, cache.availability(1L, "a", v -> true, compute()), "cada caché tiene sus claves");
        nanos.addAndGet(AgendaCache.AVAILABILITY_TTL.toNanos());
        assertEquals(4, cache.availability(1L, "a", v -> true, compute()), "las horas libres duran 30 s");
    }

    @Test
    void aChangeInTheCenterInvalidatesOnlyThatCenter() {
        assertEquals(1, slot(1, "a"));
        assertEquals(2, slot(2, "b"));
        cache.centerChanged(1L);
        assertEquals(3, slot(1, "a"));
        assertEquals(2, slot(2, "b"));

        cache.everythingChanged();
        assertEquals(4, slot(1, "a"));
        assertEquals(5, slot(2, "b"));
    }

    @Test
    void theVersionGoesUpWhenTheTransactionCommits() {
        assertEquals(1, slot(1, "a"));
        TransactionSynchronizationManager.initSynchronization();
        cache.centerChanged(1L);
        cache.centerChanged(1L);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size(), "una sola por transacción");
        assertEquals(1, slot(1, "a"), "sin confirmar todavía vale lo guardado");

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        TransactionSynchronizationManager.clearSynchronization();
        assertEquals(2, slot(1, "a"));

        // Si se deshace, no cambia nada
        TransactionSynchronizationManager.initSynchronization();
        cache.centerChanged(1L);
        TransactionSynchronizationManager.clearSynchronization();
        assertEquals(2, slot(1, "a"));
    }

    @Test
    void onlyReadOnlyTransactionsUseIt() {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        assertEquals(1, slot(1, "a"));
        assertEquals(2, slot(1, "a"), "una transacción que escribe siempre calcula y no guarda");
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertEquals(3, slot(1, "a"));
        assertEquals(3, slot(1, "a"));
    }

    @Test
    void aValueThatNoLongerAppliesIsComputedAgain() {
        assertEquals(1, cache.firstSlot(1L, "a", v -> true, compute()));
        assertEquals(2, cache.firstSlot(1L, "a", v -> false, compute()));
    }

    @Test
    void neverKeepsMoreThanTheMaximum() {
        for (int i = 0; i < AgendaCache.MAX_ENTRIES; i++) {
            slot(1, i);
        }
        int before = computed.get();
        slot(1, 0);
        slot(1, AgendaCache.MAX_ENTRIES - 1);
        assertEquals(before, computed.get(), "con 500 aún están todas");
        // La 501 vacía la caché (no hay caducadas que tirar) y se guarda sola
        slot(1, "nueva");
        slot(1, "nueva");
        slot(1, 0);
        assertEquals(before + 2, computed.get());
    }
}
