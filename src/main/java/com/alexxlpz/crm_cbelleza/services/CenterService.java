package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.booking.CenterClock;
import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.entities.Appointment;
import com.alexxlpz.crm_cbelleza.entities.AppointmentStatus;
import com.alexxlpz.crm_cbelleza.entities.Center;
import com.alexxlpz.crm_cbelleza.entities.DataProcessing;
import com.alexxlpz.crm_cbelleza.exceptions.BusinessRuleException;
import com.alexxlpz.crm_cbelleza.exceptions.FieldException;
import com.alexxlpz.crm_cbelleza.exceptions.ResourceNotFoundException;
import com.alexxlpz.crm_cbelleza.forms.CenterForm;
import com.alexxlpz.crm_cbelleza.forms.CenterSocialForm;
import com.alexxlpz.crm_cbelleza.forms.Emails;
import com.alexxlpz.crm_cbelleza.forms.SocialLinks;
import com.alexxlpz.crm_cbelleza.forms.FormText;
import com.alexxlpz.crm_cbelleza.forms.PhoneNumbers;
import com.alexxlpz.crm_cbelleza.repositories.AppointmentRepository;
import com.alexxlpz.crm_cbelleza.repositories.CenterRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.text.Normalizer;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Datos de los centros. */
@Service
@Transactional
public class CenterService {

    /** Límite razonable de cabinas o puestos de un centro. */
    public static final int MAX_CABINS = 50;

    private final CenterRepository centerRepository;
    private final AppointmentRepository appointmentRepository;
    private final Clock clock;

    public CenterService(CenterRepository centerRepository, AppointmentRepository appointmentRepository, Clock clock) {
        this.centerRepository = centerRepository;
        this.appointmentRepository = appointmentRepository;
        this.clock = clock;
    }

    /**
     * El dueño acepta la versión vigente del contrato de encargo del tratamiento ({@link DataProcessing}): se guarda la
     * versión, cuándo y con qué correo. Los centros nuevos lo aceptan ya en el alta.
     */
    public void acceptDataProcessing(Long centerId, String acceptedBy) {
        Center center = getCenterById(centerId);
        center.setDpaVersion(DataProcessing.VERSION);
        center.setDpaAcceptedAt(LocalDateTime.now(clock));
        center.setDpaAcceptedBy(acceptedBy);
        centerRepository.save(center);
    }

