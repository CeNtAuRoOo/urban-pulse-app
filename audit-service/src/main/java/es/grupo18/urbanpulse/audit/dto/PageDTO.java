package es.grupo18.urbanpulse.audit.dto;

import java.util.List;
import es.grupo18.urbanpulse.audit.exception.ApiException;

public record PageDTO<T>(List<T> data, Metadata pagination) {
    public record Metadata(int page, int pageSize, long totalItems, long totalPages) { }
    public static void validate(int page, int size) {
        if (page < 1 || size < 1 || size > 100 || ((long) page - 1) * size > Integer.MAX_VALUE)
            throw ApiException.badRequest();
    }
    public static <T> PageDTO<T> of(List<T> data, int page, int size, long total) {
        return new PageDTO<>(data, new Metadata(page, size, total, (total + size - 1) / size));
    }
}
