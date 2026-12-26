package com.alexxlpz.crm_cbelleza.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ClientCardJson#SURELY_FILLED}: la campana deja que la base de datos descarte con ella las fichas rellenas sin
 * leerlas, así que no puede cumplirla nunca una ficha sin nada escrito.
 */
class ClientCardJsonTest {

    private final ClientCardJson json = new ClientCardJson(new ObjectMapper());
    private final Pattern surelyFilled = Pattern.compile(ClientCardJson.SURELY_FILLED);

    @Test
    void onlyCardsWithSomethingWrittenMatch() {
        List<Map<String, String>> cards = List.of(
                Map.of(),
                Map.of("f1", ""),
                Map.of("f1", "   ", "f2", "\n\t"),
                Map.of("f1", "\u2003"),
                Map.of("f1", "Piel grasa"),
                Map.of("f1", "7 sesiones"),
                Map.of("f1", "Ácido hialurónico"),
                Map.of("f1", "¿Embarazo? No"),
                Map.of("f1", "-"),
                // Comillas y dos puntos dentro de los textos (también en el nombre del campo)
                ordered("a\":\"", "", "b", "x\":\"y"),
                ordered("c\":", "\":\"z", "d", " "),
                ordered("e", "\\", "f", "\":"));
        for (Map<String, String> card : cards) {
            String written = json.write(card);
            if (surelyFilled.matcher(written).find()) {
                assertTrue(json.hasAnyValue(written), written);
            }
            // Las más cortas que MIN_FILLED_LENGTH no se leen: tienen que estar vacías
            assertTrue(written.length() >= ClientCardJson.MIN_FILLED_LENGTH || !json.hasAnyValue(written), written);
        }
    }

    @Test
    void theUsualCardsAreDecidedWithoutReadingThem() {
        assertTrue(surelyFilled.matcher(json.write(Map.of("alergias", "Látex", "notas", "Piel sensible"))).find());
        assertTrue(surelyFilled.matcher(json.write(Map.of("f1", "3"))).find());
        // Las que empiezan por tilde o signo se leen (siguen contando como rellenas)
        String accented = json.write(Map.of("f1", "Ácido"));
        assertFalse(surelyFilled.matcher(accented).find());
        assertTrue(json.hasAnyValue(accented));
        assertFalse(surelyFilled.matcher("{}").find());
    }

    private static Map<String, String> ordered(String... keysAndValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }
}
