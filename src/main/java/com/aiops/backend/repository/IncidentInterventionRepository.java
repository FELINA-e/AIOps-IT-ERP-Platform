package com.aiops.backend.repository;

import com.aiops.backend.entity.IncidentIntervention;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface IncidentInterventionRepository extends JpaRepository<IncidentIntervention, Long> {

    // Interventions d'un incident du plus récent au plus ancien
    List<IncidentIntervention> findByIncidentIdOrderByInterventionAtDescIdDesc(Long incidentId);

    boolean existsByIncidentId(Long incidentId);

    // Supprime les interventions rattachées avant suppression physique d'un incident
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM IncidentIntervention i WHERE i.incident.id = :incidentId")
    int deleteByIncidentId(@Param("incidentId") Long incidentId);
}
