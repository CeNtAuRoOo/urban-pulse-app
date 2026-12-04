package es.grupo18.urbanpulse.attachment.service;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;

import es.grupo18.urbanpulse.attachment.model.ContentType;
import es.grupo18.urbanpulse.shared.error.ApiException;

/** Fotografía decodificada y recodificada antes de entrar en la transacción SQL. */
record PreparedPhoto(String filename, ContentType type, byte[] bytes) {
    /** Valida el archivo y la descripción con los límites comunes a ambos recursos. */
    static PreparedPhoto prepare(ImageSanitizer imageSanitizer, MultipartFile file, String description) {
        if (file == null)
            throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_ATTACHMENT", "Debe proporcionar una fotografía.");
        if (file.getSize() > ImageSanitizer.MAX_BYTES)
            throw ImageSanitizer.tooLarge();
        if (description != null && (description.codePointCount(0, description.length()) > 300
                || description.codePoints().anyMatch(c -> c == 0 || Character.getType(c) == Character.SURROGATE))) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_ATTACHMENT_DESCRIPTION",
                    "La descripción debe contener como máximo 300 caracteres válidos.");
        }
        byte[] original;
        try (var input = file.getInputStream()) {
            original = input.readNBytes(ImageSanitizer.MAX_BYTES + 1);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ATTACHMENT_READ_ERROR", "No se pudo leer la fotografía.");
        }
        if (original.length > ImageSanitizer.MAX_BYTES)
            throw ImageSanitizer.tooLarge();
        ContentType type = imageSanitizer.detectContentType(original);
        byte[] sanitized = imageSanitizer.sanitize(original, type);
        String filename = sanitizeFilename(file.getOriginalFilename());
        return new PreparedPhoto(filename, type, sanitized);
    }

    /**
     * Descarta rutas, controles, separadores de línea y caracteres de formato; limita por puntos Unicode.
     *
     * @param name nombre no confiable, nunca usado como clave ni ruta
     * @return nombre seguro de 1 a 128 caracteres, preservando extensión fotográfica si existe
     */
    static String sanitizeFilename(String name) {
        if (name == null)
            return "attachment";
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        StringBuilder safe = new StringBuilder();
        name.codePoints()
                .filter(c -> !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT
                        && Character.getType(c) != Character.SURROGATE && c != 0x2028 && c != 0x2029 && c != '"'
                        && c != ':' && c != ';')
                .forEach(safe::appendCodePoint);
        String result = safe.toString().strip();
        if (result.isBlank() || result.equals(".") || result.equals(".."))
            return "attachment";
        if (result.codePointCount(0, result.length()) > 128) {
            int dot = result.lastIndexOf('.');
            String extension = dot >= 0 ? result.substring(dot) : "";
            if (!extension.matches("(?i)\\.(jpe?g|png)"))
                extension = "";
            result = result.substring(0, result.offsetByCodePoints(0, 128 - extension.length())) + extension;
        }
        return result;
    }
}
