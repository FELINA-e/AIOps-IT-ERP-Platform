package com.aiops.backend.controller;

import com.aiops.backend.dto.ErpIncidentSummaryResponse;
import com.aiops.backend.dto.ErpQualificationRequest;
import com.aiops.backend.dto.ErpQualificationResponse;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.security.AuthenticatedUser;
import com.aiops.backend.service.ErpQualificationService;
import com.aiops.backend.service.IncidentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// Contrôleur dédié à la qualification ERP et aux vues métier du Consultant ERP
@RestController
@RequestMapping("/api/incidents")
public class ErpQualificationController {

    private final ErpQualificationService erpQualificationService;
    private final IncidentService incidentService;

    public ErpQualificationController(
            ErpQualificationService erpQualificationService,
            IncidentService incidentService) {
        this.erpQualificationService = erpQualificationService;
        this.incidentService = incidentService;
    }

    // Qualifier un incident ERP (première qualification)
    @PostMapping("/{id}/erp-qualification")
    @ResponseStatus(HttpStatus.CREATED)
    public ErpQualificationResponse qualifyIncident(
            @PathVariable Long id,
            @Valid @RequestBody ErpQualificationRequest request) {

        return erpQualificationService.qualifyIncident(id, request);
    }

    // Modifier une qualification ERP existante (ou qualifier si non encore qualifié)
    @PutMapping("/{id}/erp-qualification")
    public ErpQualificationResponse updateQualification(
            @PathVariable Long id,
            @Valid @RequestBody ErpQualificationRequest request) {

        return erpQualificationService.updateQualification(id, request);
    }

    // Consulter la qualification ERP d'un incident (un technicien ne peut voir que ses incidents affectés)
    @GetMapping("/{id}/erp-qualification")
    public ErpQualificationResponse getQualification(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            Incident incident = incidentService.getIncidentById(id);
            if (currentUser.technicianId() == null
                    || incident.getAssignedTechnician() == null
                    || !currentUser.technicianId().equals(incident.getAssignedTechnician().getId())) {
                throw new AccessDeniedException(
                        "Accès refusé : cet incident ne vous est pas affecté");
            }
        }
        return erpQualificationService.getQualification(id);
    }

    // Lister les incidents non encore qualifiés ERP (DTO dédié)
    @GetMapping("/unqualified")
    public List<ErpIncidentSummaryResponse> getUnqualifiedIncidents() {
        return erpQualificationService.getUnqualifiedIncidents();
    }

    // Consulter les incidents filtrés par module ERP, processus métier et/ou état de qualification
    @GetMapping("/erp")
    public List<ErpIncidentSummaryResponse> getErpIncidents(
            @RequestParam(required = false) String erpModule,
            @RequestParam(required = false) String businessProcess,
            @RequestParam(required = false) Boolean qualified) {

        return erpQualificationService.getIncidentsByErpCriteria(
                erpModule,
                businessProcess,
                qualified
        );
    }
}
