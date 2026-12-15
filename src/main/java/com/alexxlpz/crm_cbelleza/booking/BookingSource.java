package com.alexxlpz.crm_cbelleza.booking;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Por dónde llegó la clienta que pidió la cita desde la web. Se sabe por la etiqueta del enlace ({@code ?desde=instagram}:
 * los enlaces de Ajustes, el cartel QR, el buscador de Cuquora y «Volver a reservar») o, si no la lleva, por la web de
 * la que viene. {@link #DIRECT} cuando no hay pista. Las citas que crea el centro no tienen origen (null).
 */
public enum BookingSource {

    INSTAGRAM("instagram", "Instagram", "lucide-instagram"),
    GOOGLE("google", "Google y Google Maps", "lucide-map-pin"),
    WHATSAPP("whatsapp", "WhatsApp", "lucide-message-circle"),
    FACEBOOK("facebook", "Facebook", "lucide-facebook"),
    TIKTOK("tiktok", "TikTok", "lucide-music-2"),
    QR("qr", "Cartel QR", "lucide-qr-code"),
    CUQUORA("cuquora", "Buscador de Cuquora", "lucide-search"),
    REPEAT("repetir", "Repiten desde «Mis citas»", "lucide-rotate-ccw"),
    DIRECT(null, "Enlace directo", "lucide-link-2");

    private static final Pattern GOOGLE_HOST = Pattern.compile("(.+\\.)?google\\.(com?\\.)?[a-z]{2,3}");

    private final String code;
    private final String label;
    private final String icon;

    BookingSource(String code, String label, String icon) {
        this.code = code;
        this.label = label;
        this.icon = icon;
    }

    /** Valor de {@code ?desde=}; null para {@link #DIRECT}, que no tiene etiqueta. */
    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String icon() {
        return icon;
    }

    /** La etiqueta del enlace; vacío si no hay o no es una de las nuestras (no se apunta ni se repite en la página). */
    public static Optional<BookingSource> fromParam(String value) {
        if (value == null || value.isBlank() || value.length() > 20) {
            return Optional.empty();
        }
        String wanted = value.trim().toLowerCase(Locale.ROOT);
        for (BookingSource source : values()) {
            if (wanted.equals(source.code)) {
                return Optional.of(source);
            }
        }
        return Optional.empty();
    }

    /**
     * La web (o la aplicación de Android, {@code android-app://com.instagram.android}) de la que viene la visita, por la
     * cabecera Referer. Muchas aplicaciones no la mandan: por eso los enlaces de Ajustes llevan etiqueta.
     */
    public static Optional<BookingSource> fromReferer(String referer) {
        if (referer == null || referer.isBlank()) {
            return Optional.empty();
        }
        String host;
        try {
            host = URI.create(referer.trim()).getHost();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (host == null) {
            return Optional.empty();
        }
        host = host.toLowerCase(Locale.ROOT);
        if (is(host, "instagram.com") || host.equals("com.instagram.android")) {
            return Optional.of(INSTAGRAM);
        }
        if (is(host, "facebook.com") || is(host, "fb.com") || is(host, "messenger.com") || host.startsWith("com.facebook.")) {
            return Optional.of(FACEBOOK);
        }
        if (is(host, "whatsapp.com") || is(host, "wa.me") || host.equals("com.whatsapp")) {
            return Optional.of(WHATSAPP);
        }
        if (is(host, "tiktok.com") || host.equals("com.zhiliaoapp.musically")) {
            return Optional.of(TIKTOK);
        }
        if (GOOGLE_HOST.matcher(host).matches() || host.startsWith("com.google.android.")) {
            return Optional.of(GOOGLE);
        }
        return Optional.empty();
    }

    /** El dominio o uno de sus subdominios (l.instagram.com), pero no otro que acabe igual (notinstagram.com). */
    private static boolean is(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }
}
