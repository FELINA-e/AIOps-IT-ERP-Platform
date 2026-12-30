package com.aiops.backend.controller;

import com.aiops.backend.dto.AssignIncidentRequest;
import com.aiops.backend.dto.CreateInterventionRequest;
import com.aiops.backend.dto.IncidentHistoryResponse;
import com.aiops.backend.dto.InterventionResponse;
import com.aiops.backend.dto.ResolveIncidentRequest;
import com.aiops.backend.dto.TakeChargeRequest;
import com.aiops.backend.dto.UpdatePriorityRequest;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.security.AuthenticatedUser;
import com.aiops.backend.service.IncidentHistoryService;
import com.aiops.backend.service.IncidentInterventionService;
import com.aiops.backend.service.IncidentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService incidentService;
    private final IncidentHistoryService incidentHistoryService;
    private final IncidentInterventionService incidentInterventionService;

    public IncidentController(
            IncidentService incidentService,
            IncidentHistoryService incidentHistoryService,
            IncidentInterventionService incidentInterventionService) {

        this.incidentService = incidentService;
        this.incidentHistoryService = incidentHistoryService;
        this.incidentInterventionService = incidentInterventionService;
    }

    // Créer un incident manuellement (Responsable IT)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Incident createIncident(
            @Valid @RequestBody Incident incident,
            @RequestParam(required = false) String performedBy,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        return incidentService.createIncident(incident, resolveOptionalActor(performedBy, currentUser));
    }

    // Récupérer les incidents (avec filtres backend facultatifs ; restreint aux siens pour un technicien)
    @GetMapping
    public List<Incident> getAllIncidents(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) IncidentPriority priority,
            @RequestParam(required = false) String erpModule,
            @RequestParam(required = false) Long technicianId,
            @RequestParam(required = false) String businessProcess,
            @RequestParam(required = false) Boolean qualified,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        Long effectiveTechnicianId = technicianId;
        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            if (currentUser.technicianId() == null) {
                throw new AccessDeniedException("Aucun profil technicien associé à ce compte");
            }
            if (technicianId != null && !technicianId.equals(currentUser.technicianId())) {
                throw new AccessDeniedException(
                        "Accès refusé : vous ne pouvez consulter que vos propres incidents affectés");
            }
            effectiveTechnicianId = currentUser.technicianId();
        }

        return incidentService.getIncidents(
                status, priority, erpModule, effectiveTechnicianId, businessProcess, qualified);
    }

    // Consulter les incidents affectés au technicien connecté (identité dérivée du JWT)
    @GetMapping("/assigned/me")
    public List<Incident> getMyAssignedIncidents(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(required = false) IncidentStatus status) {

        if (currentUser == null || currentUser.technicianId() == null) {
            throw new AccessDeniedException("Aucun profil technicien lié à ce compte");
        }

        return incidentService.getIncidentsAssignedToTechnician(currentUser.technicianId(), status);
    }

    // Consulter les incidents affectés à un technicien (un technicien ne peut voir que les siens)
    @GetMapping("/assigned/{technicianId}")
    public List<Incident> getAssignedIncidents(
            @PathVariable Long technicianId,
            @RequestParam(required = false) IncidentStatus status,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        if (currentUser != null
                && currentUser.hasRole(UserRole.TECHNICIEN_IT)
                && !technicianId.equals(currentUser.technicianId())) {
            throw new AccessDeniedException(
                    "Accès refusé : vous ne pouvez consulter que vos propres incidents affectés");
        }

        return incidentService.getIncidentsAssignedToTechnician(technicianId, status);
    }

    // Récupérer un incident par son identifiant (un technicien ne peut consulter que ses incidents affectés)
    @GetMapping("/{id}")
    public Incident getIncidentById(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        Incident incident = incidentService.getIncidentById(id);
        enforceTechnicianReadAccess(incident, currentUser);
        return incident;
    }

    // Consulter l'historique d'un incident du plus récent au plus ancien
    @GetMapping("/{id}/history")
    public List<IncidentHistoryResponse> getIncidentHistory(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            enforceTechnicianReadAccess(incidentService.getIncidentById(id), currentUser);
        }
        return incidentHistoryService.getHistoryForIncident(id);
    }

    // Affecter ou réaffecter un incident à un technicien actif (Responsable IT)
    @PatchMapping("/{id}/assign")
    public Incident assignIncident(
            @PathVariable Long id,
            @Valid @RequestBody AssignIncidentRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        return incidentService.assignIncident(
                id,
                request.technicianId(),
                resolveActor(request.performedBy(), currentUser),
                request.comment()
        );
    }

    // Démarrer la prise en charge d'un incident affecté (NEW -> IN_PROGRESS, Technicien IT)
    @PatchMapping("/{id}/take-charge")
    public Incident takeIncidentInCharge(
            @PathVariable Long id,
            @Valid @RequestBody TakeChargeRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        Long technicianId = resolveAuthorizedTechnicianId(currentUser, request.technicianId());
        String actor = resolveTechnicianActor(currentUser, request.performedBy());

        return incidentInterventionService.takeIncidentInCharge(
                id,
                technicianId,
                actor,
                request.comment()
        );
    }

    // Enregistrer une intervention technique sur un incident en cours (Technicien IT)
    @PostMapping("/{id}/interventions")
    @ResponseStatus(HttpStatus.CREATED)
    public InterventionResponse addIntervention(
            @PathVariable Long id,
            @Valid @RequestBody CreateInterventionRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        Long technicianId = resolveAuthorizedTechnicianId(currentUser, request.technicianId());
        String actor = resolveTechnicianActor(currentUser, request.performedBy());

        return incidentInterventionService.addIntervention(
                id,
                technicianId,
                request.diagnosis(),
                request.actionsTaken(),
                request.report(),
                actor
        );
    }

    // Consulter l'historique des interventions d'un incident
    @GetMapping("/{id}/interventions")
    public List<InterventionResponse> getIncidentInterventions(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            enforceTechnicianReadAccess(incidentService.getIncidentById(id), currentUser);
        }
        return incidentInterventionService.getInterventionsForIncident(id);
    }

    // Terminer le traitement et résoudre un incident pris en charge (Technicien IT)
    @PatchMapping("/{id}/resolve")
    public Incident resolveIncident(
            @PathVariable Long id,
            @Valid @RequestBody ResolveIncidentRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        Long technicianId = resolveAuthorizedTechnicianId(currentUser, request.technicianId());
        String actor = resolveTechnicianActor(currentUser, request.performedBy());

        return incidentInterventionService.resolveIncident(
                id,
                technicianId,
                request.diagnosis(),
                request.actionsTaken(),
                request.resolutionReport(),
                actor
        );
    }

    // Modifier la priorité d'un incident (Responsable IT)
    @PatchMapping("/{id}/priority")
    public Incident updateIncidentPriority(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        return incidentService.updateIncidentPriority(
                id,
                request.priority(),
                resolveActor(request.performedBy(), currentUser),
                request.comment()
        );
    }

    // Modifier le statut d'un incident (Responsable IT)
    @PatchMapping("/{id}/status")
    public Incident updateIncidentStatus(
            @PathVariable Long id,
            @RequestParam IncidentStatus status,
            @RequestParam(required = false) String performedBy,
            @RequestParam(required = false) String comment,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        return incidentService.updateIncidentStatus(
                id, status, resolveOptionalActor(performedBy, currentUser), comment);
    }

    // Supprimer un incident (Responsable IT)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteIncident(
            @PathVariable Long id,
            @RequestParam(required = false) String performedBy,
            @RequestParam(required = false) String comment,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {

        incidentService.deleteIncident(id, resolveOptionalActor(performedBy, currentUser), comment);
    }

    // Empêche un technicien connecté de consulter les détails d'un incident qui ne lui est pas affecté
    private void enforceTechnicianReadAccess(Incident incident, AuthenticatedUser currentUser) {
        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            if (currentUser.technicianId() == null
                    || incident.getAssignedTechnician() == null
                    || !currentUser.technicianId().equals(incident.getAssignedTechnician().getId())) {
                throw new AccessDeniedException(
                        "Accès refusé : cet incident ne vous est pas affecté");
            }
        }
    }

    // Empêche un technicien connecté d'usurper le technicianId d'un autre technicien
    private Long resolveAuthorizedTechnicianId(AuthenticatedUser currentUser, Long requestedTechnicianId) {
        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)) {
            if (currentUser.technicianId() == null) {
                throw new AccessDeniedException("Aucun profil technicien associé à ce compte");
            }
            if (requestedTechnicianId != null && !currentUser.technicianId().equals(requestedTechnicianId)) {
                throw new AccessDeniedException(
                        "Accès refusé : vous ne pouvez agir qu'avec votre propre profil technicien");
            }
            return currentUser.technicianId();
        }
        return requestedTechnicianId;
    }

    private String resolveTechnicianActor(AuthenticatedUser currentUser, String providedPerformedBy) {
        if (currentUser != null && currentUser.hasRole(UserRole.TECHNICIEN_IT)
                && currentUser.fullName() != null && !currentUser.fullName().isBlank()) {
            return currentUser.fullName();
        }
        return providedPerformedBy;
    }

    private String resolveActor(String providedPerformedBy, AuthenticatedUser currentUser) {
        if (providedPerformedBy != null && !providedPerformedBy.isBlank()) {
            return providedPerformedBy;
        }
        return currentUser != null ? currentUser.fullName() : null;
    }

    private String resolveOptionalActor(String providedPerformedBy, AuthenticatedUser currentUser) {
        if (providedPerformedBy != null && !providedPerformedBy.isBlank()) {
            return providedPerformedBy;
        }
        return null;
    }
}
