package es.grupo18.urbanpulse.urbancontext.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.urbancontext.model.Dataset;

@Repository
public interface DatasetRepository extends JpaRepository<Dataset, Integer> {

    Optional<Dataset> findByDatasetId(String datasetId);

    List<Dataset> findAllByIsActiveTrue();

    Page<Dataset> findAllByIsActiveTrue(Pageable pageable);

    List<Dataset> findByIdGreaterThanEqual(int minId);

    List<Dataset> findByIdGreaterThanEqualAndIsActiveTrue(int minId);
}