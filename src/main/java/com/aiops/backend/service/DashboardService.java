package com.aiops.backend.service;

import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class DashboardService {

    private final IncidentRepository incidentRepository;

    public DashboardService(IncidentRepository incidentRepository) {
        this.incidentRepository = incidentRepository;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getDashboardStatistics() {

        Map<String, Object> statistics = new LinkedHashMap<>();

        // Nombre total d'incidents
        long totalIncidents = incidentRepository.count();
        statistics.put("totalIncidents", totalIncidents);

        // Statistiques par statut
        Map<String, Long> statusStatistics = new LinkedHashMap<>();

        for (IncidentStatus status : IncidentStatus.values()) {
            statusStatistics.put(
                    status.name(),
                    incidentRepository.countByStatus(status)
            );
        }

        statistics.put("incidentsByStatus", statusStatistics);

        // Statistiques par priorité
        Map<String, Long> priorityStatistics = new LinkedHashMap<>();

        for (IncidentPriority priority : IncidentPriority.values()) {
            priorityStatistics.put(
                    priority.name(),
                    incidentRepository.countByPriority(priority)
            );
        }

        statistics.put("incidentsByPriority", priorityStatistics);

        // Statistiques par module ERP
        Map<String, Long> erpStatistics = new LinkedHashMap<>();

        // Les clés MM, SD et FI existantes sont conservées pour le frontend
        long countedIncidents = 0;

        for (String module : List.of("MM", "SD", "FI", "TRANSVERSAL")) {
            long count = incidentRepository.countByErpModuleIgnoreCase(module);
            erpStatistics.put(module, count);
            countedIncidents += count;
        }

        // NON_DETERMINE regroupe les incidents marqués NON_DETERMINE,
        // ceux dont le module ERP est null ou vide, et toute valeur non reconnue :
        // la somme des modules est ainsi toujours égale au nombre total d'incidents
        erpStatistics.put(
                "NON_DETERMINE",
                Math.max(0, totalIncidents - countedIncidents)
        );

        statistics.put("incidentsByErpModule", erpStatistics);

        return statistics;
    }
}
