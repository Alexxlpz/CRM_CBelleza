package com.alexxlpz.crm_cbelleza.dto;

import java.util.List;

/**
 * Una página de un listado que ya está en memoria (reseñas, cartera de clientes): con muchas filas la pantalla medía
 * metros en el móvil. {@code page} empieza en 1; una página fuera de rango se lleva a la primera o a la última.
 */
public record PageOf<T>(List<T> items, int page, int totalPages, int totalItems, int size) {

    public static <T> PageOf<T> of(List<T> all, Integer requestedPage, int size) {
        int totalPages = Math.max(1, (all.size() + size - 1) / size);
        int page = requestedPage == null ? 1 : Math.clamp(requestedPage, 1, totalPages);
        int from = (page - 1) * size;
        return new PageOf<>(List.copyOf(all.subList(from, Math.min(all.size(), from + size))), page, totalPages, all.size(), size);
    }

    public boolean hasPrevious() {
        return page > 1;
    }

    public boolean hasNext() {
        return page < totalPages;
    }

    /** Posición (desde 1) de la primera fila de la página: «21-40 de 64». */
    public int first() {
        return totalItems == 0 ? 0 : (page - 1) * size + 1;
    }

    public int last() {
        return Math.min(totalItems, page * size);
    }
}
