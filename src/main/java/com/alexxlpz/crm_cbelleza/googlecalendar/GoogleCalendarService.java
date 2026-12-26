package com.alexxlpz.crm_cbelleza.googlecalendar;

import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.GoogleCalendarLink;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.GoogleCalendarLinkRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Sincronización de las citas con el Google Calendar de cada trabajador y de cada cliente.
 * <p>
 * No hace falta haber entrado con Google: el trabajador (desde «Mi Centro») o el cliente (desde «Mi Perfil»)
 * concede permiso con la cuenta de Google que quiera. Cuquora crea en esa cuenta un calendario propio
 * y solo puede tocar ese calendario (ámbito {@code calendar.app.created}), nunca el resto de su agenda.
 * Las citas confirmadas se copian ahí y se actualizan o borran al cambiar. Una misma cita puede estar a la vez
 * en el calendario del trabajador ({@code googleEventId}) y en el del cliente ({@code clientGoogleEventId}).
 * <p>
 * Ninguna llamada a Google se hace con una transacción abierta: se lee lo necesario en una transacción corta, se
 * cierra, se habla con Google (con los plazos de {@link HttpGoogleCalendarGateway}) y lo que devuelve se guarda en
 * otra transacción corta. Así un Google lento no deja conexiones de la base de datos ocupadas ni filas bloqueadas.
 * Si quien llama ya tiene una transacción (los tests, o borrar la cuenta), se usa esa.
 */
@Service
public class GoogleCalendarService {

    private static final Logger log = LoggerFactory.getLogger(GoogleCalendarService.class);

    private static final String AUTHORIZATION_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    /** openid + email solo para mostrar en el perfil qué cuenta de Google está conectada. */
    static final String SCOPES = "openid email https://www.googleapis.com/auth/calendar.app.created";
    static final String CLIENT_CALENDAR_NAME = "Mis citas · Cuquora";

    private final GoogleCalendarSettings settings;
    private final GoogleCalendarGateway google;
    private final GoogleTokenCipher cipher;
    private final GoogleCalendarLinkRepository links;
    private final AppointmentRepository appointments;
    private final UserRepository users;
    private final Clock clock;
    private final String siteUrl;
    /** Transacciones cortas alrededor de las llamadas a Google (se unen a la de quien llama si ya hay una). */
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;

    public GoogleCalendarService(GoogleCalendarSettings settings,
                                 GoogleCalendarGateway google,
                                 GoogleTokenCipher cipher,
                                 GoogleCalendarLinkRepository links,
                                 AppointmentRepository appointments,
                                 UserRepository users,
                                 Clock clock,
                                 PlatformTransactionManager transactionManager,
                                 @Value("${crm.site-url:}") String siteUrl) {
        this.settings = settings;
        this.google = google;
        this.cipher = cipher;
        this.links = links;
        this.appointments = appointments;
        this.users = users;
        this.clock = clock;
        this.siteUrl = siteUrl.strip().replaceAll("/+$", "");
        this.tx = new TransactionTemplate(transactionManager);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
    }

    /** Estado del interruptor de «Mi Centro» (trabajador) o de «Mi Perfil» (cliente). */
    @Transactional(readOnly = true)
    public CalendarSyncStatus status(Long userId) {
        if (!settings.isEnabled()) {
            return new CalendarSyncStatus(false, false, null);
        }
        return links.findByUserId(userId)
                .map(link -> new CalendarSyncStatus(true, true, link.getGoogleEmail()))
                .orElseGet(() -> new CalendarSyncStatus(true, false, null));
    }

