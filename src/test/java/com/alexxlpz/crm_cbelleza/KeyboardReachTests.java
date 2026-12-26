package com.alexxlpz.crm_cbelleza;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Todo botón, enlace o campo se tiene que alcanzar con el tabulador (WCAG 2.1.1): un {@code tabindex="-1"} en uno
 * de ellos lo deja fuera para quien no usa ratón («¿Olvidaste tu contraseña?», el ojo de la contraseña, «Cancelar»
 * de los modales…). Mira las plantillas y el HTML que escriben los .js.
 * <p>
 * Excepciones: las pestañas ({@code role="tab"}: solo la elegida entra en el orden, las demás se recorren con las
 * flechas) y el campo trampa contra bots ({@code name="website"}), que una persona no debe rellenar. Los títulos y
 * avisos que reciben el foco por programa no son controles y no se miran.
 */
class KeyboardReachTests {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final Path SCRIPTS = Path.of("src/main/resources/static/js");
    private static final Pattern CONTROL = Pattern.compile(
            "<(button|a|summary|input|select|textarea)\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern OUT_OF_TAB_ORDER = Pattern.compile("tabindex=\"-1\"", Pattern.CASE_INSENSITIVE);

    @Test
    void controlsStayInTheTabOrder() throws IOException {
        List<String> problems = new ArrayList<>();
        scan(TEMPLATES, ".html", problems);
        scan(SCRIPTS, ".js", problems);
        assertTrue(problems.isEmpty(), "Controles fuera del tabulador:\n" + String.join("\n", problems));
    }

    private static void scan(Path root, String extension, List<String> problems) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(extension)).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                Matcher control = CONTROL.matcher(source);
                while (control.find()) {
                    String tag = control.group();
                    if (OUT_OF_TAB_ORDER.matcher(tag).find()
                            && !tag.contains("role=\"tab\"") && !tag.contains("name=\"website\"")) {
                        int line = source.substring(0, control.start()).split("\n", -1).length;
                        problems.add(root.relativize(file) + ":" + line + "  " + tag.replaceAll("\\s+", " "));
                    }
                }
            }
        }
    }
}
