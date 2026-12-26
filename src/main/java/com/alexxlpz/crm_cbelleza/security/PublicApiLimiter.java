package com.alexxlpz.crm_cbelleza.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Freno por IP a la API pública de centros ({@code /api/centers/**}): el buscador y el mapa ({@link Api#SEARCH}) y el
 * selector de hora ({@link Api#AVAILABILITY}). Son públicas y cada petición calcula agendas: sin límite, un script podía
 * dejar sin CPU al servidor. Los límites son anchos para el uso normal (un mapa que se mueve pide en cada parada, y
 * detrás de una misma IP puede haber varias personas) y se cuentan por minuto en memoria (se reinicia con la app).
 */
@Service
public class PublicApiLimiter {

    public static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int CLEANUP_SIZE = 10_000;

    public enum Api {
        SEARCH("Has hecho muchas búsquedas seguidas. Espera un minuto y vuelve a intentarlo."),
        AVAILABILITY("Has consultado muchas horas seguidas. Espera un minuto y vuelve a intentarlo.");

        private final String message;

        Api(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    private final Clock clock;
    private final Map<Api, Integer> limits;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public PublicApiLimiter(Clock clock,
                            @Value("${crm.security.api-limits.search:120}") int search,
                            @Value("${crm.security.api-limits.availability:60}") int availability) {
        this.clock = clock;
        this.limits = Map.of(Api.SEARCH, search, Api.AVAILABILITY, availability);
    }

    /** Peticiones por minuto que admite cada IP. */
    public int limit(Api api) {
        return limits.get(api);
    }

    /**
     * Apunta una petición de esa IP. Devuelve 0 si puede seguir o, si ya ha llegado al máximo del último minuto, los
     * segundos que faltan para que pueda volver a pedir (para la cabecera {@code Retry-After}).
     */
    public long acquire(Api api, String ip) {
        if (ip == null || ip.isBlank()) {
            return 0;
        }
        Instant now = clock.instant();
        if (windows.size() > CLEANUP_SIZE) {
            windows.values().removeIf(w -> w.expired(now));
        }
        Window window = windows.compute(api + ":" + ip, (k, w) -> w == null || w.expired(now)
                ? new Window(1, now) : new Window(w.count + 1, w.start));
        if (window.count <= limits.get(api)) {
            return 0;
        }
        long millis = Duration.between(now, window.start.plus(WINDOW)).toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }

    /** Peticiones del último minuto: la ventana empieza con la primera y dura {@link #WINDOW}. */
    private record Window(int count, Instant start) {
        boolean expired(Instant now) {
            return !now.isBefore(start.plus(WINDOW));
        }
    }
}
