package com.aiops.backend.repository;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.enums.IncidentPriority;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface IncidentRepository
        extends JpaRepository<Incident, Long>, JpaSpecificationExecutor<Incident> {

    Optional<Incident> findFirstByAffectedServiceAndStatusIn(
            String affectedService,
            List<IncidentStatus> statuses
    );

    List<Incident> findByAffectedServiceAndStatusIn(
            String affectedService,
            List<IncidentStatus> statuses
    );

    // Anti-doublon et auto-résolution ciblés par couple stable (service + type d'anomalie)
    Optional<Incident> findFirstByAffectedServiceAndAnomalyTypeAndStatusIn(
            String affectedService,
            String anomalyType,
            List<IncidentStatus> statuses
    );

    Optional<Incident> findFirstByAffectedServiceAndAnomalyTypeIsNullAndStatusIn(
            String affectedService,
            List<IncidentStatus> statuses
    );

    List<Incident> findByAffectedServiceAndAnomalyTypeAndStatusIn(
            String affectedService,
            String anomalyType,
            List<IncidentStatus> statuses
    );

    List<Incident> findByAffectedServiceAndAnomalyTypeIsNullAndStatusIn(
            String affectedService,
            List<IncidentStatus> statuses
    );

    // Anti-doublon et auto-résolution ciblés par entité métier (ex : produit MM ou commande SD)
    Optional<Incident> findFirstByAnomalyKeyAndStatusIn(
            String anomalyKey,
            List<IncidentStatus> statuses
    );

    List<Incident> findByAnomalyKeyAndStatusIn(
            String anomalyKey,
            List<IncidentStatus> statuses
    );

    List<Incident> findByAnomalyTypeAndAnomalyKeyIsNotNullAndStatusIn(
            String anomalyType,
            List<IncidentStatus> statuses
    );

    // Statistiques par statut
    long countByStatus(IncidentStatus status);

    // Statistiques par priorité
    long countByPriority(IncidentPriority priority);

    // Statistiques par module ERP
    long countByErpModule(String erpModule);

    // Statistiques par module ERP sans tenir compte de la casse
    long countByErpModuleIgnoreCase(String erpModule);

    // Incidents affectés à un technicien donné
    List<Incident> findByAssignedTechnicianIdOrderByDetectedAtDesc(Long technicianId);

    // Incidents affectés à un technicien filtrés par statut
    List<Incident> findByAssignedTechnicianIdAndStatusOrderByDetectedAtDesc(
            Long technicianId,
            IncidentStatus status
    );
}
