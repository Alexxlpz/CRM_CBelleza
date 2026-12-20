package com.alexxlpz.crm_cbelleza;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ningún texto de la interfaz por debajo de 12 px (revisión de diseño del 20 dic 2026). Lee las hojas de estilo y
 * falla si una regla pone {@code font-size} en px o rem por debajo del mínimo. Única excepción: el número del
 * contador de la campana ({@code .bell-badge}), solo cifras dentro de un círculo, que puede bajar a 11 px.
 * Fuera: el cartel para imprimir (poster.css, su vista previa se escala), el portal del creador (admin-portal.css)
 * y los bloques {@code @media print}.
 */
class StyleRulesTests {

    private static final Path CSS = Path.of("src/main/resources/static/css");
    private static final Set<String> SKIPPED = Set.of("poster.css", "admin-portal.css");
    private static final double MIN_PX = 12;
    private static final double BELL_BADGE_MIN_PX = 11;
    private static final double ROOT_PX = 16;
    private static final Pattern COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");
    private static final Pattern FONT_SIZE = Pattern.compile(
            "font-size\\s*:\\s*([0-9]*\\.?[0-9]+)(px|rem)\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void noTextBelowTwelvePixels() throws IOException {
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.list(CSS)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".css"))
                    .filter(f -> !SKIPPED.contains(f.getFileName().toString())).sorted().toList()) {
                // Comentarios fuera, dejando sus saltos de línea para que el número de línea del aviso sea el del fichero
                String css = COMMENT.matcher(Files.readString(file, StandardCharsets.UTF_8))
                        .replaceAll(r -> r.group().replaceAll("[^\\n]", ""));
                checkFile(file.getFileName().toString(), css, problems);
            }
        }
        assertTrue(problems.isEmpty(), "Letra por debajo de 12 px (usa var(--fs-xs)):\n" + String.join("\n", problems));
    }

    /** Recorre las llaves para saber, en cada declaración, su selector y si está dentro de un @media print. */
    private static void checkFile(String name, String css, List<String> problems) {
        Deque<String> selectors = new ArrayDeque<>();
        int start = 0;
        for (int i = 0; i < css.length(); i++) {
            char c = css.charAt(i);
            if (c == '{') {
                selectors.push(css.substring(start, i).trim());
                start = i + 1;
            } else if (c == '}' || c == ';') {
                String declaration = css.substring(start, i);
                Matcher m = FONT_SIZE.matcher(declaration);
                if (m.find() && !selectors.isEmpty()) {
                    double px = Double.parseDouble(m.group(1)) * ("rem".equalsIgnoreCase(m.group(2)) ? ROOT_PX : 1);
                    String selector = selectors.peek();
                    boolean print = selectors.stream().anyMatch(s -> s.startsWith("@media") && s.contains("print"));
                    double min = selector.contains(".bell-badge") ? BELL_BADGE_MIN_PX : MIN_PX;
                    if (!print && px < min) {
                        int line = css.substring(0, i).split("\n", -1).length;
                        problems.add(name + ":" + line + " " + selector.replaceAll("\\s+", " ") + " -> " + m.group().trim());
                    }
                }
                if (c == '}' && !selectors.isEmpty()) {
                    selectors.pop();
                }
                start = i + 1;
            }
        }
    }
}
