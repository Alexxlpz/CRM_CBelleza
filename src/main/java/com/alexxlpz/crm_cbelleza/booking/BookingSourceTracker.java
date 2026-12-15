package com.alexxlpz.crm_cbelleza.booking;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Recuerda por dónde llegó la clienta a cada centro mientras dura su sesión, para apuntarlo en la cita que pida
 * (aunque por el camino entre, cree la cuenta o confirme el correo). Vale el último origen conocido: un enlace sin
 * etiqueta o una página de la propia web no lo borran.
 * <p>
 * Nunca abre una sesión por sí mismo (sin cookies nuevas): usa la de siempre si ya la hay. En la primera visita a la
 * ficha pública aún no hay, así que ahí el origen viaja también en el enlace de «Reservar» ({@code ?desde=}) y se
 * apunta al llegar a la reserva.
 */
@Component
public class BookingSourceTracker {

    static final String SESSION_KEY = BookingSourceTracker.class.getName() + ".SOURCES";

    /** El origen de esta visita: la etiqueta {@code desde} o, si no la lleva, la web de la que viene. */
    public Optional<BookingSource> detect(HttpServletRequest request, String desde) {
        return BookingSource.fromParam(desde).or(() -> BookingSource.fromReferer(request.getHeader(HttpHeaders.REFERER)));
    }

    /**
     * Apunta el origen de esta visita al centro si hay sesión, y devuelve el que vale ahora (el de esta visita o el
     * que ya estaba apuntado); vacío si no se sabe.
     */
    public Optional<BookingSource> remember(HttpServletRequest request, Long centerId, String desde) {
        Optional<BookingSource> detected = detect(request, desde);
        HttpSession session = request.getSession(false);
        if (session == null || centerId == null) {
            return detected;
        }
        if (detected.isPresent()) {
            Map<Long, BookingSource> sources = new HashMap<>(stored(session));
            sources.put(centerId, detected.get());
            session.setAttribute(SESSION_KEY, sources);
            return detected;
        }
        return Optional.ofNullable(stored(session).get(centerId));
    }

    /** El origen que se guarda en la cita que se pide ahora en ese centro. */
    public BookingSource sourceFor(HttpServletRequest request, Long centerId) {
        HttpSession session = request.getSession(false);
        BookingSource stored = session == null ? null : stored(session).get(centerId);
        return stored != null ? stored : BookingSource.DIRECT;
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, BookingSource> stored(HttpSession session) {
        return session.getAttribute(SESSION_KEY) instanceof Map<?, ?> map ? (Map<Long, BookingSource>) map : Map.of();
    }
}
