package com.aiops.backend.controller;

import com.aiops.backend.dto.TechnicianResponse;
import com.aiops.backend.service.TechnicianService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/technicians")
public class TechnicianController {

    private final TechnicianService technicianService;

    public TechnicianController(TechnicianService technicianService) {
        this.technicianService = technicianService;
    }

    // Liste les techniciens actifs par défaut (option includeInactive=true pour tout voir)
    @GetMapping
    public List<TechnicianResponse> getTechnicians(
            @RequestParam(defaultValue = "false") boolean includeInactive) {

        if (includeInactive) {
            return technicianService.getAllTechnicians();
        }

        return technicianService.getActiveTechnicians();
    }
}
