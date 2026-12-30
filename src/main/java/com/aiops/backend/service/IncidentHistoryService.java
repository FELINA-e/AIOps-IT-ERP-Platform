package com.aiops.backend.service;

import com.aiops.backend.dto.IncidentHistoryResponse;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.entity.IncidentIntervention;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// Service centralisant l'enregistrement et la consultation de l'historique des incidents
@Service
public class IncidentHistoryService {

    public static final String SYSTEM_ACTOR = "SYSTEM";
    public static final String DEFAULT_MANUAL_ACTOR = "UTILISATEUR";

    private static final int MAX_ACTOR_LENGTH = 100;

    private final IncidentHistoryRepository incidentHistoryRepository;
    private final IncidentRepository incidentRepository;

    public IncidentHistoryService(
            IncidentHistoryRepository incidentHistoryRepository,
            IncidentRepository incidentRepository) {

        this.incidentHistoryRepository = incidentHistoryRepository;
        this.incidentRepository = incidentRepository;
    }

    // Enregistrement générique d'un événement lié à un incident actif
    @Transactional
    public IncidentHistory recordEvent(
            Incident incident,
            HistoryAction action,
            String oldValue,
            String newValue,
            String comment,
            String performedBy) {

        if (incident == null || incident.getId() == null) {
            throw new IllegalArgumentException(
                    "L'incident doit être persisté avant d'enregistrer un événement d'historique"
            );
        }

        if (action == null) {
            throw new IllegalArgumentException("L'action d'historique est obligatoire");
        }

        IncidentHistory history = new IncidentHistory();
        history.setIncident(incident);
        history.setIncidentReferenceId(incident.getId());
        history.setAction(action);
        history.setOldValue(oldValue);
        history.setNewValue(newValue);
        history.setComment(normalizeComment(comment));
        history.setPerformedBy(normalizeActor(performedBy));
        history.setPerformedAt(LocalDateTime.now());

        return incidentHistoryRepository.save(history);
    }

    // Trace de création d'un incident (manuelle ou automatique)
    @Transactional
    public IncidentHistory recordCreation(
            Incident incident,
            String performedBy,
            String comment) {

        String actor = normalizeActor(performedBy);
        String defaultComment = SYSTEM_ACTOR.equals(actor)
                ? "Création automatique de l'incident"
                : "Création manuelle de l'incident";

        return recordEvent(
                incident,
                HistoryAction.CREATED,
                null,
                incident.getStatus() != null ? incident.getStatus().name() : null,
                isBlank(comment) ? defaultComment : comment,
                actor
        );
    }

    // Trace de changement de statut (aucun doublon si le statut ne change pas)
    @Transactional
    public IncidentHistory recordStatusChange(
            Incident incident,
            IncidentStatus oldStatus,
            IncidentStatus newStatus,
            String performedBy,
            String comment) {

        if (oldStatus == newStatus) {
            return null;
        }

        String oldValue = oldStatus != null ? oldStatus.name() : null;
        String newValue = newStatus != null ? newStatus.name() : null;
        String defaultComment = "Changement de statut de " + oldValue + " vers " + newValue;

        return recordEvent(
                incident,
                HistoryAction.STATUS_CHANGED,
                oldValue,
                newValue,
                isBlank(comment) ? defaultComment : comment,
                performedBy
        );
    }

    // Trace d'affectation ou de réaffectation vers un technicien
    @Transactional
    public IncidentHistory recordAssignment(
            Incident incident,
            Technician previousTechnician,
            Technician newTechnician,
            String performedBy,
            String comment) {

        if (newTechnician == null) {
            throw new IllegalArgumentException("Le technicien cible est obligatoire");
        }

        if (previousTechnician != null
                && previousTechnician.getId() != null
                && previousTechnician.getId().equals(newTechnician.getId())) {
            return null;
        }

        boolean isReassignment = previousTechnician != null;
        HistoryAction action = isReassignment ? HistoryAction.REASSIGNED : HistoryAction.ASSIGNED;
        String oldValue = isReassignment ? formatTechnician(previousTechnician) : null;
        String newValue = formatTechnician(newTechnician);
        String defaultComment = isReassignment
                ? "Réaffectation de l'incident de " + previousTechnician.getName()
                        + " vers " + newTechnician.getName()
                : "Affectation de l'incident à " + newTechnician.getName();

        return recordEvent(
                incident,
                action,
                oldValue,
                newValue,
                isBlank(comment) ? defaultComment : comment,
                performedBy
        );
    }

