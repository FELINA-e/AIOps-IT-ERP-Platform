package com.aiops.backend.entity;

import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.enums.IncidentPriority;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "incidents",
        indexes = {
                @Index(name = "idx_incidents_anomaly_key_status", columnList = "anomaly_key, status")
        }
)
public class Incident {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank(message = "Le titre est obligatoire")
    @Size(max = 255, message = "Le titre ne doit pas dépasser 255 caractères")
    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @NotNull(message = "La gravité est obligatoire")
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private IncidentSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private IncidentPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private IncidentStatus status;

    private String affectedService;

    @Column(name = "anomaly_type", length = 64)
    private String anomalyType;

    // Clé interne de déduplication par entité métier (ex : produit/orderpoint MM ou commande SD).
    // Masquée du contrat JSON public pour préserver intégralement la compatibilité API/React.
    @JsonIgnore
    @Column(name = "anomaly_key", length = 128)
    private String anomalyKey;

    @Column(nullable = false)
    private LocalDateTime detectedAt;

    private LocalDateTime resolvedAt;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "assigned_technician_id", nullable = true)
    private Technician assignedTechnician;

    @Column(name = "assigned_at")
    private LocalDateTime assignedAt;

    @Column(name = "taken_in_charge_at")
    private LocalDateTime takenInChargeAt;

    @Column(columnDefinition = "TEXT")
    private String diagnosis;

    @Column(name = "actions_taken", columnDefinition = "TEXT")
    private String actionsTaken;

    @Column(name = "resolution_report", columnDefinition = "TEXT")
    private String resolutionReport;

    public Incident() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public IncidentSeverity getSeverity() {
        return severity;
    }

    public void setSeverity(IncidentSeverity severity) {
        this.severity = severity;
    }

    public IncidentStatus getStatus() {
        return status;
    }

    public void setStatus(IncidentStatus status) {
        this.status = status;
    }

    public String getAffectedService() {
        return affectedService;
    }

    public void setAffectedService(String affectedService) {
        this.affectedService = affectedService;
    }

    public String getAnomalyType() {
        return anomalyType;
    }

    public void setAnomalyType(String anomalyType) {
        this.anomalyType = anomalyType;
    }

    public String getAnomalyKey() {
        return anomalyKey;
    }

    public void setAnomalyKey(String anomalyKey) {
        this.anomalyKey = anomalyKey;
    }
    @Size(max = 50, message = "Le module ERP ne doit pas dépasser 50 caractères")
    @Column(length = 50)
    private String erpModule;

    @Size(max = 150, message = "Le processus métier ne doit pas dépasser 150 caractères")
    @Column(length = 150)
    private String businessProcess;

    @Column(columnDefinition = "TEXT")
    private String businessImpact;

    @Enumerated(EnumType.STRING)
    @Column(name = "business_criticality", length = 30)
    private BusinessCriticality businessCriticality;

    @Column(name = "erp_qualification_justification", columnDefinition = "TEXT")
    private String erpQualificationJustification;

    @Column(name = "erp_qualified_at")
    private LocalDateTime erpQualifiedAt;

    @Column(name = "erp_qualified_by", length = 100)
    private String erpQualifiedBy;
    public LocalDateTime getDetectedAt() {
        return detectedAt;
    }

    public void setDetectedAt(LocalDateTime detectedAt) {
        this.detectedAt = detectedAt;
    }

    public LocalDateTime getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(LocalDateTime resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public String getErpModule() {
        return erpModule;
    }

    public void setErpModule(String erpModule) {
        this.erpModule = erpModule;
    }

    public String getBusinessProcess() {
        return businessProcess;
    }

    public void setBusinessProcess(String businessProcess) {
        this.businessProcess = businessProcess;
    }

    public String getBusinessImpact() {
        return businessImpact;
    }

    public void setBusinessImpact(String businessImpact) {
        this.businessImpact = businessImpact;
    }
    public IncidentPriority getPriority() {
        return priority;
    }

    public void setPriority(IncidentPriority priority) {
        this.priority = priority;
    }

    public Technician getAssignedTechnician() {
        return assignedTechnician;
    }

    public void setAssignedTechnician(Technician assignedTechnician) {
        this.assignedTechnician = assignedTechnician;
    }

    public LocalDateTime getAssignedAt() {
        return assignedAt;
    }

    public void setAssignedAt(LocalDateTime assignedAt) {
        this.assignedAt = assignedAt;
    }

    public LocalDateTime getTakenInChargeAt() {
        return takenInChargeAt;
    }

    public void setTakenInChargeAt(LocalDateTime takenInChargeAt) {
        this.takenInChargeAt = takenInChargeAt;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public void setDiagnosis(String diagnosis) {
        this.diagnosis = diagnosis;
    }

    public String getActionsTaken() {
        return actionsTaken;
    }

    public void setActionsTaken(String actionsTaken) {
        this.actionsTaken = actionsTaken;
    }

    public String getResolutionReport() {
        return resolutionReport;
    }

    public void setResolutionReport(String resolutionReport) {
        this.resolutionReport = resolutionReport;
    }

    public BusinessCriticality getBusinessCriticality() {
        return businessCriticality;
    }

    public void setBusinessCriticality(BusinessCriticality businessCriticality) {
        this.businessCriticality = businessCriticality;
    }

    public String getErpQualificationJustification() {
        return erpQualificationJustification;
    }

    public void setErpQualificationJustification(String erpQualificationJustification) {
        this.erpQualificationJustification = erpQualificationJustification;
    }

    public LocalDateTime getErpQualifiedAt() {
        return erpQualifiedAt;
    }

    public void setErpQualifiedAt(LocalDateTime erpQualifiedAt) {
        this.erpQualifiedAt = erpQualifiedAt;
    }

    public String getErpQualifiedBy() {
        return erpQualifiedBy;
    }

    public void setErpQualifiedBy(String erpQualifiedBy) {
        this.erpQualifiedBy = erpQualifiedBy;
    }
}
