package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.AppointmentChange;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.ClientCardRepository;
import com.alexxlpz.crm_cbelleza.repositories.InventoryRepository;
import com.alexxlpz.crm_cbelleza.repositories.ReviewRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Avisos de la campana del panel del trabajador (stock, citas, reseñas y fichas pendientes). */
@Service
@Transactional(readOnly = true)
public class NotificationService {

    private static final Set<AppointmentStatus> VISIT_STATUSES = Set.of(AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);

    private final InventoryRepository inventoryRepository;
    private final AppointmentRepository appointmentRepository;
    private final ClientCardRepository clientCardRepository;
    private final ClientCardJson json;
    private final ReviewRepository reviewRepository;
    private final CenterRepository centerRepository;
    private final UserRepository userRepository;
    private final Clock clock;

    public NotificationService(InventoryRepository inventoryRepository,
                               AppointmentRepository appointmentRepository,
                               ClientCardRepository clientCardRepository,
                               ClientCardJson json,
                               ReviewRepository reviewRepository,
                               CenterRepository centerRepository,
                               UserRepository userRepository,
                               Clock clock) {
        this.userRepository = userRepository;
        this.reviewRepository = reviewRepository;
        this.centerRepository = centerRepository;
        this.inventoryRepository = inventoryRepository;
        this.appointmentRepository = appointmentRepository;
        this.clientCardRepository = clientCardRepository;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Se pinta en cada página de /worker, así que no carga citas, fichas ni inventario enteros: cada aviso lee solo lo
     * que enseña (los productos agotados o bajo mínimos, las citas cambiadas en las últimas 24 h, un recuento de las
     * solicitudes pendientes, las confirmadas de hoy y mañana y los clientes con la ficha sin rellenar).
     */
    public List<NotificationItem> getNotificationsForCenter(Long centerId) {
        if (centerId == null) {
            return List.of();
        }
        // «Hoy» y «mañana» en la hora local del centro, la misma en la que se guardan sus citas
        LocalDateTime now = CenterClock.now(clock, centerRepository.findById(centerId).orElse(null));
        LocalDate today = now.toLocalDate();
        // Lo que ha pasado en las últimas 24 h (lastChangeAt y las reseñas se apuntan con la hora del servidor)
        LocalDateTime since = LocalDateTime.now(clock).minusHours(24);
        List<NotificationItem> notifications = new ArrayList<>(stockAlerts(centerId));
        notifications.addAll(clientResponseAlerts(centerId, since));
        notifications.addAll(reviewAlerts(centerId, since));
        notifications.addAll(appointmentAlerts(centerId, now));
        pendingCardsAlert(centerId, today).ifPresent(notifications::add);
        return notifications;
    }

    private List<NotificationItem> stockAlerts(Long centerId) {
        List<NotificationItem> alerts = new ArrayList<>();
        for (Object[] row : inventoryRepository.findStockAlerts(centerId)) {
            String product = (String) row[0];
            int stock = ((Number) row[1]).intValue();
            if (stock == 0) {
                alerts.add(new NotificationItem("Agotado: " + product + ". Hay que reponerlo.", "/worker/inventory"));
            } else {
                alerts.add(new NotificationItem("Stock bajo: quedan " + stock + " ud de " + product + ".", "/worker/inventory"));
            }
        }
        return alerts;
    }

    private List<NotificationItem> appointmentAlerts(Long centerId, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        LocalDate tomorrow = today.plusDays(1);
        // Solo las que aún se pueden contestar: una solicitud cuya hora ya pasó no se puede aceptar (como en «Por aprobar»)
        Object[] pending = appointmentRepository.summarizeAfter(centerId, AppointmentStatus.PENDING, now).getFirst();
        long n = ((Number) pending[0]).longValue();
        // Confirmadas de hoy y mañana que aún no han terminado (las terminadas ya se leen como completadas)
        Map<LocalDate, Long> confirmed = appointmentRepository.findRowsBetween(centerId, AppointmentStatus.CONFIRMED,
                        today.atStartOfDay(), today.plusDays(2).atStartOfDay()).stream()
                .filter(row -> row.statusAt(now) == AppointmentStatus.CONFIRMED)
                .collect(Collectors.groupingBy(row -> row.dateTime().toLocalDate(), Collectors.counting()));
        long todayCount = confirmed.getOrDefault(today, 0L);
        long tomorrowCount = confirmed.getOrDefault(tomorrow, 0L);

        List<NotificationItem> alerts = new ArrayList<>();
        if (n > 0) {
            LocalDate earliest = ((LocalDateTime) pending[1]).toLocalDate();
            // Cuándo vence el plazo de la primera; pasado, la clienta ya lo sabe y aún se puede aceptar hasta 2 h antes
            // de la cita (BookingService.expireRequests)
            LocalDateTime firstDueAt = (LocalDateTime) pending[2];
            String firstDue = firstDueAt == null ? ""
                    : !firstDueAt.isAfter(now) ? " " + plural(n, "Ha pasado su plazo", "Alguna ha pasado su plazo")
                            + ": aceptadla antes de que se rechace sola."
                    : " " + plural(n, "Vence", "La primera vence") + " " + dueLabel(firstDueAt, today) + ".";
            alerts.add(new NotificationItem(
                    "Tienes " + n + plural(n, " solicitud", " solicitudes") + " de cita " + plural(n, "pendiente", "pendientes") + " de aprobación."
                            + firstDue,
                    "/worker/calendar?date=" + earliest));
        }
        if (todayCount > 0) {
            alerts.add(new NotificationItem(
                    "Tienes " + todayCount + plural(todayCount, " cita confirmada", " citas confirmadas") + " para hoy.",
                    "/worker/calendar?date=" + today));
        }
        if (tomorrowCount > 0) {
            alerts.add(new NotificationItem(
                    "Tienes " + tomorrowCount + plural(tomorrowCount, " cita confirmada", " citas confirmadas") + " para mañana.",
                    "/worker/calendar?date=" + tomorrow));
        }
        return alerts;
    }

    /**
     * Lo que han hecho los clientes en las últimas 24 h: reservar una cita que se ha confirmado automáticamente,
     * aceptar o no una propuesta, anular una cita. Sea cual sea la fecha de la cita (también una lejana o ya pasada).
     */
    private List<NotificationItem> clientResponseAlerts(Long centerId, LocalDateTime since) {
        DateTimeFormatter when = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");
        List<NotificationItem> alerts = new ArrayList<>();
        for (Object[] row : appointmentRepository.findRecentChanges(centerId, since)) {
            AppointmentChange change = (AppointmentChange) row[0];
            LocalDateTime dateTime = (LocalDateTime) row[1];
            String client = row[2] != null ? (String) row[2] : "Un cliente";
            String treatment = (String) row[3];
            String url = "/worker/calendar?date=" + dateTime.toLocalDate();
            String message = switch (change) {
                case BOOKED -> client + " ha reservado " + treatment + " el " + dateTime.format(when)
                        + " (confirmada automáticamente).";
                case PROPOSAL_ACCEPTED -> client + " ha aceptado tu propuesta: " + dateTime.format(when) + ".";
                case PROPOSAL_DECLINED -> client + " no puede venir a ninguna de las horas que le propusiste.";
                case CANCELLED_BY_CLIENT -> client + " ha anulado su cita del " + dateTime.format(when) + ".";
                case RESCHEDULED_BY_CLIENT -> client + " ha cambiado su cita de " + treatment + ": ahora es el "
                        + dateTime.format(when) + ".";
                case PROPOSAL_EXPIRED -> "La propuesta a " + client + " ha caducado sin respuesta.";
                case REQUEST_EXPIRED -> "Nadie contestó a tiempo la solicitud de " + client + " (" + treatment
                        + ", " + dateTime.format(when) + "): se ha rechazado sola.";
                default -> null;
            };
            if (message != null) {
                alerts.add(new NotificationItem(message, url));
            }
        }
        return alerts;
    }

    /** Reseñas recibidas en las últimas 24 h. */
    private List<NotificationItem> reviewAlerts(Long centerId, LocalDateTime since) {
        return reviewRepository.findByCenterIdAndCreatedAtAfter(centerId, since).stream()
                .map(review -> new NotificationItem(review.getAuthorName() + " ha valorado su cita con " + review.getRating()
                        + (review.getRating() == 1 ? " estrella." : " estrellas."), "/worker/reviews"))
                .toList();
    }

    /**
     * Clientes atendidos (hasta hoy) cuya ficha sigue vacía. Las fichas que seguro tienen algo escrito las descarta la
     * base de datos ({@link ClientCardJson#SURELY_FILLED}); de las demás solo se leen las que no se pueden decidir así.
     */
    private Optional<NotificationItem> pendingCardsAlert(Long centerId, LocalDate today) {
        // Una cita confirmada ya pasada cuenta como visita aunque el programador aún no la haya completado
        List<Long> candidates = appointmentRepository.findVisitClientIdsWithoutFilledCard(centerId, VISIT_STATUSES,
                today.plusDays(1).atStartOfDay(), ClientCardJson.SURELY_FILLED);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        Set<Long> filled = new HashSet<>();
        for (Object[] card : clientCardRepository.findUnclearCards(centerId, ClientCardJson.SURELY_FILLED,
                ClientCardJson.MIN_FILLED_LENGTH)) {
            if (json.hasAnyValue((String) card[1])) {
                filled.add((Long) card[0]);
            }
        }
        List<Long> pendingClients = candidates.stream().filter(clientId -> !filled.contains(clientId)).toList();
        if (pendingClients.isEmpty()) {
            return Optional.empty();
        }
        if (pendingClients.size() == 1) {
            User client = userRepository.findById(pendingClients.getFirst()).orElse(null);
            if (client != null) {
                return Optional.of(new NotificationItem(
                        "Ficha pendiente: recuerda rellenar la ficha de " + client.getName() + " tras su cita.",
                        "/worker/clients/" + client.getId()));
            }
        }
        return Optional.of(new NotificationItem(
                "Tienes " + pendingClients.size() + " fichas de clientes pendientes de rellenar tras sus citas.",
                "/worker/clients"));
    }

    /** «hoy a las 14:30», «mañana a las 09:00» o «el 26/12 a las 10:00». */
    private static String dueLabel(LocalDateTime due, LocalDate today) {
        LocalDate day = due.toLocalDate();
        String time = " a las " + due.format(DateTimeFormatter.ofPattern("HH:mm"));
        if (day.equals(today)) {
            return "hoy" + time;
        }
        return (day.equals(today.plusDays(1)) ? "mañana" : "el " + due.format(DateTimeFormatter.ofPattern("dd/MM"))) + time;
    }

    private static String plural(long n, String singular, String pluralForm) {
        return n == 1 ? singular : pluralForm;
    }

    /** {@code key}: huella para poder quitarlo de la campana ({@link NotificationKeys}). */
    public record NotificationItem(String key, String message, String url) {
        public NotificationItem(String message, String url) {
            this(NotificationKeys.of(message, url), message, url);
        }
    }
}
