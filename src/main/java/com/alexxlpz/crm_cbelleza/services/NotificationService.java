package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.ClientCard;
import com.alexxlpz.crm_cbelleza.entities.Inventory;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Avisos de la campana del panel del trabajador (stock, citas y fichas pendientes). */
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

    public List<NotificationItem> getNotificationsForCenter(Long centerId) {
        if (centerId == null) {
            return List.of();
        }
        // «Hoy» y «mañana» en la hora local del centro, la misma en la que se guardan sus citas
        LocalDateTime now = CenterClock.now(clock, centerRepository.findById(centerId).orElse(null));
        LocalDate today = now.toLocalDate();
        List<NotificationItem> notifications = new ArrayList<>(stockAlerts(centerId));
        // Solo lo que puede salir en la campana: de hoy en adelante y lo que ha cambiado en las últimas 24 h
        List<Appointment> appointments = new ArrayList<>(appointmentRepository.findForNotifications(centerId,
                today.atStartOfDay(), LocalDateTime.now(clock).minusHours(24)));
        appointments.sort(Comparator.comparing(Appointment::getDateTime).reversed());
        notifications.addAll(clientResponseAlerts(appointments));
        notifications.addAll(reviewAlerts(centerId));
        notifications.addAll(appointmentAlerts(appointments, now));
        pendingCardsAlert(centerId, today).ifPresent(notifications::add);
        return notifications;
    }

    private List<NotificationItem> stockAlerts(Long centerId) {
        List<NotificationItem> alerts = new ArrayList<>();
        for (Inventory item : inventoryRepository.findByCenterId(centerId)) {
            String product = item.getProduct().getName();
            if (item.getStock() == 0) {
                alerts.add(new NotificationItem("Agotado: " + product + ". Hay que reponerlo.", "/worker/inventory"));
            } else if (item.isLowStock()) {
                alerts.add(new NotificationItem("Stock bajo: quedan " + item.getStock() + " ud de " + product + ".", "/worker/inventory"));
            }
        }
        return alerts;
    }

    private List<NotificationItem> appointmentAlerts(List<Appointment> appointments, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        LocalDate tomorrow = today.plusDays(1);
        // Solo las que aún se pueden contestar: una solicitud cuya hora ya pasó no se puede aceptar (como en «Por aprobar»)
        List<Appointment> pending = appointments.stream()
                .filter(a -> a.getStatus() == AppointmentStatus.PENDING && a.getDateTime().isAfter(now))
                .toList();
        long todayCount = countConfirmedOn(appointments, today);
        long tomorrowCount = countConfirmedOn(appointments, tomorrow);

        List<NotificationItem> alerts = new ArrayList<>();
        if (!pending.isEmpty()) {
            LocalDate earliest = pending.stream().map(a -> a.getDateTime().toLocalDate()).min(LocalDate::compareTo).orElse(today);
            int n = pending.size();
            alerts.add(new NotificationItem(
                    "Tienes " + n + plural(n, " solicitud", " solicitudes") + " de cita " + plural(n, "pendiente", "pendientes") + " de aprobación.",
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
     * aceptar o no una propuesta, anular una cita.
     */
    private List<NotificationItem> clientResponseAlerts(List<Appointment> appointments) {
        LocalDateTime since = LocalDateTime.now(clock).minusHours(24);
        DateTimeFormatter when = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");
        List<NotificationItem> alerts = new ArrayList<>();
        for (Appointment app : appointments) {
            if (app.getLastChange() == null || app.getLastChangeAt() == null || app.getLastChangeAt().isBefore(since)) {
                continue;
            }
            String client = app.getClient() != null ? app.getClient().getName() : "Un cliente";
            String url = "/worker/calendar?date=" + app.getDateTime().toLocalDate();
            String message = switch (app.getLastChange()) {
                case BOOKED -> client + " ha reservado " + app.getTreatment().getName() + " el " + app.getDateTime().format(when)
                        + " (confirmada automáticamente).";
                case PROPOSAL_ACCEPTED -> client + " ha aceptado tu propuesta: " + app.getDateTime().format(when) + ".";
                case PROPOSAL_DECLINED -> client + " no puede venir a ninguna de las horas que le propusiste.";
                case CANCELLED_BY_CLIENT -> client + " ha anulado su cita del " + app.getDateTime().format(when) + ".";
                case RESCHEDULED_BY_CLIENT -> client + " ha cambiado su cita de " + app.getTreatment().getName() + ": ahora es el "
                        + app.getDateTime().format(when) + ".";
                case PROPOSAL_EXPIRED -> "La propuesta a " + client + " ha caducado sin respuesta.";
                default -> null;
            };
            if (message != null) {
                alerts.add(new NotificationItem(message, url));
            }
        }
        return alerts;
    }

    /** Reseñas recibidas en las últimas 24 h. */
    private List<NotificationItem> reviewAlerts(Long centerId) {
        return reviewRepository.findByCenterIdAndCreatedAtAfter(centerId, LocalDateTime.now(clock).minusHours(24)).stream()
                .map(review -> new NotificationItem(review.getAuthorName() + " ha valorado su cita con " + review.getRating()
                        + (review.getRating() == 1 ? " estrella." : " estrellas."), "/worker/reviews"))
                .toList();
    }

    /** Clientes atendidos (hasta hoy) cuya ficha sigue vacía. */
    private Optional<NotificationItem> pendingCardsAlert(Long centerId, LocalDate today) {
        Map<Long, String> cardsData = clientCardRepository.findByCenterId(centerId).stream()
                .filter(card -> card.getClient() != null)
                .collect(Collectors.toMap(card -> card.getClient().getId(), ClientCard::getDataJson, (a, b) -> a));

        // Una cita confirmada ya pasada cuenta como visita aunque el programador aún no la haya completado
        List<Long> pendingClients = appointmentRepository
                .findVisitClientIdsBefore(centerId, VISIT_STATUSES, today.plusDays(1).atStartOfDay()).stream()
                .filter(clientId -> !json.hasAnyValue(cardsData.get(clientId)))
                .toList();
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

    private static long countConfirmedOn(List<Appointment> appointments, LocalDate date) {
        return appointments.stream()
                .filter(a -> a.getStatus() == AppointmentStatus.CONFIRMED)
                .filter(a -> a.getDateTime().toLocalDate().isEqual(date))
                .count();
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