    /**
     * Pantalla de permiso de Google. {@code access_type=offline} y {@code prompt=consent} para recibir
     * siempre un token de actualización: las citas se sincronizan aunque la persona no tenga la sesión abierta.
     */
    public String authorizationUrl(String state, String redirectUri) {
        ensureEnabled();
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URL)
                .queryParam("client_id", settings.clientId())
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("scope", SCOPES)
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("state", state)
                .encode()
                .build()
                .toUriString();
    }

    /**
     * Vuelta de Google con el permiso concedido: crea el calendario y copia las citas confirmadas futuras. Si ya tenía
     * otro calendario conectado, se olvida al guardar el nuevo (si Google falla antes, el anterior sigue como estaba).
     */
    public int connect(Long userId, String code, String redirectUri) {
        ensureEnabled();
        NewCalendar plan = readTx.execute(status -> planNewCalendar(userId));

        GoogleAuthorization authorization;
        String calendarId;
        try {
            authorization = google.exchangeCode(code, redirectUri);
            if (authorization.refreshToken() == null) {
                throw new BusinessRuleException("Google no ha concedido el acceso al calendario. Vuelve a activarlo y acepta todos los permisos.");
            }
            calendarId = google.createCalendar(authorization.refreshToken(), plan.name(), plan.timeZone());
        } catch (GoogleCalendarException e) {
            log.warn("No se ha podido conectar Google Calendar del usuario {}", userId, e);
            throw new BusinessRuleException("No se ha podido conectar con Google Calendar. Inténtalo de nuevo en unos minutos.");
        }

        Account account = tx.execute(status -> {
            links.findByUserId(userId).ifPresent(this::unlink);
            GoogleCalendarLink link = links.save(GoogleCalendarLink.builder()
                    .user(users.getReferenceById(userId))
                    .googleEmail(authorization.email())
                    .encryptedRefreshToken(cipher.encrypt(authorization.refreshToken()))
                    .calendarId(calendarId)
                    .connectedAt(LocalDateTime.now(clock))
                    .build());
            return new Account(link.getId(), userId, plan.client(), authorization.refreshToken(), calendarId);
        });

        // Calendario recién creado: todas van como eventos nuevos
        int copied = 0;
        for (UpcomingEvent upcoming : plan.upcoming()) {
            Outcome outcome = apply(upcoming.appointmentId(), new Change(account, null, upcoming.event()));
            if (outcome == Outcome.DONE) {
                copied++;
            } else if (outcome == Outcome.REVOKED) {
                break;
            }
        }
        return copied;
    }

    /** Lo que se lee antes de llamar a Google al conectar: nombre y zona del calendario y las citas que se copian. */
    private NewCalendar planNewCalendar(Long userId) {
        User user = users.findWithCenterById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado."));
        boolean client = user.getRole() == Role.CLIENT;
        LocalDateTime now = LocalDateTime.now(clock);
        List<Appointment> upcoming = client
                ? appointments.findByClientIdAndStatusAndDateTimeAfter(userId, AppointmentStatus.CONFIRMED, now)
                : appointments.findByWorkerIdAndStatusAndDateTimeAfter(userId, AppointmentStatus.CONFIRMED, now);
        List<UpcomingEvent> events = upcoming.stream()
                .map(app -> new UpcomingEvent(app.getId(), client ? toClientEvent(app) : toWorkerEvent(app)))
                .toList();
        return client
                ? new NewCalendar(true, CLIENT_CALENDAR_NAME, clientTimeZone(upcoming), events)
                : new NewCalendar(false, "Cuquora · " + user.getCenter().getName(), user.getCenter().getTimeZone(), events);
    }

    /** Apaga el interruptor: borra el calendario de Cuquora de su cuenta y retira el permiso. */
    public void disconnect(Long userId) {
        Account account = readTx.execute(status -> links.findByUserId(userId).map(this::account).orElse(null));
        if (account == null) {
            return;
        }
        try {
            google.deleteCalendar(account.refreshToken(), account.calendarId());
            google.revoke(account.refreshToken());
        } catch (GoogleCalendarException e) {
            // Aunque Google falle, en Cuquora queda desconectado; el permiso se puede quitar desde la cuenta de Google
            log.warn("No se ha podido limpiar Google Calendar del usuario {}", userId, e);
        }
        tx.executeWithoutResult(status -> links.findById(account.linkId()).ifPresent(this::unlink));
    }

    /**
     * Lleva a Google el estado actual de una cita, al calendario del trabajador y al del cliente:
     * crea o actualiza el evento si está confirmada y lo borra si no. Lo llama {@link GoogleCalendarSyncListener}
     * tras guardar la cita.
     */
    public void syncAppointment(Long appointmentId) {
        if (!settings.isEnabled()) {
            return;
        }
        List<Change> changes = tx.execute(status -> planSync(appointmentId));
        for (Change change : changes) {
            apply(appointmentId, change);
        }
    }

    /**
     * Qué hay que cambiar en cada calendario, leído en una transacción. Un evento apuntado en el calendario de alguien
     * que ya no lo tiene conectado se olvida aquí mismo (no hay nada que pedir a Google).
     */
    private List<Change> planSync(Long appointmentId) {
        Appointment appointment = appointments.findWithDetailsById(appointmentId).orElse(null);
        if (appointment == null) {
            return List.of();
        }
        boolean confirmed = appointment.getStatus() == AppointmentStatus.CONFIRMED;
        List<Change> changes = new ArrayList<>();

        // Calendario del trabajador. El evento está en el de otra persona (se cambió de profesional) o la cita ya no
        // está confirmada: se borra de donde esté y, si sigue confirmada, se crea en el del profesional nuevo
        Long workerId = appointment.getWorker() != null ? appointment.getWorker().getId() : null;
        String storedEventId = appointment.getGoogleEventId();
        boolean leavesOwner = false;
        if (storedEventId != null) {
            Long owner = appointment.getGoogleEventOwnerId() != null ? appointment.getGoogleEventOwnerId() : workerId;
            leavesOwner = !confirmed || !Objects.equals(owner, workerId);
            if (leavesOwner) {
                links.findByUserId(owner).ifPresentOrElse(
                        link -> changes.add(new Change(account(link), storedEventId, null)),
                        () -> forgetEvent(appointment, false));
            }
        }
        if (confirmed && workerId != null) {
            // En el calendario del profesional nuevo el evento todavía no existe
            String eventId = leavesOwner ? null : storedEventId;
            links.findByUserId(workerId).ifPresent(link -> changes.add(new Change(account(link), eventId, toWorkerEvent(appointment))));
        }

        // Calendario del cliente
        if (appointment.getClient() != null) {
            var link = links.findByUserId(appointment.getClient().getId());
            String clientEventId = appointment.getClientGoogleEventId();
            if (confirmed) {
                link.ifPresent(l -> changes.add(new Change(account(l), clientEventId, toClientEvent(appointment))));
            } else if (clientEventId != null) {
                link.ifPresentOrElse(l -> changes.add(new Change(account(l), clientEventId, null)),
                        () -> forgetEvent(appointment, true));
            }
        }
        return changes;
    }

    /**
     * Hace un cambio en Google, sin transacción abierta, y guarda el resultado en una corta. Si Google falla, la cita
     * sigue igual en Cuquora; si la persona retiró el permiso, se olvida su conexión.
     */
    private Outcome apply(Long appointmentId, Change change) {
        Account account = change.account();
        try {
            if (change.event() == null) {
                google.deleteEvent(account.refreshToken(), account.calendarId(), change.eventId());
                tx.executeWithoutResult(status -> recordRemoved(appointmentId, change));
            } else if (change.eventId() == null
                    || !google.updateEvent(account.refreshToken(), account.calendarId(), change.eventId(), change.event())) {
                String newId = google.insertEvent(account.refreshToken(), account.calendarId(), change.event());
                tx.executeWithoutResult(status -> recordInserted(appointmentId, account, newId));
            }
            return Outcome.DONE;
        } catch (GoogleCalendarException e) {
            if (e.isAccessRevoked()) {
                // Quitó el permiso desde Google: el interruptor vuelve a salir apagado
                log.info("El usuario {} ha retirado el permiso de Google Calendar; se desactiva la sincronización", account.userId());
                tx.executeWithoutResult(status -> links.findById(account.linkId()).ifPresent(this::unlink));
                return Outcome.REVOKED;
            }
            log.warn("No se ha podido sincronizar la cita {} con Google Calendar", appointmentId, e);
            return Outcome.FAILED;
        }
    }

    /** Apunta el evento recién creado en la cita (en el lado de quien tiene el calendario). */
    private void recordInserted(Long appointmentId, Account account, String eventId) {
        appointments.findById(appointmentId).ifPresent(appointment -> {
            if (account.client()) {
                appointment.setClientGoogleEventId(eventId);
            } else {
                appointment.setGoogleEventId(eventId);
                appointment.setGoogleEventOwnerId(account.userId());
            }
            appointments.save(appointment);
        });
    }

    /** Olvida el evento borrado, salvo que mientras tanto la cita ya apunte a otro. */
    private void recordRemoved(Long appointmentId, Change change) {
        appointments.findById(appointmentId).ifPresent(appointment -> {
            String current = change.account().client() ? appointment.getClientGoogleEventId() : appointment.getGoogleEventId();
            if (Objects.equals(current, change.eventId())) {
                forgetEvent(appointment, change.account().client());
            }
        });
    }

    private void forgetEvent(Appointment appointment, boolean client) {
        if (client) {
            appointment.setClientGoogleEventId(null);
        } else {
            appointment.setGoogleEventId(null);
            appointment.setGoogleEventOwnerId(null);
        }
        appointments.save(appointment);
    }

    /** Olvida la conexión y los eventos apuntados en sus citas. */
    private void unlink(GoogleCalendarLink link) {
        Long userId = link.getUser().getId();
        if (isClient(link)) {
            List<Appointment> synced = appointments.findByClientIdAndClientGoogleEventIdIsNotNull(userId);
            synced.forEach(appointment -> appointment.setClientGoogleEventId(null));
            appointments.saveAll(synced);
        } else {
            List<Appointment> synced = new ArrayList<>(appointments.findByWorkerIdAndGoogleEventIdIsNotNull(userId));
            appointments.findByGoogleEventOwnerId(userId).stream()
                    .filter(appointment -> !synced.contains(appointment))
                    .forEach(synced::add);
            synced.forEach(appointment -> {
                appointment.setGoogleEventId(null);
                appointment.setGoogleEventOwnerId(null);
            });
            appointments.saveAll(synced);
        }
        links.delete(link);
        links.flush();
    }

    private static boolean isClient(GoogleCalendarLink link) {
        return link.getUser().getRole() == Role.CLIENT;
    }

    /** Lo que hace falta para hablar con Google en nombre de alguien (el token ya descifrado). */
    private Account account(GoogleCalendarLink link) {
        return new Account(link.getId(), link.getUser().getId(), isClient(link),
                cipher.decrypt(link.getEncryptedRefreshToken()), link.getCalendarId());
    }

    private record Account(Long linkId, Long userId, boolean client, String refreshToken, String calendarId) {
    }

    /** Crear o actualizar un evento ({@code event} con datos) o borrarlo ({@code event} nulo). */
    private record Change(Account account, String eventId, CalendarEvent event) {
    }

    private record UpcomingEvent(Long appointmentId, CalendarEvent event) {
    }

    private record NewCalendar(boolean client, String name, String timeZone, List<UpcomingEvent> upcoming) {
    }

    private enum Outcome { DONE, FAILED, REVOKED }

    /** El calendario del cliente toma la zona de su próxima cita; cada evento lleva siempre la zona de su centro. */
    private static String clientTimeZone(List<Appointment> upcoming) {
        return upcoming.isEmpty() ? CenterTimeZones.DEFAULT : upcoming.getFirst().getCenter().getTimeZone();
    }

    private CalendarEvent toWorkerEvent(Appointment appointment) {
        String client = appointment.getClient() != null ? appointment.getClient().getName() : appointment.getGuestName();
        String phone = appointment.getClient() != null ? appointment.getClient().getPhone() : appointment.getGuestPhone();
        var treatment = appointment.getTreatment();

        StringBuilder description = new StringBuilder();
        description.append("Cliente: ").append(client != null ? client : "Sin nombre");
        if (phone != null && !phone.isBlank()) {
            description.append("\nTeléfono: ").append(phone);
        }
        description.append("\nTratamiento: ").append(treatment.getName())
                .append(" (").append(appointment.getDurationMinutes()).append(" min)");
        if (appointment.getWorkerMessage() != null && !appointment.getWorkerMessage().isBlank()) {
            description.append("\nMensaje al cliente: ").append(appointment.getWorkerMessage());
        }
        if (!siteUrl.isEmpty()) {
            description.append("\n\nVer en Cuquora: ").append(siteUrl)
                    .append("/worker/calendar?date=").append(appointment.getDateTime().toLocalDate());
        }
        return event(appointment, treatment.getName() + (client != null ? " · " + client : ""), description);
    }

    /** Lo que ve el cliente: centro, profesional y mensaje del centro. Nunca el resumen interno del tratamiento. */
    private CalendarEvent toClientEvent(Appointment appointment) {
        var treatment = appointment.getTreatment();
        var center = appointment.getCenter();

        StringBuilder description = new StringBuilder();
        description.append("Tratamiento: ").append(treatment.getName())
                .append(" (").append(appointment.getDurationMinutes()).append(" min)");
        description.append("\nCentro: ").append(center.getName());
        if (center.getPhone() != null && !center.getPhone().isBlank()) {
            description.append("\nTeléfono del centro: ").append(center.getPhone());
        }
        if (appointment.getWorker() != null) {
            description.append("\nTe atiende: ").append(appointment.getWorker().getName());
        }
        if (appointment.getWorkerMessage() != null && !appointment.getWorkerMessage().isBlank()) {
            description.append("\nMensaje del centro: ").append(appointment.getWorkerMessage());
        }
        if (!siteUrl.isEmpty()) {
            description.append("\n\nVer o anular en Cuquora: ").append(siteUrl).append("/client/appointments");
        }
        return event(appointment, treatment.getName() + " · " + center.getName(), description);
    }

    private static CalendarEvent event(Appointment appointment, String summary, StringBuilder description) {
        var center = appointment.getCenter();
        String location = center.getAddress() == null || center.getAddress().isBlank()
                ? center.getName()
                : center.getName() + ", " + center.getAddress();
        return new CalendarEvent(
                summary,
                description.toString(),
                location,
                appointment.getDateTime(),
                appointment.getEndDateTime(),
                center.getTimeZone());
    }

    private void ensureEnabled() {
        if (!settings.isEnabled()) {
            throw new BusinessRuleException("La sincronización con Google Calendar todavía no está disponible.");
        }
    }

    /** {@code available}: el servidor tiene las claves de Google; {@code connected}: esta persona la ha activado. */
    public record CalendarSyncStatus(boolean available, boolean connected, String googleEmail) {
    }
}
