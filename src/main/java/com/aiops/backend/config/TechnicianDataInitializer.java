package com.aiops.backend.config;

import com.aiops.backend.service.TechnicianService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

// Initialise les techniciens de démonstration au démarrage de l'application (sans doublon)
@Component
@Order(1)
public class TechnicianDataInitializer implements ApplicationRunner {

    private final TechnicianService technicianService;

    public TechnicianDataInitializer(TechnicianService technicianService) {
        this.technicianService = technicianService;
    }

    @Override
    public void run(ApplicationArguments args) {
        technicianService.seedDefaultTechnicians();
    }
}
