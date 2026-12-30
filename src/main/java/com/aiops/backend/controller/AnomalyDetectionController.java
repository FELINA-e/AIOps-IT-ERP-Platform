package com.aiops.backend.controller;

import com.aiops.backend.service.AnomalyDetectionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/anomalies")
public class AnomalyDetectionController {

    private final AnomalyDetectionService anomalyDetectionService;

    public AnomalyDetectionController(
            AnomalyDetectionService anomalyDetectionService) {
        this.anomalyDetectionService = anomalyDetectionService;
    }

    @GetMapping("/detect")
    public List<Map<String, Object>> detectAnomalies() {
        return anomalyDetectionService.detectAnomalies();
    }

    // Consultation en lecture seule des seuils configurés et des séries d'anomalies (protégé RESPONSABLE_IT)
    @GetMapping("/rules")
    public Map<String, Object> getRules() {
        return anomalyDetectionService.getRulesSummary();
    }
}
