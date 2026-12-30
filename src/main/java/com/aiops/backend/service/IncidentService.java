package com.aiops.backend.service;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.AnomalyType;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.exception.InvalidStatusTransitionException;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class IncidentService {

    // Tri déterministe (évite les réordonnancements aléatoires après UPDATE sous PostgreSQL)
    private static final Sort DEFAULT_INCIDENT_SORT =
            Sort.by(Sort.Direction.DESC, "detectedAt", "id");

    private final IncidentRepository incidentRepository;
    private final ErpContextService erpContextService;
    private final IncidentHistoryService incidentHistoryService;
    private final TechnicianService technicianService;
    private final IncidentInterventionRepository incidentInterventionRepository;

    public IncidentService(
            IncidentRepository incidentRepository,
            ErpContextService erpContextService,
            IncidentHistoryService incidentHistoryService,
            TechnicianService technicianService,
            IncidentInterventionRepository incidentInterventionRepository) {

        this.incidentRepository = incidentRepository;
        this.erpContextService = erpContextService;
        this.incidentHistoryService = incidentHistoryService;
        this.technicianService = technicianService;
        this.incidentInterventionRepository = incidentInterventionRepository;
    }

    // Calcul automatique de la priorité selon la gravité et l'impact ERP
    private IncidentPriority calculatePriority(Incident incident) {

        IncidentSeverity severity = incident.getSeverity();
        String module = incident.getErpModule();

        if (severity == null) {
            return IncidentPriority.MEDIUM;
        }

        // Une gravité critique entraîne une priorité critique
        if (severity == IncidentSeverity.CRITICAL) {
            return IncidentPriority.CRITICAL;
        }

        // Les incidents HIGH touchant les modules financiers
        // ou les achats/ventes sont prioritaires
        if (severity == IncidentSeverity.HIGH) {

            if ("FI".equalsIgnoreCase(module)
                    || "MM".equalsIgnoreCase(module)
                    || "SD".equalsIgnoreCase(module)) {
                return IncidentPriority.CRITICAL;
            }

            return IncidentPriority.HIGH;
        }

        if (severity == IncidentSeverity.MEDIUM) {
            return IncidentPriority.MEDIUM;
        }

        return IncidentPriority.LOW;
    }

    // Création manuelle d'un incident
    @Transactional
    public Incident createIncident(Incident incident) {
        return createIncident(incident, null);
    }

    // Création manuelle d'un incident avec traçabilité de l'auteur
    @Transactional
    public Incident createIncident(Incident incident, String performedBy) {

        // Un identifiant fourni par le client est ignoré :
        // une création ne doit jamais écraser un incident existant
        incident.setId(null);
        // L'affectation et le traitement technicien doivent passer par leurs endpoints dédiés
        incident.setAnomalyType(null);
        incident.setAnomalyKey(null);
        incident.setAssignedTechnician(null);
        incident.setAssignedAt(null);
        incident.setTakenInChargeAt(null);
        incident.setDiagnosis(null);
        incident.setActionsTaken(null);
        incident.setResolutionReport(null);
        incident.setBusinessCriticality(null);
        incident.setErpQualificationJustification(null);
        incident.setErpQualifiedAt(null);
        incident.setErpQualifiedBy(null);

        incident.setStatus(IncidentStatus.NEW);
        incident.setDetectedAt(LocalDateTime.now());

        // Ajouter le contexte métier ERP
        erpContextService.enrichIncident(incident);

        // Calculer la priorité après contextualisation ERP
        incident.setPriority(calculatePriority(incident));

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordCreation(savedIncident, performedBy, null);

        return savedIncident;
    }

    // Création automatique d'un incident sans doublon actif (compatibilité historique)
    @Transactional
    public Incident createAutomaticIncident(
            String title,
            String description,
            IncidentSeverity severity,
            String affectedService) {

        return createAutomaticIncident(title, description, severity, affectedService, null);
    }

    // Création automatique d'un incident identifié de façon stable par (service + type d'anomalie)
    @Transactional
    public Incident createAutomaticIncident(
            String title,
            String description,
            IncidentSeverity severity,
            String affectedService,
            String anomalyType) {

        return createAutomaticIncident(title, description, severity, affectedService, anomalyType, null, null);
    }

    // Création automatique d'un incident dédupliqué par clé d'entité métier (MM/SD) si fournie,
    // sinon par couple stable (service + type d'anomalie). Ne crée jamais de doublon actif et ne
    // modifie jamais un incident déjà pris en charge (IN_PROGRESS).
    @Transactional
    public Incident createAutomaticIncident(
            String title,
            String description,
            IncidentSeverity severity,
            String affectedService,
            String anomalyType,
            String anomalyKey,
            String customBusinessImpact) {

        List<IncidentStatus> activeStatuses = List.of(
                IncidentStatus.NEW,
                IncidentStatus.IN_PROGRESS
        );

        String normalizedKey = (anomalyKey != null && !anomalyKey.isBlank()) ? anomalyKey.trim() : null;

        Optional<Incident> existingIncident = normalizedKey != null
                ? incidentRepository.findFirstByAnomalyKeyAndStatusIn(normalizedKey, activeStatuses)
                : findActiveAutomaticIncident(affectedService, anomalyType, activeStatuses);

        if (existingIncident.isPresent()) {
            Incident existing = existingIncident.get();
            // Escalade propre sur un incident NEW encore non pris en charge si la gravité s'aggrave (ex : HIGH -> CRITICAL)
            if (normalizedKey != null
                    && existing.getStatus() == IncidentStatus.NEW
                    && severity == IncidentSeverity.CRITICAL
                    && existing.getSeverity() != IncidentSeverity.CRITICAL) {
                existing.setSeverity(IncidentSeverity.CRITICAL);
                existing.setTitle(title);
                existing.setDescription(description);
                if (customBusinessImpact != null && !customBusinessImpact.isBlank()) {
                    existing.setBusinessImpact(customBusinessImpact);
                }
                existing.setPriority(calculatePriority(existing));
                return incidentRepository.save(existing);
            }
            return existing;
        }

        Incident incident = new Incident();

        incident.setTitle(title);
        incident.setDescription(description);
        incident.setSeverity(severity);
        incident.setStatus(IncidentStatus.NEW);
        incident.setAffectedService(affectedService);
        incident.setAnomalyType(anomalyType);
        incident.setAnomalyKey(normalizedKey);
        incident.setDetectedAt(LocalDateTime.now());

        if (customBusinessImpact != null && !customBusinessImpact.isBlank()) {
            incident.setBusinessImpact(customBusinessImpact);
        }

        // Ajouter le contexte métier ERP (conserve le businessImpact spécifique s'il est renseigné)
        erpContextService.enrichIncident(incident);

        // Calculer la priorité
        incident.setPriority(calculatePriority(incident));

        Incident savedIncident = incidentRepository.save(incident);

        String comment;
        if (anomalyType != null && normalizedKey != null) {
            comment = "Détection automatique AIOps [" + anomalyType + "] (" + normalizedKey
                    + ") sur le service : " + affectedService;
        } else if (anomalyType != null) {
            comment = "Détection automatique AIOps [" + anomalyType + "] sur le service : " + affectedService;
        } else {
            comment = "Détection automatique AIOps sur le service : " + affectedService;
        }

        incidentHistoryService.recordCreation(
                savedIncident,
                IncidentHistoryService.SYSTEM_ACTOR,
                comment
        );

        return savedIncident;
    }

    private Optional<Incident> findActiveAutomaticIncident(
            String affectedService,
            String anomalyType,
            List<IncidentStatus> activeStatuses) {

        if (anomalyType == null || anomalyType.isBlank()) {
            return incidentRepository.findFirstByAffectedServiceAndStatusIn(
                    affectedService, activeStatuses);
        }

        Optional<Incident> exact = incidentRepository
                .findFirstByAffectedServiceAndAnomalyTypeAndStatusIn(
                        affectedService, anomalyType, activeStatuses);
        if (exact.isPresent()) {
            return exact;
        }

        // Compatibilité avec les incidents pré-Phase 11 (anomaly_type NULL) pour le type primaire du service
        if (isLegacyPrimaryAnomaly(anomalyType)) {
            return incidentRepository.findFirstByAffectedServiceAndAnomalyTypeIsNullAndStatusIn(
                    affectedService, activeStatuses);
        }

        return Optional.empty();
    }

    private boolean isLegacyPrimaryAnomaly(String anomalyType) {
        try {
            return AnomalyType.valueOf(anomalyType).isLegacyPrimary();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    // Récupérer tous les incidents
    @Transactional(readOnly = true)
    public List<Incident> getAllIncidents() {
        return incidentRepository.findAll(DEFAULT_INCIDENT_SORT);
    }

    // Récupérer les incidents avec filtres backend facultatifs
    @Transactional(readOnly = true)
    public List<Incident> getIncidents(
            IncidentStatus status,
            IncidentPriority priority,
            String erpModule,
            Long technicianId) {

        return getIncidents(status, priority, erpModule, technicianId, null, null);
    }

    // Récupérer les incidents avec filtres techniques et ERP combinables
    @Transactional(readOnly = true)
    public List<Incident> getIncidents(
            IncidentStatus status,
            IncidentPriority priority,
            String erpModule,
            Long technicianId,
            String businessProcess,
            Boolean qualified) {

        List<Specification<Incident>> specifications = new ArrayList<>();

        if (status != null) {
            specifications.add((root, query, cb) -> cb.equal(root.get("status"), status));
        }

        if (priority != null) {
            specifications.add((root, query, cb) -> cb.equal(root.get("priority"), priority));
        }

        if (erpModule != null && !erpModule.isBlank()) {
            specifications.add(ErpQualificationService.erpModuleSpecification(erpModule));
        }

        if (technicianId != null) {
            specifications.add((root, query, cb) ->
                    cb.equal(root.get("assignedTechnician").get("id"), technicianId));
        }

        if (businessProcess != null && !businessProcess.isBlank()) {
            specifications.add(ErpQualificationService.businessProcessSpecification(businessProcess));
        }

        if (qualified != null) {
            specifications.add(ErpQualificationService.qualifiedSpecification(qualified));
        }

        if (specifications.isEmpty()) {
            return incidentRepository.findAll(DEFAULT_INCIDENT_SORT);
        }

        return incidentRepository.findAll(Specification.allOf(specifications), DEFAULT_INCIDENT_SORT);
    }

    // Consulter les incidents affectés à un technicien (404 si technicien inexistant)
    @Transactional(readOnly = true)
    public List<Incident> getIncidentsAssignedToTechnician(
            Long technicianId,
            IncidentStatus status) {

        technicianService.getTechnicianById(technicianId);

        if (status != null) {
            return incidentRepository.findByAssignedTechnicianIdAndStatusOrderByDetectedAtDesc(
                    technicianId, status);
        }

        return incidentRepository.findByAssignedTechnicianIdOrderByDetectedAtDesc(technicianId);
    }

    // Récupérer un incident par son identifiant
    @Transactional(readOnly = true)
    public Incident getIncidentById(Long id) {
        return incidentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Incident introuvable avec l'identifiant : " + id
                ));
    }

    // Affecter ou réaffecter un incident à un technicien actif (sans modifier le statut)
    @Transactional
    public Incident assignIncident(
            Long id,
            Long technicianId,
            String performedBy,
            String comment) {

        Incident incident = getIncidentById(id);

        if (incident.getStatus() == IncidentStatus.CLOSED) {
            throw new IllegalArgumentException(
                    "Impossible d'affecter un incident déjà clôturé"
            );
        }

        Technician targetTechnician = technicianService.getActiveTechnicianById(technicianId);
        Technician previousTechnician = incident.getAssignedTechnician();

        // Éviter un doublon d'événement si l'incident est déjà affecté au même technicien
        if (previousTechnician != null
                && previousTechnician.getId().equals(targetTechnician.getId())) {
            return incident;
        }

        incident.setAssignedTechnician(targetTechnician);
        incident.setAssignedAt(LocalDateTime.now());

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordAssignment(
                savedIncident,
                previousTechnician,
                targetTechnician,
                performedBy,
                comment
        );

        return savedIncident;
    }

    // Modifier la priorité d'un incident avec traçabilité dans l'historique
    @Transactional
    public Incident updateIncidentPriority(
            Long id,
            IncidentPriority priority,
            String performedBy,
            String comment) {

        if (priority == null) {
            throw new IllegalArgumentException("La priorité est obligatoire");
        }

        Incident incident = getIncidentById(id);
        IncidentPriority oldPriority = incident.getPriority();

        // Éviter un doublon d'événement si la priorité ne change pas
        if (oldPriority == priority) {
            return incident;
        }

        incident.setPriority(priority);

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordPriorityChange(
                savedIncident,
                oldPriority,
                priority,
                performedBy,
                comment
        );

        return savedIncident;
    }

    // Modifier le statut d'un incident
    @Transactional
    public Incident updateIncidentStatus(Long id, IncidentStatus status) {
        return updateIncidentStatus(id, status, null, null);
    }

    // Modifier le statut d'un incident avec contrôle de transition et traçabilité
    @Transactional
    public Incident updateIncidentStatus(
            Long id,
            IncidentStatus status,
            String performedBy,
            String comment) {

        Incident incident = getIncidentById(id);
        IncidentStatus oldStatus = incident.getStatus();

        // Aucun changement réel : éviter les doublons d'événements dans l'historique
        if (oldStatus == status) {
            return incident;
        }

        validateStatusTransition(oldStatus, status);

        incident.setStatus(status);

        if (status == IncidentStatus.RESOLVED) {
            incident.setResolvedAt(LocalDateTime.now());
        } else if (oldStatus == IncidentStatus.RESOLVED && status == IncidentStatus.IN_PROGRESS) {
            // Réouverture d'un incident résolu : la date de résolution est réinitialisée
            incident.setResolvedAt(null);
        }

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordStatusChange(
                savedIncident,
                oldStatus,
                status,
                performedBy,
                comment
        );

        return savedIncident;
    }

    // Contrôle la cohérence des transitions entre les 4 statuts existants
    private void validateStatusTransition(IncidentStatus from, IncidentStatus to) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("Le statut de l'incident est obligatoire");
        }

        if (from == IncidentStatus.CLOSED) {
            throw new InvalidStatusTransitionException(
                    "Transition de statut invalide : un incident clôturé (CLOSED) ne peut plus changer de statut"
            );
        }

        if (to == IncidentStatus.NEW) {
            throw new InvalidStatusTransitionException(
                    "Transition de statut invalide de " + from + " vers NEW"
            );
        }
    }

    // Supprimer un incident
    @Transactional
    public void deleteIncident(Long id) {
        deleteIncident(id, null, null);
    }

    // Supprimer un incident tout en conservant une trace durable dans l'historique
    @Transactional
    public void deleteIncident(Long id, String performedBy, String comment) {

        Incident incident = getIncidentById(id);
        Long incidentId = incident.getId();
        String oldStatus = incident.getStatus() != null ? incident.getStatus().name() : null;
        String title = incident.getTitle();

        // Supprimer les interventions liées et détacher l'historique pour éviter toute violation FK
        incidentInterventionRepository.deleteByIncidentId(incidentId);
        incidentHistoryService.detachHistoryForIncident(incidentId);

        incidentRepository.deleteById(incidentId);
        incidentRepository.flush();

        incidentHistoryService.recordDeletion(
                incidentId,
                oldStatus,
                title,
                performedBy,
                comment
        );
    }

    // Résoudre automatiquement uniquement les incidents NEW d'un service rétabli :
    // un incident IN_PROGRESS pris en charge par un technicien n'est jamais résolu automatiquement
    @Transactional
    public void resolveAutomaticIncident(String affectedService) {
        resolveAutomaticIncident(affectedService, null);
    }

    // Résoudre automatiquement uniquement les incidents NEW correspondant au couple (service + type d'anomalie)
    @Transactional
    public void resolveAutomaticIncident(String affectedService, String anomalyType) {

        List<IncidentStatus> resolvableStatuses = List.of(IncidentStatus.NEW);
        List<Incident> incidents = new ArrayList<>();

        if (anomalyType == null || anomalyType.isBlank()) {
            incidents.addAll(incidentRepository.findByAffectedServiceAndStatusIn(
                    affectedService, resolvableStatuses));
        } else {
            incidents.addAll(incidentRepository.findByAffectedServiceAndAnomalyTypeAndStatusIn(
                    affectedService, anomalyType, resolvableStatuses));
            if (isLegacyPrimaryAnomaly(anomalyType)) {
                incidents.addAll(incidentRepository.findByAffectedServiceAndAnomalyTypeIsNullAndStatusIn(
                        affectedService, resolvableStatuses));
            }
        }

        for (Incident incident : incidents) {

            if (incident.getStatus() != IncidentStatus.NEW) {
                continue;
            }

            IncidentStatus oldStatus = incident.getStatus();

            incident.setStatus(IncidentStatus.RESOLVED);
            incident.setResolvedAt(LocalDateTime.now());

            Incident savedIncident = incidentRepository.save(incident);

            String comment = anomalyType != null
                    ? "Résolution automatique AIOps [" + anomalyType + "] : retour à la normale détecté"
                    : null;
            incidentHistoryService.recordAutoResolution(savedIncident, oldStatus, comment);
        }
    }

    // Liste les clés d'entités métier ayant un incident NEW ouvert pour un type d'anomalie donné
    // (les incidents IN_PROGRESS sont volontairement exclus pour ne jamais être auto-résolus)
    @Transactional(readOnly = true)
    public List<String> findResolvableEntityAnomalyKeys(String anomalyType) {
        if (anomalyType == null || anomalyType.isBlank()) {
            return List.of();
        }
        return incidentRepository
                .findByAnomalyTypeAndAnomalyKeyIsNotNullAndStatusIn(
                        anomalyType, List.of(IncidentStatus.NEW))
                .stream()
                .map(Incident::getAnomalyKey)
                .filter(k -> k != null && !k.isBlank())
                .distinct()
                .toList();
    }

    // Résout automatiquement uniquement les incidents NEW correspondant à une clé d'entité métier précise
    @Transactional
    public void resolveAutomaticIncidentByKey(String anomalyKey, String anomalyType, String customComment) {
        if (anomalyKey == null || anomalyKey.isBlank()) {
            return;
        }

        List<Incident> incidents = incidentRepository.findByAnomalyKeyAndStatusIn(
                anomalyKey.trim(), List.of(IncidentStatus.NEW));

        for (Incident incident : incidents) {
            if (incident.getStatus() != IncidentStatus.NEW) {
                continue;
            }

            IncidentStatus oldStatus = incident.getStatus();
            incident.setStatus(IncidentStatus.RESOLVED);
            incident.setResolvedAt(LocalDateTime.now());

            Incident savedIncident = incidentRepository.save(incident);

            String comment = (customComment != null && !customComment.isBlank())
                    ? customComment
                    : "Résolution automatique AIOps [" + anomalyType + "] (" + anomalyKey + ") : retour à la normale détecté";
            incidentHistoryService.recordAutoResolution(savedIncident, oldStatus, comment);
        }
    }
}
