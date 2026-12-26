package com.alexxlpz.crm_cbelleza.entities;

import com.alexxlpz.crm_cbelleza.booking.CenterTimeZones;
import com.alexxlpz.crm_cbelleza.forms.SocialLinks;
import jakarta.persistence.*;
import lombok.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Entity
@Table(name = "centers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Center {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    private String address;
    private String phone;
    private String email;

    private Double latitude;
    private Double longitude;

    /** Zona horaria IANA del centro (ver {@link CenterTimeZones}); las citas se guardan en hora local del centro. */
    @Column(name = "time_zone", nullable = false, length = 64)
    @Builder.Default
    private String timeZone = CenterTimeZones.DEFAULT;

    /** Cabinas o puestos: cuántas citas puede atender el centro a la vez (si hay trabajadores libres). */
    @Column(nullable = false)
    @Builder.Default
    private Integer cabins = 1;

    /** Fidelización: cómo se suman puntos (ver {@link LoyaltyMode}). */
    @Enumerated(EnumType.STRING)
    @Column(name = "loyalty_mode", nullable = false, length = 16)
    @Builder.Default
    private LoyaltyMode loyaltyMode = LoyaltyMode.OFF;

    /** Puntos por euro o por tratamiento/unidad de producto, según el modo. */
    @Column(name = "loyalty_points_per_unit", nullable = false)
    @Builder.Default
    private Integer loyaltyPointsPerUnit = 1;

    /** Puntos necesarios para canjear la recompensa. */
    @Column(name = "loyalty_reward_points", nullable = false)
    @Builder.Default
    private Integer loyaltyRewardPoints = 100;

    @Column(name = "loyalty_reward_text", length = 200)
    private String loyaltyRewardText;

    /** Desde cuándo suma puntos: las citas anteriores no cuentan. */
    @Column(name = "loyalty_since")
    private LocalDateTime loyaltySince;

    /** Las citas que piden los clientes quedan confirmadas al momento, sin que nadie del centro las apruebe. */
    @Column(name = "auto_accept_bookings", nullable = false)
    @Builder.Default
    private boolean autoAcceptBookings = false;

    /** Hasta cuántas horas antes de la cita puede el cliente cambiarla de hora desde «Mis citas»; 0 = no puede. */
    @Column(name = "client_reschedule_hours", nullable = false)
    @Builder.Default
    private int clientRescheduleHours = 24;

    /**
     * Hasta cuántas horas antes de una cita confirmada puede el cliente anularla desde la web («Mis citas» o «No puedo
     * ir» del recordatorio); después tiene que llamar al centro. 0 = hasta que empieza.
     */
    @Column(name = "client_cancel_hours", nullable = false)
    @Builder.Default
    private int clientCancelHours = 0;

    /**
     * Horas que tiene el centro para contestar una solicitud desde que se pide (nunca más tarde de 2 h antes de la cita,
     * ver {@code BookingService.responseDeadline}); después se rechaza sola y se avisa a la clienta.
     */
    @Column(name = "request_response_hours", nullable = false)
    @Builder.Default
    private int requestResponseHours = 12;

    /**
     * Si el plazo para contestar sale de lo que tarda de verdad el equipo (ResponseTimeService, por defecto) o de
     * {@link #requestResponseHours}, elegido a mano.
     */
    @Column(name = "request_response_auto", nullable = false)
    @Builder.Default
    private boolean requestResponseAuto = true;

    /**
     * Antelación mínima, en horas, para pedir o cambiar una cita desde la web; 0 = sin mínimo. El equipo no la tiene en
     * la agenda. Los centros dados de alta desde V48 nacen con 2 (CenterRegistrationService).
     */
    @Column(name = "min_notice_hours", nullable = false)
    @Builder.Default
    private int minNoticeHours = 0;

    /** Normas del centro para las clientas (avisar si no puede venir, llegar antes...); nulo = sin normas. */
    @Column(name = "booking_rules", length = 1000)
    private String bookingRules;

    /** «Primeros pasos» (V40): el dueño copió el enlace de reservar con el centro ya publicado. */
    @Column(name = "link_shared_at")
    private LocalDateTime linkSharedAt;

    /** «Primeros pasos»: el dueño dijo que no tiene equipo, así que «Invita a tu equipo» cuenta como hecho. */
    @Column(name = "works_alone", nullable = false)
    @Builder.Default
    private boolean worksAlone = false;

    /** Primera cita que pidió una clienta desde la web (la reserva de prueba o una de verdad); nula = ninguna. */
    @Column(name = "first_client_booking_at")
    private LocalDateTime firstClientBookingAt;

    /** La tarjeta «Primeros pasos» terminó o el dueño la ocultó: no vuelve aunque después falte algún paso. */
    @Column(name = "first_steps_done_at")
    private LocalDateTime firstStepsDoneAt;

    /**
     * Dueño del centro: el trabajador que lo dio de alta. Es el único que cambia los datos, el horario, la foto,
     * la carta, la tarjeta de puntos y las reservas automáticas (ver {@code CenterAccess}).
     */
    @Column(name = "owner_id")
    private Long ownerId;

    /** Sale en el buscador y admite reservas. Los centros dados de alta en /alta-centro esperan a la revisión. */
    @Column(nullable = false)
    @Builder.Default
    private boolean published = true;

    /** CIF o NIF que se revisa antes de publicar el centro. */
    @Column(name = "tax_id", length = 20)
    private String taxId;

    /**
     * Marca de alta pendiente de revisar en el portal del creador: un valor al azar que no se envía a nadie (hasta el
     * 17 dic 2026 era la huella del enlace «Publicar centro» del correo a administración). Nula una vez publicado.
     */
    @Column(name = "approval_token_hash", unique = true, length = 64)
    private String approvalTokenHash;

    /** Cuándo se pidió la revisión (la fecha del alta); ya no caduca. Nula en las altas más antiguas. */
    @Column(name = "approval_requested_at")
    private LocalDateTime approvalRequestedAt;

    /** Enlace corto ({@code /c/<slug>}): se fija una vez y no cambia al renombrar el centro (ver CenterService.shortSlugs). */
    @Column(unique = true, length = 120)
    private String slug;

    @Column(name = "registered_at")
    private LocalDateTime registeredAt;

    /** Cuándo se subió la foto de presentación (nula = sin foto); versiona la URL de la imagen. */
    @Column(name = "photo_updated_at")
    private LocalDateTime photoUpdatedAt;

    /** Redes sociales (V35): usuario de Instagram y TikTok, página de Facebook y web propia. Ver {@link SocialLinks}. */
    @Column(length = 30)
    private String instagram;

    @Column(length = 24)
    private String tiktok;

    @Column(length = 80)
    private String facebook;

    @Column(length = SocialLinks.MAX_WEBSITE)
    private String website;

    /**
     * Contrato de encargo del tratamiento (V36, art. 28 RGPD) que aceptó el centro: versión ({@code DataProcessing.VERSION}),
     * cuándo y el correo de quien lo aceptó. Nulo = aún no lo ha aceptado (centros de antes de la V36).
     */
    @Column(name = "dpa_version", length = 20)
    private String dpaVersion;

    @Column(name = "dpa_accepted_at")
    private LocalDateTime dpaAcceptedAt;

    @Column(name = "dpa_accepted_by")
    private String dpaAcceptedBy;

    /** ¿Ha aceptado la versión vigente del contrato de encargo? */
    public boolean hasAcceptedCurrentDpa() {
        return DataProcessing.VERSION.equals(dpaVersion);
    }

    /** Un botón de red social de la ficha: la clave (para el icono), el nombre y el enlace. */
    public record SocialLink(String network, String label, String url) {
    }

    /** Las redes que tiene el centro, en este orden, con su enlace ya montado (vacía si no tiene ninguna). */
    public List<SocialLink> getSocialLinks() {
        List<SocialLink> links = new ArrayList<>();
        if (instagram != null) links.add(new SocialLink("instagram", "Instagram", SocialLinks.instagramUrl(instagram)));
        if (tiktok != null) links.add(new SocialLink("tiktok", "TikTok", SocialLinks.tiktokUrl(tiktok)));
        if (facebook != null) links.add(new SocialLink("facebook", "Facebook", SocialLinks.facebookUrl(facebook)));
        if (website != null) links.add(new SocialLink("website", "Web", website));
        return links;
    }

    /** Dirección de la foto de presentación, o nula si el centro no tiene. */
    public String getPhotoUrl() {
        return photoUpdatedAt == null ? null
                : "/centers/" + id + "/photo?v=" + photoUpdatedAt.toEpochSecond(ZoneOffset.UTC);
    }

    /** Iniciales del nombre (como mucho dos) para el hueco de la foto cuando el centro no tiene. */
    public String getInitials() {
        if (name == null) {
            return "";
        }
        StringBuilder initials = new StringBuilder();
        for (String word : name.trim().split("[\\s\\-]+")) {
            if (!word.isEmpty() && Character.isLetterOrDigit(word.codePointAt(0)) && initials.length() < 2) {
                initials.appendCodePoint(Character.toUpperCase(word.codePointAt(0)));
            }
        }
        return initials.toString();
    }

    public boolean isOwnedBy(Long userId) {
        return ownerId != null && ownerId.equals(userId);
    }

    public boolean isLoyaltyEnabled() {
        return loyaltyMode != null && loyaltyMode != LoyaltyMode.OFF;
    }

    /**
     * Enlace «Cómo llegar» de Google Maps (ruta hasta el centro desde donde esté la persona). Funciona en cualquier
     * dispositivo: abre la app de Google Maps si la tiene o la web. Nulo si el centro no tiene coordenadas ni dirección.
     */
    public String getDirectionsUrl() {
        String destination = directionsDestination();
        return destination == null ? null : "https://www.google.com/maps/dir/?api=1&destination=" + destination;
    }

    /** El mismo destino en Apple Maps, para iPhone, iPad y Mac. Nulo si el centro no tiene coordenadas ni dirección. */
    public String getAppleMapsUrl() {
        String destination = directionsDestination();
        return destination == null ? null : "https://maps.apple.com/?daddr=" + destination;
    }

    /** Coordenadas si las hay (son exactas: se eligen en el mapa al dar de alta el centro); si no, la dirección escrita. */
    private String directionsDestination() {
        if (latitude != null && longitude != null && Double.isFinite(latitude) && Double.isFinite(longitude)) {
            return String.format(Locale.ROOT, "%.6f,%.6f", latitude, longitude);
        }
        if (address != null && !address.isBlank()) {
            return URLEncoder.encode(address.trim(), StandardCharsets.UTF_8);
        }
        return null;
    }
}
