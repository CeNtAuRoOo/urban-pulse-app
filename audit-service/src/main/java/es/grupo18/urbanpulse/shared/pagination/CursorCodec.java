package es.grupo18.urbanpulse.shared.pagination;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Continuaciones locales con AES-GCM. La consulta y el sujeto autorizado son datos asociados,
 * nunca se incluyen en el token. Cambiar de clave invalida los cursores pendientes.
 * Cada servicio conserva la responsabilidad de autorizar la lectura antes de abrir el cursor.
 */
public final class CursorCodec {
    private static final String VERSION = "1.";
    private static final int NONCE_BYTES = 12;
    private static final int TTL_SECONDS = 900;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final JsonMapper json;
    private final Supplier<RuntimeException> invalid;

    /**
     * Configura la protección del cursor y el rechazo uniforme de continuaciones inválidas.
     *
     * @param secret clave exclusiva de 32 bytes aleatorios en Base64
     * @param clock reloj usado para emitir y verificar el vencimiento
     * @param json codificación interna de posiciones y ámbito
     * @param invalid error uniforme de parámetros del servicio
     * @throws IllegalArgumentException si la clave no es válida
     */
    public CursorCodec(String secret, Clock clock, JsonMapper json, Supplier<RuntimeException> invalid) {
        this.clock = clock;
        this.json = json;
        this.invalid = invalid;
        try {
            byte[] raw = Base64.getDecoder().decode(secret);
            if (raw.length != 32) throw new IllegalArgumentException();
            key = new SecretKeySpec(raw, "AES");
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("La clave de cursores debe contener 32 bytes aleatorios en Base64.");
        }
    }

    /**
     * Vincula la continuación temporal a esta consulta ya autorizada.
     *
     * @param cursor continuación recibida o null para empezar
     * @param size número de filas solicitado, de 1 a 100
     * @param order recurso, ámbito y orden estable de ambas claves
     * @param subject cuenta autenticada
     * @param filters padre, filtros normalizados y revisión de asociación si procede
     * @return posición temporal con desempate UUID, verificada antes de consultar
     */
    public Window open(String cursor, int size, String order, UUID subject, Object... filters) {
        return new Window(cursor, size, order, subject, filters, false);
    }

    /**
     * Valida la posición numérica del catálogo de activos y su filtro de origen.
     *
     * @param cursor continuación recibida o null para empezar
     * @param size número de filas solicitado, de 1 a 500
     * @param subject cuenta autenticada
     * @param type categoría normalizada o null para todas
     * @return posición numérica para el catálogo general de activos
     */
    public Window catalog(String cursor, int size, UUID subject, String type) {
        return new Window(cursor, size, "urban-assets/id:asc", subject, new Object[] { type }, true);
    }

    private record Position(long expires, Instant at, UUID id, Long number) {
    }

    /** Posición, límite SQL y construcción de la respuesta en la misma consulta autorizada. */
    public final class Window {
        private final int size;
        private final byte[] binding;
        private final Position after;

        private Window(String cursor, int size, String order, UUID subject, Object[] filters, boolean numeric) {
            if (size < 1 || size > (numeric ? 500 : 100)) throw invalid.get();
            this.size = size;
            binding = json.writeValueAsBytes(new Object[] { VERSION, order, subject, size, filters });
            after = cursor == null ? null : decode(cursor, binding);
            if (after != null && (numeric ? after.number() == null : after.at() == null || after.id() == null)) {
                throw invalid.get();
            }
        }

        /** {@return máximo a solicitar a la base, incluida la fila que prueba la continuación} */
        public int limit() {
            return size + 1;
        }

        /** {@return instante almacenado de la última fila entregada o null al inicio} */
        public Instant at() {
            return after == null ? null : after.at();
        }

        /** {@return UUID de desempate o null al inicio} */
        public UUID id() {
            return after == null ? null : after.id();
        }

        /** {@return identificador numérico del catálogo o null al inicio} */
        public Long number() {
            return after == null ? null : after.number();
        }

        /**
         * Construye la continuación desde la última fila entregada cuando existe una fila adicional.
         *
         * @param rows resultado ya filtrado, ordenado y limitado en base de datos
         * @param time fecha de ordenación de cada fila
         * @param id desempate único
         * @param <T> tipo de fila
         * @return filas visibles y continuación desde la última entregada, incluso si luego se elimina
         */
        public <T> CursorPage<T> page(List<T> rows, Function<T, Instant> time, Function<T, UUID> id) {
            return finish(rows, row -> new Position(expiry(), time.apply(row), id.apply(row), null));
        }

        /**
         * Devuelve la página del catálogo y conserva la siguiente clave estricta para la consulta.
         *
         * @param rows resultados del catálogo ordenados por ID ascendente
         * @param id clave numérica de cada activo
         * @param <T> proyección de activo
         * @return página con continuación numérica protegida
         */
        public <T> CursorPage<T> catalogPage(List<T> rows, Function<T, Long> id) {
            return finish(rows, row -> new Position(expiry(), null, null, id.apply(row)));
        }

        private <T> CursorPage<T> finish(List<T> rows, Function<T, Position> position) {
            if (rows.size() > limit()) throw new IllegalStateException("Consulta sin límite de página.");
            String next = rows.size() > size ? encode(position.apply(rows.get(size - 1)), binding) : null;
            return new CursorPage<>(List.copyOf(rows.subList(0, Math.min(size, rows.size()))),
                    new CursorPage.Metadata(size, next));
        }
    }

    private long expiry() {
        return clock.instant().getEpochSecond() + TTL_SECONDS;
    }

    private String encode(Position position, byte[] binding) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] payload = cipher(Cipher.ENCRYPT_MODE, nonce, binding).doFinal(json.writeValueAsBytes(position));
            return VERSION + ENCODER.encodeToString(ByteBuffer.allocate(nonce.length + payload.length)
                    .put(nonce).put(payload).array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("No se pudo emitir el cursor.", ex);
        }
    }

    private Position decode(String token, byte[] binding) {
        if (token.length() > 384 || !token.startsWith(VERSION)) throw invalid.get();
        try {
            String encoded = token.substring(VERSION.length());
            byte[] bytes = Base64.getUrlDecoder().decode(encoded);
            if (bytes.length <= NONCE_BYTES + 16 || !encoded.equals(ENCODER.encodeToString(bytes))) throw invalid.get();
            var cipher = cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(bytes, NONCE_BYTES), binding);
            var position = json.readValue(cipher.doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES), Position.class);
            if (position.expires() <= clock.instant().getEpochSecond()) throw invalid.get();
            return position;
        } catch (GeneralSecurityException | IllegalArgumentException | JacksonException ex) {
            throw invalid.get();
        }
    }

    private Cipher cipher(int mode, byte[] nonce, byte[] binding) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(binding);
        return cipher;
    }
}
