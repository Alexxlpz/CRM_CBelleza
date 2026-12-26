package com.alexxlpz.crm_cbelleza.services;

import com.alexxlpz.crm_cbelleza.dto.ClientCardFieldDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lectura/escritura del JSON en el que se guardan las plantillas y los datos de las fichas. */
@Component
public class ClientCardJson {

    /**
     * Expresión regular que solo cumple el JSON de una ficha que seguro tiene algún campo escrito ({@link #hasAnyValue}),
     * para que la base de datos descarte esas fichas sin enviar su contenido (campana del equipo). Busca {@code ":"}
     * seguido de una letra o cifra ASCII: en el JSON que escribe {@link #write} (un objeto de textos, sin espacios),
     * dentro de un texto las comillas van escapadas ({@code \"}), así que eso solo puede ser el principio de un valor, y
     * un valor que empieza por una letra o cifra no está en blanco. Lo contrario no vale: una ficha que no la cumple puede
     * tener algo escrito (un valor que empieza por «¿» o «Á») y hay que leerla.
     */
    public static final String SURELY_FILLED = "\":\"[A-Za-z0-9]";
    /** Lo más corto que puede ser el JSON de una ficha con algo escrito: {@code {"":"x"}}. */
    public static final int MIN_FILLED_LENGTH = 8;

    private static final TypeReference<List<ClientCardFieldDTO>> FIELDS = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> DATA = new TypeReference<>() {};

    private final ObjectMapper objectMapper;

    public ClientCardJson(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public List<ClientCardFieldDTO> readFields(String json) {
        try {
            return objectMapper.readValue(json, FIELDS);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return List.of();
        }
    }

    public Map<String, String> readData(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return new LinkedHashMap<>(objectMapper.readValue(json, DATA));
        } catch (JsonProcessingException e) {
            return new LinkedHashMap<>();
        }
    }

    public String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar la ficha", e);
        }
    }

    /** true si la ficha tiene al menos un valor rellenado. */
    public boolean hasAnyValue(String json) {
        Collection<String> values = readData(json).values();
        return values.stream().anyMatch(v -> v != null && !v.isBlank());
    }
}
