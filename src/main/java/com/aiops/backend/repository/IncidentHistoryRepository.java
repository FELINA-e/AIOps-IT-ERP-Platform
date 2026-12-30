package com.aiops.backend.repository;

import com.aiops.backend.entity.IncidentHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface IncidentHistoryRepository extends JpaRepository<IncidentHistory, Long> {

    // Historique d'un incident actif, du plus récent au plus ancien
    List<IncidentHistory> findByIncidentIdOrderByPerformedAtDescIdDesc(Long incidentId);

    // Historique complet par identifiant de référence (y compris après suppression)
    List<IncidentHistory> findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(Long incidentReferenceId);

    // Détache les entrées avant suppression d'un incident afin de préserver la trace sans violation FK
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE IncidentHistory h SET h.incident = null WHERE h.incident.id = :incidentId")
    int detachByIncidentId(@Param("incidentId") Long incidentId);
}
