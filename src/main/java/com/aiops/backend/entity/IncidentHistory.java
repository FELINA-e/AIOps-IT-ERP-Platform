package com.aiops.backend.entity;

import com.aiops.backend.enums.HistoryAction;
import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "incident_history",
        indexes = {
                @Index(name = "idx_incident_history_incident_id", columnList = "incident_id"),
                @Index(name = "idx_incident_history_ref_id", columnList = "incident_reference_id"),
                @Index(name = "idx_incident_history_performed_at", columnList = "performed_at")
        }
)
public class IncidentHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Relation vers l'incident (mise à null lors d'une suppression pour conserver la trace)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "incident_id", nullable = true)
    private Incident incident;

    // Identifiant durable de l'incident concerné, conservé même après suppression
    @Column(name = "incident_reference_id", nullable = false)
    private Long incidentReferenceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private HistoryAction action;

    @Column(name = "old_value", columnDefinition = "TEXT")
    private String oldValue;

    @Column(name = "new_value", columnDefinition = "TEXT")
    private String newValue;

    @Column(columnDefinition = "TEXT")
    private String comment;

    @Column(name = "performed_by", nullable = false, length = 100)
    private String performedBy;

    @Column(name = "performed_at", nullable = false)
    private LocalDateTime performedAt;

    public IncidentHistory() {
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

    public Long getIncidentReferenceId() {
        return incidentReferenceId;
    }

    public void setIncidentReferenceId(Long incidentReferenceId) {
        this.incidentReferenceId = incidentReferenceId;
    }

    public HistoryAction getAction() {
        return action;
    }

    public void setAction(HistoryAction action) {
        this.action = action;
    }

    public String getOldValue() {
        return oldValue;
    }

    public void setOldValue(String oldValue) {
        this.oldValue = oldValue;
    }

    public String getNewValue() {
        return newValue;
    }

    public void setNewValue(String newValue) {
        this.newValue = newValue;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public String getPerformedBy() {
        return performedBy;
    }

    public void setPerformedBy(String performedBy) {
        this.performedBy = performedBy;
    }

    public LocalDateTime getPerformedAt() {
        return performedAt;
    }

    public void setPerformedAt(LocalDateTime performedAt) {
        this.performedAt = performedAt;
    }
}
