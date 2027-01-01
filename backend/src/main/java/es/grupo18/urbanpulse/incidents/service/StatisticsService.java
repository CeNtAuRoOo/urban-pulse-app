package es.grupo18.urbanpulse.incidents.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO;
import es.grupo18.urbanpulse.incidents.repository.StatisticsRepository;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/** Revalida el ámbito en PostgreSQL incluso cuando no es necesario recalcular las distribuciones. */
@Service
@RequiredArgsConstructor
public class StatisticsService {
    private final IncidentVisibility visibility;
    private final StatisticsRepository statistics;
    private final StatisticsCache cache;
    private final OperationMetrics metrics;

    /**
     * Determina el ámbito antes de reutilizar un cálculo municipal o ejecutar una consulta restringida.
     *
     * @param actor        sujeto autenticado
     * @param tokenVersion versión presentada en el JWT
     * @param filters      selección común del panel
     * @return indicadores globales o de la unión de coordinación y trabajo vigente
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
    public StatisticsDTO read(UUID actor, long tokenVersion, OperationalFilters filters) {
        // Capturar antes de la primera sentencia, que fija la instantánea REPEATABLE READ.
        long generation = cache.generation();
        var access = visibility.operational(actor, tokenVersion);
        filters.validate();
        return cache.read(generation, access.global(), filters,
                () -> metrics.measure("dashboard_query", () -> statistics.calculate(access, filters)));
    }
}
