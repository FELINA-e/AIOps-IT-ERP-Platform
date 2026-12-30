package com.aiops.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
// Désactivable via aiops.monitoring.enabled=false (actif par défaut)
@ConditionalOnProperty(
        name = "aiops.monitoring.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class MonitoringScheduler {

    private static final Logger logger =
            LoggerFactory.getLogger(MonitoringScheduler.class);

    private final AnomalyDetectionService anomalyDetectionService;

    public MonitoringScheduler(
            AnomalyDetectionService anomalyDetectionService) {
        this.anomalyDetectionService = anomalyDetectionService;
    }

    // Fréquence de supervision configurable via aiops.monitoring.fixed-delay-ms (30s par défaut)
    @Scheduled(fixedDelayString = "${aiops.monitoring.fixed-delay-ms:30000}")
    public void monitorSystem() {

        try {
            logger.info("Starting automatic anomaly detection...");

            var anomalies =
                    anomalyDetectionService.detectAnomalies();

            if (anomalies.isEmpty()) {
                logger.info("Monitoring completed: no anomalies detected.");
            } else {
                logger.warn(
                        "Monitoring completed: {} anomalies detected.",
                        anomalies.size()
                );
            }

        } catch (Exception e) {
            logger.error("Automatic monitoring failed.", e);
        }
    }
}
