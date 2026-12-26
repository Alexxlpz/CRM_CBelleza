package com.alexxlpz.crm_cbelleza.googlecalendar;

import com.alexxlpz.crm_cbelleza.services.AppointmentChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Copia a Google Calendar cada cita aprobada o rechazada, en segundo plano y solo cuando el cambio ya
 * está guardado: si Google tarda o falla, el trabajador no lo nota al aceptar o rechazar la cita.
 * <p>
 * Usa su propio hilo, no el de los correos ({@code @Async}): si Google va lento, los correos de citas siguen saliendo.
 * Un solo hilo lleva los cambios de uno en uno, en el orden en que llegan, así que dos cambios seguidos de la misma
 * cita (aceptarla y anularla) no se pisan en Google. La cola tiene tope: si se llena (Google caído mucho rato), el
 * cambio no se copia y queda en el log; la cita sigue bien en Cuquora y el siguiente cambio lleva su estado actual.
 * El ejecutor no es un bean: un {@code Executor} en el contexto haría que Spring Boot no creara el de {@code @Async}.
 */
@Component
public class GoogleCalendarSyncListener implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(GoogleCalendarSyncListener.class);

    static final String THREAD_NAME_PREFIX = "google-calendar-";
    static final int QUEUE_CAPACITY = 500;

    private final GoogleCalendarService calendar;
    private final ThreadPoolTaskExecutor executor;

    public GoogleCalendarSyncListener(GoogleCalendarService calendar) {
        this.calendar = calendar;
        this.executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix(THREAD_NAME_PREFIX);
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("Cola de Google Calendar llena ({} cambios): este cambio de cita no se copia", QUEUE_CAPACITY));
        // Al parar la app se terminan los cambios en curso (como las tareas programadas), con un tope de 10 s
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAppointmentChanged(AppointmentChangedEvent event) {
        Long appointmentId = event.appointmentId();
        executor.execute(() -> {
            try {
                calendar.syncAppointment(appointmentId);
            } catch (RuntimeException e) {
                log.error("Error al sincronizar la cita {} con Google Calendar", appointmentId, e);
            }
        });
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
