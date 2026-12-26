package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.dto.ClientCardFieldDTO;
import com.alexxlpz.crm_cbelleza.dto.ClientSummaryDTO;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.ClientCard;
import com.alexxlpz.crm_cbelleza.entities.Role;
import com.alexxlpz.crm_cbelleza.entities.User;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.DuplicateClientException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.forms.Emails;
import com.alexxlpz.crm_cbelleza.forms.FormText;
import com.alexxlpz.crm_cbelleza.forms.NewClientForm;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import com.alexxlpz.crm_cbelleza.repositories.ClientCardRepository;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Cartera de clientes y fichas técnicas de un centro.
 * Un cliente forma parte de la cartera si tiene al menos una cita confirmada/completada en el centro
 * o si el centro le ha creado una ficha.
 */
@Service
@Transactional
public class ClientCardService {

    private static final Set<AppointmentStatus> VISIT_STATUSES = Set.of(AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);
    /** Campo de la plantilla por defecto donde se guardan las notas iniciales del alta manual. */
    private static final int MAX_NAME = 120;
    private static final int MAX_PHONE = 24;
    private static final int MIN_PHONE_DIGITS = 6;
    private static final String DEFAULT_NOTES_FIELD = "observaciones_preferencias";

    private final ClientCardRepository clientCardRepository;
    private final CenterRepository centerRepository;
    private final UserRepository userRepository;
    private final AppointmentRepository appointmentRepository;
    private final ClientCardTemplateService templateService;
    private final UserService userService;
    private final ClientCardJson json;
    private final Clock clock;

