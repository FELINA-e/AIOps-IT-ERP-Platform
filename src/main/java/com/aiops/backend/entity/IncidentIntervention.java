package com.aiops.backend.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "incident_interventions",
        indexes = {
                @Index(name = "idx_intervention_incident_id", columnList = "incident_id"),
                @Index(name = "idx_intervention_technician_id", columnList = "technician_id"),
                @Index(name = "idx_intervention_at", columnList = "intervention_at")
        }
)
public class IncidentIntervention {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_id", nullable = false)
    private Incident incident;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "technician_id", nullable = false)
    private Technician technician;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String diagnosis;

    @Column(name = "actions_taken", nullable = false, columnDefinition = "TEXT")
    private String actionsTaken;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String report;

    @Column(name = "performed_by", nullable = false, length = 100)
    private String performedBy;

    @Column(name = "intervention_at", nullable = false)
    private LocalDateTime interventionAt;

    public IncidentIntervention() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Incident getIncident() {
        return incident;
    }

    public void setIncident(Incident incident) {
        this.incident = incident;
    }

    public Technician getTechnician() {
        return technician;
    }

    public void setTechnician(Technician technician) {
        this.technician = technician;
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

    public String getReport() {
        return report;
    }

    public void setReport(String report) {
        this.report = report;
    }

    public String getPerformedBy() {
        return performedBy;
    }

    public void setPerformedBy(String performedBy) {
        this.performedBy = performedBy;
    }

    public LocalDateTime getInterventionAt() {
        return interventionAt;
    }

    public void setInterventionAt(LocalDateTime interventionAt) {
        this.interventionAt = interventionAt;
    }
}
