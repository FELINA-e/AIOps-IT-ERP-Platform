package com.aiops.backend.service;

import com.aiops.backend.dto.InterventionResponse;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentIntervention;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.exception.InvalidStatusTransitionException;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// Service gérant le cycle de traitement technicien : prise en charge, interventions et résolution
@Service
public class IncidentInterventionService {

    private final IncidentRepository incidentRepository;
    private final IncidentInterventionRepository incidentInterventionRepository;
    private final TechnicianService technicianService;
    private final IncidentHistoryService incidentHistoryService;

    public IncidentInterventionService(
            IncidentRepository incidentRepository,
            IncidentInterventionRepository incidentInterventionRepository,
            TechnicianService technicianService,
            IncidentHistoryService incidentHistoryService) {

        this.incidentRepository = incidentRepository;
        this.incidentInterventionRepository = incidentInterventionRepository;
        this.technicianService = technicianService;
        this.incidentHistoryService = incidentHistoryService;
    }

    // Démarrer la prise en charge d'un incident affecté (NEW -> IN_PROGRESS)
    @Transactional
    public Incident takeIncidentInCharge(
            Long incidentId,
            Long technicianId,
            String performedBy,
            String comment) {

        Incident incident = findIncidentOrThrow(incidentId);
        Technician technician = validateAssignedActiveTechnician(incident, technicianId);

        if (incident.getStatus() != IncidentStatus.NEW) {
            throw new InvalidStatusTransitionException(
                    "Impossible de prendre en charge un incident au statut " + incident.getStatus()
                            + " (statut attendu : NEW)"
            );
        }

        incident.setStatus(IncidentStatus.IN_PROGRESS);
        incident.setTakenInChargeAt(LocalDateTime.now());

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordTakenInCharge(
                savedIncident,
                technician,
                performedBy,
                comment
        );

        return savedIncident;
    }

    // Enregistrer une intervention technique sur un incident en cours de traitement
    @Transactional
    public InterventionResponse addIntervention(
            Long incidentId,
            Long technicianId,
            String diagnosis,
            String actionsTaken,
            String report,
            String performedBy) {

        Incident incident = findIncidentOrThrow(incidentId);
        Technician technician = validateAssignedActiveTechnician(incident, technicianId);

        if (incident.getStatus() != IncidentStatus.IN_PROGRESS) {
            throw new InvalidStatusTransitionException(
                    "Impossible d'enregistrer une intervention sur un incident au statut "
                            + incident.getStatus() + " (statut attendu : IN_PROGRESS)"
            );
        }

        String trimmedDiagnosis = diagnosis.trim();
        String trimmedActions = actionsTaken.trim();
        String trimmedReport = report.trim();
        String trimmedActor = performedBy.trim();

        IncidentIntervention intervention = new IncidentIntervention();
        intervention.setIncident(incident);
        intervention.setTechnician(technician);
        intervention.setDiagnosis(trimmedDiagnosis);
        intervention.setActionsTaken(trimmedActions);
        intervention.setReport(trimmedReport);
        intervention.setPerformedBy(trimmedActor);
        intervention.setInterventionAt(LocalDateTime.now());

        IncidentIntervention savedIntervention = incidentInterventionRepository.save(intervention);

        // Conserver le dernier diagnostic, actions et rapport sur Incident (décision D4)
        incident.setDiagnosis(trimmedDiagnosis);
        incident.setActionsTaken(trimmedActions);
        incident.setResolutionReport(trimmedReport);
        incidentRepository.save(incident);

        incidentHistoryService.recordInterventionAdded(incident, savedIntervention);

        return InterventionResponse.fromEntity(savedIntervention);
    }

    // Consulter l'historique des interventions d'un incident du plus récent au plus ancien
    @Transactional(readOnly = true)
    public List<InterventionResponse> getInterventionsForIncident(Long incidentId) {
        if (!incidentRepository.existsById(incidentId)) {
            throw new ResourceNotFoundException(
                    "Incident introuvable avec l'identifiant : " + incidentId
            );
        }

        return incidentInterventionRepository
                .findByIncidentIdOrderByInterventionAtDescIdDesc(incidentId)
                .stream()
                .map(InterventionResponse::fromEntity)
                .toList();
    }