    // Trace de modification de priorité (aucun doublon si la priorité est inchangée)
    @Transactional
    public IncidentHistory recordPriorityChange(
            Incident incident,
            IncidentPriority oldPriority,
            IncidentPriority newPriority,
            String performedBy,
            String comment) {

        if (oldPriority == newPriority) {
            return null;
        }

        String oldValue = oldPriority != null ? oldPriority.name() : null;
        String newValue = newPriority != null ? newPriority.name() : null;
        String defaultComment = "Modification de la priorité de " + oldValue + " vers " + newValue;

        return recordEvent(
                incident,
                HistoryAction.PRIORITY_CHANGED,
                oldValue,
                newValue,
                isBlank(comment) ? defaultComment : comment,
                performedBy
        );
    }

    // Trace de prise en charge d'un incident par son technicien affecté
    @Transactional
    public IncidentHistory recordTakenInCharge(
            Incident incident,
            Technician technician,
            String performedBy,
            String comment) {

        String defaultComment = "Prise en charge de l'incident par " + technician.getName();

        return recordEvent(
                incident,
                HistoryAction.TAKEN_IN_CHARGE,
                IncidentStatus.NEW.name(),
                IncidentStatus.IN_PROGRESS.name(),
                isBlank(comment) ? defaultComment : comment,
                performedBy
        );
    }

    // Trace d'ajout d'une intervention technique
    @Transactional
    public IncidentHistory recordInterventionAdded(
            Incident incident,
            IncidentIntervention intervention) {

        String newValue = "Intervention #" + intervention.getId()
                + " - " + formatTechnician(intervention.getTechnician());

        return recordEvent(
                incident,
                HistoryAction.INTERVENTION_ADDED,
                null,
                newValue,
                intervention.getReport(),
                intervention.getPerformedBy()
        );
    }

    // Trace de résolution technique d'un incident après intervention
    @Transactional
    public IncidentHistory recordResolution(
            Incident incident,
            IncidentStatus oldStatus,
            Technician technician,
            String performedBy,
            String resolutionReport) {

        String defaultComment = "Résolution de l'incident par " + technician.getName();

        return recordEvent(
                incident,
                HistoryAction.RESOLVED,
                oldStatus != null ? oldStatus.name() : null,
                IncidentStatus.RESOLVED.name(),
                isBlank(resolutionReport) ? defaultComment : resolutionReport,
                performedBy
        );
    }

    // Trace de qualification ERP initiale ou de modification d'une qualification existante
    @Transactional
    public IncidentHistory recordErpQualification(
            Incident incident,
            boolean previouslyQualified,
            String oldErpModule,
            String oldBusinessProcess,
            String oldBusinessImpact,
            BusinessCriticality oldBusinessCriticality,
            String oldJustification,
            String performedBy) {

        HistoryAction action = previouslyQualified
                ? HistoryAction.ERP_QUALIFICATION_UPDATED
                : HistoryAction.ERP_QUALIFIED;

        String oldSnapshot = formatErpQualificationSnapshot(
                oldErpModule,
                oldBusinessProcess,
                oldBusinessImpact,
                oldBusinessCriticality,
                oldJustification
        );

        String newSnapshot = formatErpQualificationSnapshot(
                incident.getErpModule(),
                incident.getBusinessProcess(),
                incident.getBusinessImpact(),
                incident.getBusinessCriticality(),
                incident.getErpQualificationJustification()
        );

        String processLabel = isBlank(incident.getBusinessProcess())
                ? "Non précisé"
                : incident.getBusinessProcess();

        String comment = "Module " + incident.getErpModule()
                + " - " + processLabel
                + " | Justification : " + incident.getErpQualificationJustification();

        return recordEvent(
                incident,
                action,
                oldSnapshot,
                newSnapshot,
                comment,
                performedBy
        );
    }

