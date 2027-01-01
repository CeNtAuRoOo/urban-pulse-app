package es.grupo18.urbanpulse.incidents.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Carga del conjunto operativo y serie diaria de altas en Europe/Madrid.
 *
 * @param calculatedAt        instante de cálculo, conservado en los aciertos
 * @param total               expedientes sin absorber
 * @param active              todos salvo resueltos y cerrados
 * @param urgentActive        activos con prioridad alta o crítica
 * @param resolutionSample    expedientes con primera resolución válida
 * @param meanResolutionHours media de horas transcurridas o null sin muestra
 * @param byStatus            distribución de estados actuales
 * @param byPriority          prioridades, incluidas las ausentes
 * @param byCategory          categorías más frecuentes, resto y ausencias
 * @param byDepartment        unidades responsables, resto y ausencias
 * @param createdDaily        altas por fecha civil
 */
public record StatisticsDTO(Instant calculatedAt, long total, long active, long urgentActive, long resolutionSample,
        BigDecimal meanResolutionHours, List<Bucket> byStatus, List<Bucket> byPriority, List<Bucket> byCategory,
        List<Bucket> byDepartment, List<Day> createdDaily) {

    /**
     * Grupo de una distribución, incluido el posible grupo residual.
     *
     * @param key   código o UUID, null en ausencias y resto
     * @param name  nombre de catálogo cuando procede
     * @param other distingue el resto agrupado de un valor ausente
     * @param count expedientes del grupo
     */
    public record Bucket(String key, String name, boolean other, long count) {
    }

    /**
     * Altas de una fecha civil dentro de la ventana representada.
     *
     * @param date  día de alta
     * @param count expedientes creados ese día
     */
    public record Day(LocalDate date, long count) {
    }
}