    public ClientCardService(ClientCardRepository clientCardRepository,
                             CenterRepository centerRepository,
                             UserRepository userRepository,
                             AppointmentRepository appointmentRepository,
                             ClientCardTemplateService templateService,
                             UserService userService,
                             ClientCardJson json,
                             Clock clock) {
        this.clientCardRepository = clientCardRepository;
        this.centerRepository = centerRepository;
        this.userRepository = userRepository;
        this.appointmentRepository = appointmentRepository;
        this.templateService = templateService;
        this.userService = userService;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Lanza {@link ResourceNotFoundException} si el cliente no pertenece a la cartera del centro o ha borrado su
     * cuenta: lo que queda de él (citas pasadas como «Cliente eliminado») ya no se puede abrir, ni venderle, ni darle
     * cita, ni guardarle una ficha.
     */
    @Transactional(readOnly = true)
    public User requireClientOfCenter(Long centerId, Long clientId) {
        boolean belongs = clientCardRepository.existsByCenterIdAndClientId(centerId, clientId)
                || appointmentRepository.existsByCenterIdAndClientIdAndStatusIn(centerId, clientId, VISIT_STATUSES);
        if (!belongs) {
            throw new ResourceNotFoundException("Este cliente no forma parte de la cartera de tu centro.");
        }
        User client = userRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente no encontrado."));
        if (client.isDeleted()) {
            throw new ResourceNotFoundException("Este cliente ha borrado su cuenta.");
        }
        return client;
    }

    /**
     * Datos que necesita la vista de detalle de un cliente. Solo lee: si aún no tiene ficha, se enseña una en blanco
     * sin guardarla (antes abrirla la creaba y salía «Última edición: ahora» en una ficha que nadie había tocado).
     */
    @Transactional(readOnly = true)
    public ClientCardView getCardView(Long centerId, Long clientId) {
        User client = requireClientOfCenter(centerId, clientId);
        ClientCard card = clientCardRepository.findByCenterIdAndClientId(centerId, client.getId())
                .orElseGet(() -> blankCard(null, client));
        return new ClientCardView(client, card, templateService.getFields(centerId), json.readData(card.getDataJson()));
    }

    /** Mensaje si se intenta guardar la ficha con datos sin el consentimiento de la clienta. */
    public static final String CONSENT_REQUIRED = "Para guardar la ficha técnica marca «La clienta ha dado su consentimiento»: "
            + "puede llevar datos de salud, como alergias. Si no lo da, deja los campos vacíos.";

    /**
     * Guarda la ficha técnica. Solo se guardan los campos de la plantilla del centro con algo escrito. Como puede
     * llevar datos de salud (alergias, contraindicaciones: art. 9 RGPD), con algún campo relleno hace falta
     * {@code consent}: la clienta ha dado su consentimiento explícito. Se apunta quién lo marcó y cuándo; si se
     * desmarca con la ficha vacía, se quita. Una clienta sin cuenta (dada de alta por el centro) lo da en el propio
     * centro: no hace falta la casilla.
     */
    public void saveCardData(Long centerId, Long clientId, Map<String, String> values, boolean consent, Long workerId) {
        User client = requireClientOfCenter(centerId, clientId);
        Map<String, String> data = new LinkedHashMap<>();
        templateService.getFields(centerId).forEach(field -> {
            String value = values.get(field.getId());
            if (!FormText.isBlank(value)) {
                data.put(field.getId(), value.strip());
            }
        });
        boolean consented = consent || !client.hasAccount();
        if (!data.isEmpty() && !consented) {
            throw new BusinessRuleException(CONSENT_REQUIRED);
        }
        ClientCard card = getOrCreateCard(centerId, client);
        recordConsent(card, consented, workerId);
        card.setDataJson(json.write(data));
        card.setUpdatedAt(LocalDateTime.now(clock));
        card.setUpdatedBy(workerId != null ? userRepository.getReferenceById(workerId) : null);
        clientCardRepository.save(card);
    }

    /** Si la clienta ya ha dado su consentimiento a este centro (al reservar no se le vuelve a preguntar). */
    @Transactional(readOnly = true)
    public boolean hasHealthConsent(Long centerId, Long clientId) {
        return clientCardRepository.findByCenterIdAndClientId(centerId, clientId).map(ClientCard::hasHealthConsent).orElse(false);
    }

    /** Mensaje si se intenta guardar el resumen de una cita con texto sin el consentimiento de la clienta. */
    public static final String SUMMARY_CONSENT_REQUIRED = "Para guardar el resumen marca «La clienta ha dado su consentimiento»: "
            + "puede llevar datos de salud, como reacciones o alergias. Si no lo da, deja el resumen vacío; el precio se guarda igual.";
    /** Mensaje si se intenta subir una foto o un vídeo al resumen sin el consentimiento de la clienta. */
    public static final String MEDIA_CONSENT_REQUIRED = "Para añadir fotos o vídeos marca antes «La clienta ha dado su consentimiento»: "
            + "pueden mostrar datos de salud, como una reacción.";

    /**
     * Si falta el consentimiento para guardar datos de salud de esta clienta en el centro (ficha técnica, resumen del
     * tratamiento, fotos y vídeos): tiene cuenta y todavía no lo ha dado. Una clienta sin cuenta (dada de alta por el
     * centro, o una cita sin clienta registrada) lo da en el propio centro: no hace falta la casilla.
     */
    @Transactional(readOnly = true)
    public boolean isHealthConsentMissing(Long centerId, User client) {
        return client != null && client.hasAccount() && !hasHealthConsent(centerId, client.getId());
    }

    /** De los clientes dados, los que ya han dado su consentimiento al centro (la agenda lo pide de una vez). */
    @Transactional(readOnly = true)
    public Set<Long> withHealthConsent(Long centerId, Collection<Long> clientIds) {
        if (clientIds.isEmpty()) {
            return Set.of();
        }
        return clientCardRepository.findByCenterIdAndClientIdIn(centerId, clientIds).stream()
                .filter(card -> card.getClient() != null && card.hasHealthConsent())
                .map(card -> card.getClient().getId())
                .collect(Collectors.toSet());
    }

    /**
     * Quien la atiende marca que la clienta ha dado su consentimiento (casilla del resumen del tratamiento). Vale para
     * todo el centro, como el de la ficha. Si no tiene ficha se crea vacía, sin fecha de edición.
     */
    public void recordConsentFromTeam(Long centerId, User client, Long workerId) {
        ClientCard card = clientCardRepository.findByCenterIdAndClientId(centerId, client.getId())
                .orElseGet(() -> blankCard(center(centerId), client));
        if (!card.hasHealthConsent()) {
            card.setHealthConsentAt(LocalDateTime.now(clock));
            card.setHealthConsentBy(workerId != null ? userRepository.getReferenceById(workerId) : null);
            clientCardRepository.save(card);
        }
    }

    /**
     * La propia clienta da su consentimiento al reservar (casilla opcional, una vez por centro): el equipo ya no
     * tiene que pedírselo. Si no tiene ficha se crea vacía, sin fecha de edición (nadie ha escrito nada todavía).
     */
    public void recordConsentFromClient(Long centerId, Long clientId) {
        User client = userRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente no encontrado."));
        ClientCard card = clientCardRepository.findByCenterIdAndClientId(centerId, clientId)
                .orElseGet(() -> blankCard(center(centerId), client));
        if (!card.hasHealthConsent()) {
            card.setHealthConsentAt(LocalDateTime.now(clock));
            card.setHealthConsentBy(client);
            clientCardRepository.save(card);
        }
    }

    /** Centros con su consentimiento, para «Tu ficha en los centros» del perfil. */
    @Transactional(readOnly = true)
    public List<ConsentGiven> consentsOfClient(Long clientId) {
        return clientCardRepository.findByClientIdAndHealthConsentAtIsNotNullOrderByHealthConsentAtDesc(clientId).stream()
                .map(card -> new ConsentGiven(card.getCenter().getId(), card.getCenter().getName(), card.getHealthConsentAt()))
                .toList();
    }

    /** Un centro al que la clienta ha dado su consentimiento y desde cuándo. */
    public record ConsentGiven(Long centerId, String centerName, LocalDateTime since) {
    }

    private void recordConsent(ClientCard card, boolean consent, Long workerId) {
        if (consent && !card.hasHealthConsent()) {
            card.setHealthConsentAt(LocalDateTime.now(clock));
            card.setHealthConsentBy(workerId != null ? userRepository.getReferenceById(workerId) : null);
        } else if (!consent) {
            card.setHealthConsentAt(null);
            card.setHealthConsentBy(null);
        }
    }

    @Transactional(readOnly = true)
    public List<ClientSummaryDTO> getClientsForCenter(Long centerId, String searchQuery) {
        Map<Long, ClientCard> cardsByClient = clientCardRepository.findByCenterId(centerId).stream()
                .filter(card -> card.getClient() != null)
                .collect(Collectors.toMap(card -> card.getClient().getId(), Function.identity(), (a, b) -> a));

        Map<Long, List<Appointment>> appointmentsByClient = new LinkedHashMap<>();
        for (Appointment app : appointmentRepository.findByCenterIdOrderByDateTimeDesc(centerId)) {
            // Quien ha borrado su cuenta ya no está en la cartera; sus citas pasadas solo cuentan en los números
            if (app.getClient() != null && !app.getClient().isDeleted()) {
                appointmentsByClient.computeIfAbsent(app.getClient().getId(), id -> new ArrayList<>()).add(app);
            }
        }

        List<ClientSummaryDTO> result = new ArrayList<>();
        appointmentsByClient.forEach((clientId, apps) -> {
            ClientCard card = cardsByClient.get(clientId);
            boolean filled = card != null && json.hasAnyValue(card.getDataJson());
            long visits = apps.stream().filter(a -> VISIT_STATUSES.contains(a.getStatus())).count();
            if (visits == 0 && !filled) {
                return; // solo solicitudes pendientes/rechazadas: aún no es cliente del centro
            }
            Appointment lastCompleted = apps.stream()
                    .filter(a -> a.getStatus() == AppointmentStatus.COMPLETED)
                    .findFirst()
                    .orElse(null);
            result.add(summary(apps.getFirst().getClient(), card, filled, (int) (visits > 0 ? visits : apps.size()),
                    lastCompleted != null ? lastCompleted.getDateTime() : null));
        });

        // Clientes dados de alta manualmente que aún no tienen citas
        cardsByClient.forEach((clientId, card) -> {
            if (!appointmentsByClient.containsKey(clientId)) {
                result.add(summary(card.getClient(), card, json.hasAnyValue(card.getDataJson()), 0, null));
            }
        });

        return result.stream().filter(matches(searchQuery)).toList();
    }

    /** Como {@link #createClientManually(Long, NewClientForm, Long, boolean)} sin dar de alta duplicados. */
    public NewClient createClientManually(Long centerId, NewClientForm form, Long workerId) {
        return createClientManually(centerId, form, workerId, false);
    }

    /**
     * Alta manual de un cliente desde la cartera (o desde la agenda al crear una cita): siempre un cliente nuevo sin
     * cuenta. El teléfono se guarda con el formato del registro («+34 612 345 678», con el prefijo del país del centro
     * si no trae otro) y el correo tiene que ser válido. Si ya hay alguien en la cartera del centro con ese teléfono o
     * correo se lanza {@link DuplicateClientException}, salvo con {@code allowDuplicate} (quien lo da de alta ha visto
     * el aviso y es otra persona). Nunca mira cuentas de otros centros: no se revela si un correo o teléfono existe en
     * la plataforma ni se da acceso a sus datos.
     */
    public NewClient createClientManually(Long centerId, NewClientForm form, Long workerId, boolean allowDuplicate) {
        if (FormText.isBlank(form.name()) || FormText.isBlank(form.phone())) {
            throw new BusinessRuleException("El nombre y el teléfono son obligatorios para dar de alta a un cliente.");
        }
        String name = FormText.collapseSpaces(form.name().trim());
        if (name.length() < 2 || name.length() > MAX_NAME) {
            throw new BusinessRuleException("El nombre tiene que tener entre 2 y " + MAX_NAME + " caracteres.");
        }
        String country = centerRepository.findById(centerId)
                .map(center -> PhoneNumbers.countryForTimeZone(center.getTimeZone()))
                .orElse(PhoneNumbers.DEFAULT_COUNTRY);
        String phone = PhoneNumbers.normalize(country, form.phone());
        String email = FormText.trimToNull(form.email());
        if (email != null) {
            email = Emails.normalize(email);
            if (!Emails.isValid(email) || email.endsWith(User.PLACEHOLDER_EMAIL_DOMAIN)) {
                throw new BusinessRuleException("Revisa el correo: tiene que ser como usuario@gmail.com. Si no tiene, déjalo en blanco.");
            }
        }

        if (!allowDuplicate) {
            Optional<User> samePhone = findClientOfCenter(centerId, country, phone, null);
            Optional<User> existing = samePhone.isPresent() ? samePhone : findClientOfCenter(centerId, country, null, email);
            if (existing.isPresent()) {
                throw new DuplicateClientException(existing.get().getId(), existing.get().getName(), samePhone.isPresent());
            }
        }
        // Un correo que ya usa otra cuenta no se puede repetir: el cliente se guarda sin él
        boolean emailSkipped = email != null && userRepository.findByEmailIgnoreCase(email).isPresent();
        String storedEmail = email != null && !emailSkipped ? email : placeholderEmail(phone);
        // Sin contraseña: la cuenta no puede iniciar sesión hasta que el cliente se registre.
        User client = userService.createUser(name, storedEmail, phone, null, Role.CLIENT, null);

        ClientCard card = getOrCreateCard(centerId, client);
        // Las notas iniciales: la clienta está en el centro y da allí su consentimiento
        boolean withNotes = !FormText.isBlank(form.initialNotes());
        if (withNotes) {
            Map<String, String> data = json.readData(card.getDataJson());
            data.put(notesFieldId(centerId), form.initialNotes().trim());
            card.setDataJson(json.write(data));
            recordConsent(card, true, workerId);
        }
        card.setUpdatedAt(LocalDateTime.now(clock));
        card.setUpdatedBy(workerId != null ? userRepository.getReferenceById(workerId) : null);
        clientCardRepository.save(card);
        return new NewClient(client.getId(), emailSkipped);
    }

    /**
     * Cliente de este centro (con ficha o con citas aquí, sin borrar) con ese teléfono o correo. Los teléfonos guardados
     * antes sin formato se comparan ya con él («612345678» es el mismo que «+34 612 345 678»).
     */
    private Optional<User> findClientOfCenter(Long centerId, String country, String phone, String email) {
        String digits = digits(phone);
        List<User> clientsOfCenter = new ArrayList<>();
        clientCardRepository.findByCenterId(centerId).stream()
                .map(ClientCard::getClient)
                .filter(Objects::nonNull)
                .forEach(clientsOfCenter::add);
        appointmentRepository.findByCenterIdOrderByDateTimeDesc(centerId).stream()
                .map(Appointment::getClient)
                .filter(Objects::nonNull)
                .forEach(clientsOfCenter::add);
        return clientsOfCenter.stream()
                .filter(c -> !c.isDeleted())
                .filter(c -> (!digits.isEmpty() && c.getPhone() != null
                                && digits.equals(digits(PhoneNumbers.tryNormalize(country, c.getPhone()).orElse(c.getPhone()))))
                        || (email != null && email.equalsIgnoreCase(c.getEmail())))
                .findFirst();
    }

    private static String digits(String phone) {
        return phone == null ? "" : phone.replaceAll("[^0-9]", "");
    }

    /**
     * Se pueden corregir nombre, teléfono y correo de un cliente que creó el centro: sin cuenta propia (ni contraseña
     * ni Google), sin borrar y que no sea cliente de ningún otro centro. Los que tienen cuenta los cambian ellos.
     */
    @Transactional(readOnly = true)
    public boolean canEditContact(Long centerId, User client) {
        return client.getRole() == Role.CLIENT && !client.hasAccount() && client.getDeletedAt() == null
                && clientCardRepository.findByClientId(client.getId()).stream()
                        .allMatch(card -> card.getCenter().getId().equals(centerId))
                && !appointmentRepository.existsByClientIdAndCenterIdNot(client.getId(), centerId);
    }

    /**
     * Corrige nombre, teléfono y correo de un cliente creado por el centro ({@link #canEditContact}). Sin correo se le
     * deja uno inventado, como en el alta. Un correo que ya usa otra cuenta no se guarda (igual que en el alta) y se
     * avisa con {@code emailSkipped}; el resto de cambios sí.
     */
    public NewClient updateContact(Long centerId, Long clientId, NewClientForm form) {
        User client = requireClientOfCenter(centerId, clientId);
        if (!canEditContact(centerId, client)) {
            throw new BusinessRuleException("Este cliente tiene su propia cuenta en Cuquora: sus datos los cambia él desde su perfil.");
        }
        String name = FormText.collapseSpaces(FormText.trimToNull(form.name()));
        String phone = FormText.trimToNull(form.phone());
        if (name == null || phone == null) {
            throw new BusinessRuleException("El nombre y el teléfono son obligatorios.");
        }
        if (name.length() > MAX_NAME) {
            throw new BusinessRuleException("El nombre puede tener como mucho " + MAX_NAME + " caracteres.");
        }
        if (phone.length() > MAX_PHONE || digits(phone).length() < MIN_PHONE_DIGITS || !phone.matches("[0-9+()\\s.-]+")) {
            throw new BusinessRuleException("Escribe un teléfono válido (solo números, espacios y el prefijo con +).");
        }
        String email = FormText.trimToNull(form.email());
        boolean emailSkipped = false;
        if (email == null) {
            if (client.hasRealEmail() || !digits(client.getEmail()).equals(digits(phone))) {
                client.setEmail(placeholderEmail(phone));
            }
        } else if (!email.equalsIgnoreCase(client.getEmail())) {
            email = Emails.normalize(email);
            if (!Emails.isValid(email) || email.toLowerCase(Locale.ROOT).endsWith(User.PLACEHOLDER_EMAIL_DOMAIN)) {
                throw new BusinessRuleException("El correo no es válido.");
            }
            emailSkipped = userRepository.findByEmailIgnoreCase(email).isPresent();
            if (!emailSkipped) {
                client.setEmail(email);
            }
        }
        client.setName(name);
        client.setPhone(phone);
        userRepository.save(client);
        return new NewClient(client.getId(), emailSkipped);
    }

    /** Resultado del alta: {@code emailSkipped} si el correo no se pudo guardar por estar ya en uso. */
    public record NewClient(Long clientId, boolean emailSkipped) {
    }

    private String placeholderEmail(String phone) {
        String candidate = "cliente_" + phone.replaceAll("[^0-9]", "") + User.PLACEHOLDER_EMAIL_DOMAIN;
        return userRepository.findByEmailIgnoreCase(candidate).isPresent()
                ? "cliente_" + System.currentTimeMillis() + User.PLACEHOLDER_EMAIL_DOMAIN
                : candidate;
    }

    /** Primer campo de texto largo de la plantilla del centro (o el campo de observaciones por defecto). */
    private String notesFieldId(Long centerId) {
        return templateService.getFields(centerId).stream()
                .filter(field -> "textarea".equalsIgnoreCase(field.getType()))
                .map(ClientCardFieldDTO::getId)
                .findFirst()
                .orElse(DEFAULT_NOTES_FIELD);
    }

    /** La ficha del cliente en el centro; si no tiene, se crea (solo al guardar algo: alta del cliente o «Guardar»). */
    private ClientCard getOrCreateCard(Long centerId, User client) {
        return clientCardRepository.findByCenterIdAndClientId(centerId, client.getId())
                .orElseGet(() -> {
                    ClientCard card = blankCard(center(centerId), client);
                    card.setUpdatedAt(LocalDateTime.now(clock));
                    return clientCardRepository.save(card);
                });
    }

    /** Ficha vacía sin guardar ni fecha de edición (la vista enseña «Ficha nueva sin guardar»). */
    private static ClientCard blankCard(Center center, User client) {
        return ClientCard.builder()
                .center(center)
                .client(client)
                .guestName(client.getName())
                .guestPhone(client.getPhone())
                .dataJson("{}")
                .build();
    }

    private Center center(Long centerId) {
        return centerRepository.findById(centerId)
                .orElseThrow(() -> new ResourceNotFoundException("Centro no encontrado."));
    }

    private static ClientSummaryDTO summary(User client, ClientCard card, boolean filled, int total, LocalDateTime last) {
        return ClientSummaryDTO.builder()
                .id(client.getId())
                .name(client.getName())
                .phone(client.getPhone() != null ? client.getPhone() : "")
                // Sin correo se guarda uno interno inventado (cliente_…@cbelleza.local): no se enseña ni se busca por él
                .email(client.hasRealEmail() ? client.getEmail() : "")
                .totalAppointments(total)
                .lastAppointmentDate(last)
                .hasFilledCard(filled)
                .registered(client.hasAccount())
                .cardUpdatedAt(card != null ? card.getUpdatedAt() : null)
                .cardUpdatedByName(card != null && card.getUpdatedBy() != null ? card.getUpdatedBy().getName() : null)
                .build();
    }

    private static Predicate<ClientSummaryDTO> matches(String query) {
        if (FormText.isBlank(query)) {
            return c -> true;
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        return c -> c.getName().toLowerCase(Locale.ROOT).contains(q)
                || c.getPhone().toLowerCase(Locale.ROOT).contains(q)
                || c.getEmail().toLowerCase(Locale.ROOT).contains(q);
    }

    /** Todo lo que muestra la ficha de un cliente. */
    public record ClientCardView(User client, ClientCard card, List<ClientCardFieldDTO> fields, Map<String, String> data) {
    }
}
