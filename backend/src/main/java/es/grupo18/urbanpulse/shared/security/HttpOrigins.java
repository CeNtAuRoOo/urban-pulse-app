package es.grupo18.urbanpulse.shared.security;

import java.net.URI;
import java.util.List;
import java.util.Set;

/** Valida al arrancar orígenes HTTP concretos, sin patrones ni componentes ajenos a un origen. */
public final class HttpOrigins {
    private HttpOrigins() {
    }

    /**
     * Valida toda la lista antes de habilitar CORS en el servicio.
     *
     * @param origins lista explícita de la configuración CORS
     * @return los orígenes verificados
     * @throws IllegalArgumentException si la lista está vacía o contiene un valor ambiguo o no HTTP
     */
    public static List<String> checked(List<String> origins) {
        if (origins == null || origins.isEmpty() || origins.stream().anyMatch(origin -> !valid(origin))) {
            throw new IllegalArgumentException("CORS exige orígenes HTTP o HTTPS explícitos.");
        }
        return List.copyOf(origins);
    }

    private static boolean valid(String origin) {
        if (origin == null || origin.contains("*") || origin.contains(","))
            return false;
        try {
            var uri = URI.create(origin);
            return uri.getHost() != null && uri.getScheme() != null && Set.of("http", "https").contains(uri.getScheme())
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && !uri.getRawAuthority().endsWith(":") && uri.getPort() != 0 && uri.getPort() <= 65535
                    && (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
