package es.grupo18.urbanpulse.duplicates.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Puntuación heurística; nunca representa una probabilidad ni confirma duplicados.
 */
@Component
public class DuplicateScorer {

    /** Radio inclusivo aplicado a cada pareja de observaciones. */
    public static final double MAX_DISTANCE_METERS = 250.0;
    /** Ventana que aporta puntuación temporal. */
    public static final Duration MAX_TIME_DIFFERENCE = Duration.ofHours(72);
    private static final double EARTH_RADIUS_METERS = 6_371_000.0;

    /**
     * Resultado de la heurística para una pareja elegible.
     *
     * @param score   similitud normalizada
     * @param reasons factores explicables
     */
    public record Score(double score, List<String> reasons) {
    }

    /**
     * Calcula la similitud de una pareja de observaciones usando la misma fórmula que la consulta SQL.
     *
     * @param latA      latitud del origen
     * @param lonA      longitud del origen
     * @param timeA     instante del origen
     * @param categoryA categoría del origen, si existe
     * @param latB      latitud del destino
     * @param lonB      longitud del destino
     * @param timeB     instante del destino
     * @param categoryB categoría del destino, si existe
     * @param count     reportes no rechazados del destino
     * @return puntuación y razones de la pareja
     */
    public Score score(double latA, double lonA, Instant timeA, UUID categoryA, double latB, double lonB, Instant timeB,
            UUID categoryB, long count) {
        double distance = distanceMeters(latA, lonA, latB, lonB);
        if (distance > MAX_DISTANCE_METERS)
            return new Score(0, List.of());
        Duration elapsed = Duration.between(timeA, timeB).abs();
        double hours = (elapsed.getSeconds() + elapsed.getNano() / 1_000_000_000d) / 3600d;
        boolean known = categoryA != null && categoryB != null;
        boolean same = categoryA != null && categoryA.equals(categoryB);
        double d = 1 - distance / MAX_DISTANCE_METERS;
        double t = Math.max(0, 1 - hours / MAX_TIME_DIFFERENCE.toHours());
        double r = Math.min(count / 10.0, 1);
        return new Score((known ? .54 * d + .27 * t : .60 * d + .30 * t) + (same ? .09 : 0) + .10 * r,
                reasons(hours, same, count));
    }

    /**
     * Razones públicas correspondientes a la misma pareja que determinó la puntuación.
     *
     * @param hours diferencia temporal absoluta en horas
     * @param same  coincidencia de categorías conocidas
     * @param count número de reportes no rechazados
     * @return factores presentes en la puntuación
     */
    public static List<String> reasons(double hours, boolean same, long count) {
        List<String> reasons = new ArrayList<>();
        reasons.add("NEARBY_LOCATION");
        if (hours < MAX_TIME_DIFFERENCE.toHours())
            reasons.add("CLOSE_IN_TIME");
        if (same)
            reasons.add("SAME_CATEGORY");
        if (count > 0)
            reasons.add("REPORT_SUPPORT");
        return List.copyOf(reasons);
    }

    /**
     * Distancia geodésica Haversine en metros.
     *
     * @param latA latitud del origen
     * @param lonA longitud del origen
     * @param latB latitud del destino
     * @param lonB longitud del destino
     * @return distancia en metros calculada sobre una esfera de radio medio
     */
    static double distanceMeters(double latA, double lonA, double latB, double lonB) {
        double p1 = Math.toRadians(latA), p2 = Math.toRadians(latB);
        double dp = Math.toRadians(latB - latA), dl = Math.toRadians(lonB - lonA);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        a = Math.max(0, Math.min(1, a));
        return 2 * EARTH_RADIUS_METERS * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