    // Terminer le traitement et résoudre l'incident (IN_PROGRESS -> RESOLVED)
    @Transactional
    public Incident resolveIncident(
            Long incidentId,
            Long technicianId,
            String diagnosis,
            String actionsTaken,
            String resolutionReport,
            String performedBy) {

        Incident incident = findIncidentOrThrow(incidentId);
        Technician technician = validateAssignedActiveTechnician(incident, technicianId);

        if (incident.getStatus() != IncidentStatus.IN_PROGRESS) {
            throw new InvalidStatusTransitionException(
                    "Impossible de résoudre un incident au statut " + incident.getStatus()
                            + " (statut attendu : IN_PROGRESS)"
            );
        }

        boolean hasExistingIntervention =
                incidentInterventionRepository.existsByIncidentId(incident.getId());
        boolean hasDiagnosis = !isBlank(diagnosis);
        boolean hasActions = !isBlank(actionsTaken);
        String trimmedReport = resolutionReport.trim();
        String trimmedActor = performedBy.trim();

        if (!hasExistingIntervention && (!hasDiagnosis || !hasActions)) {
            throw new IllegalArgumentException(
                    "Impossible de résoudre l'incident sans intervention préalable "
                            + "ou sans renseigner le diagnostic et les actions réalisées"
            );
        }

        // Si un diagnostic ou des actions sont fournis à la clôture, enregistrer une intervention finale
        if (hasDiagnosis || hasActions) {
            String finalDiagnosis = hasDiagnosis ? diagnosis.trim() : incident.getDiagnosis();
            String finalActions = hasActions ? actionsTaken.trim() : incident.getActionsTaken();

            if (isBlank(finalDiagnosis) || isBlank(finalActions)) {
                throw new IllegalArgumentException(
                        "Le diagnostic et les actions réalisées sont requis pour enregistrer une intervention finale"
                );
            }

            IncidentIntervention closingIntervention = new IncidentIntervention();
            closingIntervention.setIncident(incident);
            closingIntervention.setTechnician(technician);
            closingIntervention.setDiagnosis(finalDiagnosis);
            closingIntervention.setActionsTaken(finalActions);
            closingIntervention.setReport(trimmedReport);
            closingIntervention.setPerformedBy(trimmedActor);
            closingIntervention.setInterventionAt(LocalDateTime.now());

            IncidentIntervention savedIntervention =
                    incidentInterventionRepository.save(closingIntervention);

            incident.setDiagnosis(finalDiagnosis);
            incident.setActionsTaken(finalActions);

            incidentHistoryService.recordInterventionAdded(incident, savedIntervention);
        }

        IncidentStatus oldStatus = incident.getStatus();
        incident.setResolutionReport(trimmedReport);
        incident.setStatus(IncidentStatus.RESOLVED);
        incident.setResolvedAt(LocalDateTime.now());

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordResolution(
                savedIncident,
                oldStatus,
                technician,
                trimmedActor,
                trimmedReport
        );

        return savedIncident;
    }

    private Incident findIncidentOrThrow(Long incidentId) {
        return incidentRepository.findById(incidentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Incident introuvable avec l'identifiant : " + incidentId
                ));
    }

    // Valide que le technicien existe, est actif, que l'incident est affecté et qu'il en est le titulaire
    private Technician validateAssignedActiveTechnician(Incident incident, Long technicianId) {
        Technician technician = technicianService.getActiveTechnicianById(technicianId);

        if (incident.getAssignedTechnician() == null) {
            throw new IllegalArgumentException(
                    "Opération refusée : l'incident n'est affecté à aucun technicien"
            );
        }

        if (!incident.getAssignedTechnician().getId().equals(technician.getId())) {
            throw new IllegalArgumentException(
                    "Opération refusée : l'incident est affecté à un autre technicien ("
                            + incident.getAssignedTechnician().getName() + ")"
            );
        }

        return technician;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