    @Transactional(readOnly = true)
    public Center getCenterById(Long id) {
        return centerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("El centro solicitado no existe."));
    }

    /**
     * Enlace corto del centro para Instagram, Google Maps o WhatsApp: {@code /c/centro-historico}. Sale del nombre
     * (nunca del id) y se guarda en {@code centers.slug} en cuanto existe el centro: después no cambia aunque se renombre
     * el centro o se dé de alta otro con el mismo nombre, que recibe {@code /c/centro-historico-2}. Si se recalculase en
     * cada visita, renombrar un centro antiguo le quitaría el enlace a otro (S-03 del reporte de seguridad).
     */
    @Transactional(readOnly = true)
    public String shortSlug(Center center) {
        return center.getSlug() != null ? center.getSlug() : shortSlugs().get(center.getId());
    }

    /** Centro publicado por su nombre en la dirección (el de {@link #shortSlug}); 404 si no hay ninguno. */
    @Transactional(readOnly = true)
    public Center getPublishedBySlug(String slug) {
        return findPublishedBySlug(slug)
                .orElseThrow(() -> new ResourceNotFoundException("El centro solicitado no existe."));
    }

    /** El centro publicado de un enlace corto; vacío si no hay ninguno o aún no se ha publicado. */
    @Transactional(readOnly = true)
    public Optional<Center> findPublishedBySlug(String slug) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        String clean = slug.toLowerCase(Locale.ROOT);
        Optional<Center> stored = centerRepository.findBySlug(clean);
        if (stored.isPresent()) {
            return stored.filter(Center::isPublished);
        }
        // Centros que aún no tienen el enlace guardado (se guarda al arrancar la app, ver assignMissingSlugs)
        Map<Long, String> slugs = shortSlugs();
        return centerRepository.findAll().stream()
                .filter(center -> center.getSlug() == null && center.isPublished() && clean.equals(slugs.get(center.getId())))
                .findFirst();
    }

    /**
     * Enlace corto de cada centro, por id: el guardado o, si aún no tiene, el que le tocaría (el nombre limpio o con
     * -2, -3... si ya está cogido, por orden de alta).
     */
    @Transactional(readOnly = true)
    public Map<Long, String> shortSlugs() {
        List<Center> all = centerRepository.findAll();
        Map<Long, String> slugs = new HashMap<>();
        Set<String> taken = new HashSet<>();
        all.stream().filter(c -> c.getSlug() != null).forEach(c -> {
            slugs.put(c.getId(), c.getSlug());
            taken.add(c.getSlug());
        });
        all.stream()
                .filter(c -> c.getSlug() == null)
                .sorted(Comparator.comparing(Center::getId))
                .forEach(center -> {
                    String slug = freeSlug(center.getName(), taken);
                    taken.add(slug);
                    slugs.put(center.getId(), slug);
                });
        return slugs;
    }

    /** Guarda el enlace de un centro nuevo: su nombre o, si ya lo tiene otro (aunque sea sin publicar), con -2, -3... */
    public Center assignSlug(Center center) {
        if (center.getSlug() == null) {
            Map<Long, String> slugs = shortSlugs();
            slugs.remove(center.getId());
            Set<String> taken = new HashSet<>(slugs.values());
            center.setSlug(freeSlug(center.getName(), taken));
            centerRepository.save(center);
        }
        return center;
    }

    /** Guarda el enlace de los centros que no lo tienen (los anteriores a V26 y los datos de demostración). */
    public int assignMissingSlugs() {
        Map<Long, String> slugs = shortSlugs();
        List<Center> missing = centerRepository.findAll().stream().filter(c -> c.getSlug() == null).toList();
        missing.forEach(center -> center.setSlug(slugs.get(center.getId())));
        centerRepository.saveAll(missing);
        return missing.size();
    }

    private static String freeSlug(String name, Set<String> taken) {
        String base = slugOf(name);
        if (base.isEmpty()) {
            base = "centro";
        }
        if (base.length() > 100) {
            base = base.substring(0, 100).replaceAll("-+$", "");
        }
        String slug = base;
        for (int n = 2; taken.contains(slug); n++) {
            slug = base + "-" + n;
        }
        return slug;
    }

    /** Nombre en la dirección de los centros publicados, por orden de alta (para el sitemap). */
    @Transactional(readOnly = true)
    public List<String> publishedSlugs() {
        Map<Long, String> slugs = shortSlugs();
        return centerRepository.findAll().stream()
                .filter(Center::isPublished)
                .sorted(Comparator.comparing(Center::getId))
                .map(center -> slugs.get(center.getId()))
                .toList();
    }

    /** «Peluquería Ana & Co.» → «peluqueria-ana-co»: minúsculas, sin tildes y con guiones. */
    public static String slugOf(String name) {
        if (name == null) {
            return "";
        }
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    /** Centro visible para los clientes: uno pendiente de revisión responde como si no existiera. */
    @Transactional(readOnly = true)
    public Center getPublishedCenter(Long id) {
        Center center = getCenterById(id);
        if (!center.isPublished()) {
            throw new ResourceNotFoundException("El centro solicitado no existe.");
        }
        return center;
    }

    /** Activa o desactiva la confirmación automática de las citas que piden los clientes. */
    public Center setAutoAcceptBookings(Long centerId, boolean enabled) {
        Center center = getCenterById(centerId);
        center.setAutoAcceptBookings(enabled);
        return centerRepository.save(center);
    }

    /** Plazos que puede elegir el dueño para que el cliente cambie la hora él mismo (0 = no puede). */
    public static final List<Integer> CLIENT_RESCHEDULE_OPTIONS = List.of(0, 2, 12, 24, 48);

    /** Hasta cuántas horas antes de la cita puede el cliente cambiarla desde «Mis citas». */
    public Center setClientRescheduleHours(Long centerId, int hours) {
        if (!CLIENT_RESCHEDULE_OPTIONS.contains(hours)) {
            throw new BusinessRuleException("Elige uno de los plazos de la lista.");
        }
        Center center = getCenterById(centerId);
        center.setClientRescheduleHours(hours);
        return centerRepository.save(center);
    }

    /** Plazos que puede elegir el dueño para que el cliente anule él mismo una cita confirmada (0 = hasta que empiece). */
    public static final List<Integer> CLIENT_CANCEL_OPTIONS = List.of(0, 2, 12, 24, 48);

    /** Hasta cuántas horas antes de una cita confirmada puede el cliente anularla desde la web. */
    public Center setClientCancelHours(Long centerId, int hours) {
        if (!CLIENT_CANCEL_OPTIONS.contains(hours)) {
            throw new BusinessRuleException("Elige uno de los plazos de la lista.");
        }
        Center center = getCenterById(centerId);
        center.setClientCancelHours(hours);
        return centerRepository.save(center);
    }

    /** Plazos que puede elegir el dueño para contestar una solicitud antes de que se rechace sola. */
    public static final List<Integer> REQUEST_RESPONSE_OPTIONS = List.of(2, 6, 12, 24);

    /**
     * Cuántas horas tiene el equipo para contestar cada solicitud nueva (nunca más tarde de 2 h antes de la cita). Las
     * solicitudes que ya se habían pedido mantienen el plazo que se le dijo a la clienta.
     */
    public Center setRequestResponseHours(Long centerId, int hours) {
        if (!REQUEST_RESPONSE_OPTIONS.contains(hours)) {
            throw new BusinessRuleException("Elige uno de los plazos de la lista.");
        }
        Center center = getCenterById(centerId);
        center.setRequestResponseHours(hours);
        center.setRequestResponseAuto(false);
        return centerRepository.save(center);
    }

    /** El plazo para contestar lo calcula Cuquora con lo que tarda el equipo (ResponseTimeService). */
    public Center setRequestResponseAuto(Long centerId) {
        Center center = getCenterById(centerId);
        center.setRequestResponseAuto(true);
        return centerRepository.save(center);
    }

    /** Antelación mínima que puede elegir el dueño para las reservas desde la web (0 = sin mínimo). */
    public static final List<Integer> MIN_NOTICE_OPTIONS = List.of(0, 1, 2, 4, 12, 24, 48);

    /** Con cuántas horas de antelación como mínimo se puede pedir o cambiar una cita desde la web. */
    public Center setMinNoticeHours(Long centerId, int hours) {
        if (!MIN_NOTICE_OPTIONS.contains(hours)) {
            throw new BusinessRuleException("Elige una de las opciones de la lista.");
        }
        Center center = getCenterById(centerId);
        center.setMinNoticeHours(hours);
        return centerRepository.save(center);
    }

    /** Largo máximo de las normas del centro: unas 6-8 líneas, para que se lean antes de reservar (la columna admite 1000). */
    public static final int BOOKING_RULES_MAX_LENGTH = 500;

    /**
     * Normas del centro que lee la clienta en la ficha pública y antes de pedir cita. Se guardan tal cual, con sus
     * saltos de línea, pero sin espacios al final de cada línea ni más de una línea en blanco seguida. Vacío = sin normas.
     */
    public Center setBookingRules(Long centerId, String rules) {
        String text = rules == null ? "" : rules.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[ \t]+\n", "\n")
                .replaceAll("\n{3,}", "\n\n")
                .strip();
        if (text.length() > BOOKING_RULES_MAX_LENGTH) {
            throw new BusinessRuleException("Las normas pueden tener hasta " + BOOKING_RULES_MAX_LENGTH
                    + " caracteres. Ahora tienen " + text.length() + ": acórtalas un poco.");
        }
        Center center = getCenterById(centerId);
        center.setBookingRules(text.isEmpty() ? null : text);
        return centerRepository.save(center);
    }

    /** Redes sociales del centro: cada campo vacío quita esa red; si alguno no es válido no se guarda ninguno. */
    public Center updateSocialLinks(Long centerId, CenterSocialForm form) {
        Center center = getCenterById(centerId);
        String instagram = SocialLinks.instagram(form.instagram());
        String tiktok = SocialLinks.tiktok(form.tiktok());
        String facebook = SocialLinks.facebook(form.facebook());
        String website = SocialLinks.website(form.website());
        center.setInstagram(instagram);
        center.setTiktok(tiktok);
        center.setFacebook(facebook);
        center.setWebsite(website);
        return centerRepository.save(center);
    }

    /**
     * Actualiza los campos informados (nulos se quedan como están). Cada dato se comprueba como en el alta del centro;
     * si uno no vale se lanza {@link FieldException} con el campo, para marcarlo en el formulario, y no se guarda nada.
     */
    public Center updateCenter(Long centerId, CenterForm form) {
        Center center = getCenterById(centerId);
        if (form.name() != null) {
            // Solo espacios = vacío (collapseSpaces devuelve null): el mismo aviso que un nombre corto, no un error 500
            String name = FormText.collapseSpaces(form.name());
            if (name == null || name.length() < 2 || name.length() > CenterRegistrationService.MAX_CENTER_NAME) {
                throw new FieldException("name", "El nombre del centro tiene que tener entre 2 y "
                        + CenterRegistrationService.MAX_CENTER_NAME + " caracteres.");
            }
            center.setName(name);
        }
        if (form.address() != null) {
            String address = FormText.collapseSpaces(form.address());
            if (address == null || address.length() < 5) {
                throw new FieldException("address", "Escribe la dirección del centro: calle, número, código postal y ciudad.");
            }
            if (address.length() > CenterRegistrationService.MAX_ADDRESS) {
                throw new FieldException("address", "La dirección no puede pasar de " + CenterRegistrationService.MAX_ADDRESS + " caracteres.");
            }
            center.setAddress(address);
        }
        if (form.timeZone() != null) {
            if (!CenterTimeZones.isValid(form.timeZone())) {
                throw new FieldException("timeZone", "Elige una zona horaria de la lista.");
            }
            center.setTimeZone(form.timeZone());
        }
        if (form.phone() != null) {
            // Vacío lo quita; si no, con su prefijo y en grupos, como en el alta («+34 612 345 678»)
            try {
                center.setPhone(FormText.isBlank(form.phone()) ? null
                        : PhoneNumbers.normalize(PhoneNumbers.countryForTimeZone(center.getTimeZone()), form.phone()));
            } catch (BusinessRuleException e) {
                throw new FieldException("phone", e.getMessage());
            }
        }
        if (form.email() != null) {
            // Es adonde llegan los avisos de reservas: hace falta y tiene que ser un correo
            String email = Emails.normalize(form.email());
            if (email == null) {
                throw new FieldException("email", "Escribe el correo del centro: ahí te llegan los avisos de las reservas.");
            }
            if (!Emails.isValid(email)) {
                throw new FieldException("email", "Revisa el correo: tiene que ser como info@tucentro.com.");
            }
            center.setEmail(email);
        }
        if (form.latitude() != null || form.longitude() != null) {
            if (!CenterRegistrationService.validCoordinates(form.latitude(), form.longitude())) {
                throw new FieldException("location", "Marca en el mapa dónde está tu centro para que los clientes puedan encontrarlo.");
            }
            center.setLatitude(form.latitude());
            center.setLongitude(form.longitude());
        }
        if (form.cabins() != null) {
            if (form.cabins() < 1 || form.cabins() > MAX_CABINS) {
                throw new FieldException("cabins", "El número de cabinas tiene que estar entre 1 y " + MAX_CABINS + ".");
            }
            int current = center.getCabins() != null ? center.getCabins() : 1;
            if (form.cabins() < current) {
                ensureCabinsFit(center, form.cabins());
            }
            center.setCabins(form.cabins());
        }
        return centerRepository.save(center);
    }

    /**
     * Al bajar las cabinas, ninguna cita confirmada por venir puede quedarse sin sitio: si en algún momento hay más
     * citas a la vez que {@code cabins}, se avisa del primero para que mueva o anule alguna.
     */
    private void ensureCabinsFit(Center center, int cabins) {
        LocalDateTime now = CenterClock.now(clock, center);
        List<Appointment> upcoming = appointmentRepository.findByCenterIdAndStatusInAndDateTimeAfterOrderByDateTimeAsc(
                        center.getId(), List.of(AppointmentStatus.CONFIRMED), now.minusDays(1)).stream()
                .filter(app -> app.getEndDateTime().isAfter(now))
                .toList();
        // Recorre inicios (+1) y finales (-1) en orden; un final y un inicio a la misma hora no se solapan
        List<Map.Entry<LocalDateTime, Integer>> edges = new ArrayList<>();
        upcoming.forEach(app -> {
            edges.add(Map.entry(app.getDateTime(), 1));
            edges.add(Map.entry(app.getEndDateTime(), -1));
        });
        edges.sort(Map.Entry.<LocalDateTime, Integer>comparingByKey().thenComparing(Map.Entry.comparingByValue()));
        int atOnce = 0;
        for (Map.Entry<LocalDateTime, Integer> edge : edges) {
            atOnce += edge.getValue();
            if (atOnce > cabins) {
                LocalDateTime moment = edge.getKey();
                throw new FieldException("cabins", "El " + moment.format(BUSY_MOMENT) + " hay " + atOnce
                        + " citas confirmadas a la vez. Para dejar " + cabins + (cabins == 1 ? " cabina" : " cabinas")
                        + ", mueve o anula alguna antes.");
            }
        }
    }

    private static final DateTimeFormatter BUSY_MOMENT = DateTimeFormatter.ofPattern("d 'de' MMMM 'a las' HH:mm", Locale.forLanguageTag("es-ES"));
}
