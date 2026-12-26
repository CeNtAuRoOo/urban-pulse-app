package es.grupo18.urbanpulse.urbancontext.repository;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.urbancontext.model.Observation;

@Repository
public interface ObservationRepository extends JpaRepository<Observation, Integer> {

    Page<Observation> findByFeatureId(String featureId, Pageable pageable);

    Page<Observation> findByFeatureIdAndTimestampBetween(
            String featureId, Instant from, Instant to, Pageable pageable);

    Page<Observation> findByTimestampBetween(Instant from, Instant to, Pageable pageable);

    Optional<Observation> findFirstByFeatureIdOrderByTimestampDesc(String featureId);

    /** Para deduplicar al almacenar resultados de AEMET. */
    boolean existsByFeatureIdAndTimestamp(String featureId, Instant timestamp);
}