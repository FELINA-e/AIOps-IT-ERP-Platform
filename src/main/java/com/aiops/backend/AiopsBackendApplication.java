package com.aiops.backend;

import com.aiops.backend.config.AnomalyDetectionProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(AnomalyDetectionProperties.class)
public class AiopsBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiopsBackendApplication.class, args);
    }

}
