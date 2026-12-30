package com.aiops.backend.service;

import com.aiops.backend.dto.ErpIncidentSummaryResponse;
import com.aiops.backend.dto.ErpQualificationRequest;
import com.aiops.backend.dto.ErpQualificationResponse;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.ErpModule;
import com.aiops.backend.exception.InvalidStatusTransitionException;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.IncidentRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// Service gérant la qualification ERP et les vues métier du Consultant ERP
@Service
public class ErpQualificationService {

    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "detectedAt", "id");

    private final IncidentRepository incidentRepository;
    private final IncidentHistoryService incidentHistoryService;

    public ErpQualificationService(
            IncidentRepository incidentRepository,
            IncidentHistoryService incidentHistoryService) {

        this.incidentRepository = incidentRepository;
        this.incidentHistoryService = incidentHistoryService;
    }

    // Qualification ERP initiale d'un incident (refuse si déjà qualifié : utiliser PUT pour modifier)
    @Transactional
    public ErpQualificationResponse qualifyIncident(Long incidentId, ErpQualificationRequest request) {
        Incident incident = findIncidentOrThrow(incidentId);

        if (incident.getErpQualifiedAt() != null) {
            throw new InvalidStatusTransitionException(
                    "L'incident " + incidentId
                            + " possède déjà une qualification ERP. Utilisez PUT pour la modifier."
            );
        }

        return applyQualification(incident, request, false);
    }

    // Modification d'une qualification ERP existante (ou qualification si encore non qualifié)
    @Transactional
    public ErpQualificationResponse updateQualification(Long incidentId, ErpQualificationRequest request) {
        Incident incident = findIncidentOrThrow(incidentId);
        boolean previouslyQualified = incident.getErpQualifiedAt() != null;

        return applyQualification(incident, request, previouslyQualified);
    }

    // Consultation de la qualification ERP d'un incident (y compris s'il n'est pas encore qualifié)
    @Transactional(readOnly = true)
    public ErpQualificationResponse getQualification(Long incidentId) {
        Incident incident = findIncidentOrThrow(incidentId);
        return ErpQualificationResponse.fromEntity(incident);
    }

    // Liste les incidents qui n'ont pas encore reçu une qualification ERP définitive
    @Transactional(readOnly = true)
    public List<ErpIncidentSummaryResponse> getUnqualifiedIncidents() {
        return incidentRepository.findAll(qualifiedSpecification(false), DEFAULT_SORT)
                .stream()
                .map(ErpIncidentSummaryResponse::fromEntity)
                .toList();
    }

    // Vue Consultant ERP filtrée par module ERP, processus métier et/ou état de qualification
    @Transactional(readOnly = true)
    public List<ErpIncidentSummaryResponse> getIncidentsByErpCriteria(
            String erpModule,
            String businessProcess,
            Boolean qualified) {

        List<Specification<Incident>> specifications = new ArrayList<>();

        if (erpModule != null && !erpModule.isBlank()) {
            specifications.add(erpModuleSpecification(erpModule));
        }

        if (businessProcess != null && !businessProcess.isBlank()) {
            specifications.add(businessProcessSpecification(businessProcess));
        }

        if (qualified != null) {
            specifications.add(qualifiedSpecification(qualified));
        }

        List<Incident> incidents = specifications.isEmpty()
                ? incidentRepository.findAll(DEFAULT_SORT)
                : incidentRepository.findAll(Specification.allOf(specifications), DEFAULT_SORT);

        return incidents.stream()
                .map(ErpIncidentSummaryResponse::fromEntity)
                .toList();
    }

    // Prédicat JPA partagé pour le filtrage par module ERP (valide le module -> 400 si invalide)
    public static Specification<Incident> erpModuleSpecification(String erpModule) {
        ErpModule parsedModule = ErpModule.fromValue(erpModule);

        if (parsedModule == ErpModule.NON_DETERMINE) {
            return (root, query, cb) -> cb.or(
                    cb.isNull(root.get("erpModule")),
                    cb.equal(cb.trim(root.get("erpModule")), ""),
                    cb.equal(cb.upper(root.get("erpModule")), ErpModule.NON_DETERMINE.name())
            );
        }

        return (root, query, cb) ->
                cb.equal(cb.upper(root.get("erpModule")), parsedModule.name());
    }

    // Prédicat JPA partagé pour la recherche par processus métier (insensible à la casse)
    public static Specification<Incident> businessProcessSpecification(String businessProcess) {
        String pattern = "%" + businessProcess.trim().toLowerCase() + "%";
        return (root, query, cb) -> cb.and(
                cb.isNotNull(root.get("businessProcess")),
                cb.like(cb.lower(root.get("businessProcess")), pattern)
        );
    }

    // Prédicat JPA partagé pour filtrer les incidents qualifiés vs non encore qualifiés
    public static Specification<Incident> qualifiedSpecification(boolean qualified) {
        if (qualified) {
            return (root, query, cb) -> cb.and(
                    cb.isNotNull(root.get("erpQualifiedAt")),
                    cb.isNotNull(root.get("erpModule")),
                    cb.notEqual(cb.trim(root.get("erpModule")), ""),
                    cb.notEqual(cb.upper(root.get("erpModule")), ErpModule.NON_DETERMINE.name())
            );
        }

        return (root, query, cb) -> cb.or(
                cb.isNull(root.get("erpQualifiedAt")),
                cb.isNull(root.get("erpModule")),
                cb.equal(cb.trim(root.get("erpModule")), ""),
                cb.equal(cb.upper(root.get("erpModule")), ErpModule.NON_DETERMINE.name())
        );
    }

    private ErpQualificationResponse applyQualification(
            Incident incident,
            ErpQualificationRequest request,
            boolean previouslyQualified) {

        ErpModule targetModule = ErpModule.fromValue(request.erpModule());
        String normalizedProcess = normalizeOptional(request.businessProcess());

        if (targetModule.requiresBusinessProcess() && normalizedProcess == null) {
            throw new IllegalArgumentException(
                    "Le processus métier est obligatoire pour le module ERP " + targetModule.name()
            );
        }

        String normalizedImpact = request.businessImpact().trim();
        BusinessCriticality targetCriticality = request.businessCriticality();
        String normalizedJustification = request.justification().trim();
        String normalizedActor = request.performedBy().trim();

        // Éviter un doublon d'événement si une qualification existante est strictement identique
        if (previouslyQualified
                && Objects.equals(incident.getErpModule(), targetModule.name())
                && Objects.equals(incident.getBusinessProcess(), normalizedProcess)
                && Objects.equals(incident.getBusinessImpact(), normalizedImpact)
                && incident.getBusinessCriticality() == targetCriticality
                && Objects.equals(incident.getErpQualificationJustification(), normalizedJustification)) {

            return ErpQualificationResponse.fromEntity(incident);
        }

        // Capturer l'état ERP précédent pour la traçabilité
        String oldModule = incident.getErpModule();
        String oldProcess = incident.getBusinessProcess();
        String oldImpact = incident.getBusinessImpact();
        BusinessCriticality oldCriticality = incident.getBusinessCriticality();
        String oldJustification = incident.getErpQualificationJustification();

        // La qualification ERP ne modifie jamais la sévérité technique ni la priorité
        incident.setErpModule(targetModule.name());
        incident.setBusinessProcess(normalizedProcess);
        incident.setBusinessImpact(normalizedImpact);
        incident.setBusinessCriticality(targetCriticality);
        incident.setErpQualificationJustification(normalizedJustification);
        incident.setErpQualifiedAt(LocalDateTime.now());
        incident.setErpQualifiedBy(normalizedActor);

        Incident savedIncident = incidentRepository.save(incident);

        incidentHistoryService.recordErpQualification(
                savedIncident,
                previouslyQualified,
                oldModule,
                oldProcess,
                oldImpact,
                oldCriticality,
                oldJustification,
                normalizedActor
        );

        return ErpQualificationResponse.fromEntity(savedIncident);
    }

    private Incident findIncidentOrThrow(Long incidentId) {
        return incidentRepository.findById(incidentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Incident introuvable avec l'identifiant : " + incidentId
                ));
    }

    private String normalizeOptional(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