    // Trace de résolution automatique par le système AIOps
    @Transactional
    public IncidentHistory recordAutoResolution(
            Incident incident,
            IncidentStatus oldStatus,
            String comment) {

        if (oldStatus == IncidentStatus.RESOLVED) {
            return null;
        }

        String defaultComment = "Résolution automatique suite au rétablissement du service"
                + (isBlank(incident.getAffectedService()) ? "" : " : " + incident.getAffectedService());

        return recordEvent(
                incident,
                HistoryAction.AUTO_RESOLVED,
                oldStatus != null ? oldStatus.name() : null,
                IncidentStatus.RESOLVED.name(),
                isBlank(comment) ? defaultComment : comment,
                SYSTEM_ACTOR
        );
    }

    // Détache les lignes d'historique avant suppression physique de l'incident
    @Transactional
    public void detachHistoryForIncident(Long incidentId) {
        incidentHistoryRepository.detachByIncidentId(incidentId);
    }

    // Conserve une trace durable de suppression sans compromettre la contrainte de clé étrangère
    @Transactional
    public IncidentHistory recordDeletion(
            Long incidentId,
            String oldStatus,
            String title,
            String performedBy,
            String comment) {

        String defaultComment = "Suppression de l'incident"
                + (isBlank(title) ? "" : " : " + title);

        IncidentHistory history = new IncidentHistory();
        history.setIncident(null);
        history.setIncidentReferenceId(incidentId);
        history.setAction(HistoryAction.DELETED);
        history.setOldValue(oldStatus);
        history.setNewValue(null);
        history.setComment(isBlank(comment) ? defaultComment : comment.trim());
        history.setPerformedBy(normalizeActor(performedBy));
        history.setPerformedAt(LocalDateTime.now());

        return incidentHistoryRepository.save(history);
    }

    // Consultation de l'historique d'un incident du plus récent au plus ancien
    @Transactional(readOnly = true)
    public List<IncidentHistoryResponse> getHistoryForIncident(Long incidentId) {

        if (!incidentRepository.existsById(incidentId)) {
            throw new ResourceNotFoundException(
                    "Incident introuvable avec l'identifiant : " + incidentId
            );
        }

        return incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(incidentId)
                .stream()
                .map(IncidentHistoryResponse::fromEntity)
                .toList();
    }

    private String normalizeActor(String performedBy) {
        if (isBlank(performedBy)) {
            return DEFAULT_MANUAL_ACTOR;
        }

        String trimmed = performedBy.trim();
        if (trimmed.length() > MAX_ACTOR_LENGTH) {
            throw new IllegalArgumentException(
                    "L'auteur de l'action ne doit pas dépasser " + MAX_ACTOR_LENGTH + " caractères"
            );
        }

        return trimmed;
    }

    private String formatTechnician(Technician technician) {
        return technician.getName() + " (" + technician.getEmail() + ")";
    }

    private String formatErpQualificationSnapshot(
            String erpModule,
            String businessProcess,
            String businessImpact,
            BusinessCriticality businessCriticality,
            String justification) {

        if (isBlank(erpModule)
                && isBlank(businessProcess)
                && isBlank(businessImpact)
                && businessCriticality == null
                && isBlank(justification)) {
            return null;
        }

        StringBuilder snapshot = new StringBuilder();
        snapshot.append("module=").append(isBlank(erpModule) ? "-" : erpModule.trim());
        snapshot.append(" | processus=").append(isBlank(businessProcess) ? "-" : businessProcess.trim());
        snapshot.append(" | criticite=").append(
                businessCriticality != null ? businessCriticality.name() : "-");
        snapshot.append(" | impact=").append(isBlank(businessImpact) ? "-" : businessImpact.trim());

        if (!isBlank(justification)) {
            snapshot.append(" | justification=").append(justification.trim());
        }

        return snapshot.toString();
    }

    private String normalizeComment(String comment) {
        return isBlank(comment) ? null : comment.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
