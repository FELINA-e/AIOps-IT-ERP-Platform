package com.aiops.backend.service;

import com.aiops.backend.dto.TechnicianResponse;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.TechnicianRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class TechnicianService {

    private record DefaultTechnician(String name, String email) {
    }

    // Techniciens de démonstration initialisés de manière idempotente au démarrage
    private static final List<DefaultTechnician> DEFAULT_TECHNICIANS = List.of(
            new DefaultTechnician("Youssef Benali", "youssef.benali@aiops.local"),
            new DefaultTechnician("Salma El Idrissi", "salma.elidrissi@aiops.local"),
            new DefaultTechnician("Karim Mansouri", "karim.mansouri@aiops.local"),
            new DefaultTechnician("Nadia Berrada", "nadia.berrada@aiops.local")
    );

    private final TechnicianRepository technicianRepository;

    public TechnicianService(TechnicianRepository technicianRepository) {
        this.technicianRepository = technicianRepository;
    }

    // Retourne uniquement les techniciens actifs
    @Transactional(readOnly = true)
    public List<TechnicianResponse> getActiveTechnicians() {
        return technicianRepository.findByActiveTrueOrderByNameAsc()
                .stream()
                .map(TechnicianResponse::fromEntity)
                .toList();
    }

    // Retourne tous les techniciens (actifs et inactifs)
    @Transactional(readOnly = true)
    public List<TechnicianResponse> getAllTechnicians() {
        return technicianRepository.findAllByOrderByNameAsc()
                .stream()
                .map(TechnicianResponse::fromEntity)
                .toList();
    }

    // Récupère un technicien par identifiant ou lève une erreur 404
    @Transactional(readOnly = true)
    public Technician getTechnicianById(Long id) {
        return technicianRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Technicien introuvable avec l'identifiant : " + id
                ));
    }

    // Vérifie qu'un technicien existe et est actif avant affectation
    @Transactional(readOnly = true)
    public Technician getActiveTechnicianById(Long id) {
        Technician technician = getTechnicianById(id);

        if (!technician.isActive()) {
            throw new IllegalArgumentException(
                    "Opération refusée : le technicien '"
                            + technician.getName() + "' est inactif"
            );
        }

        return technician;
    }

    // Persiste les techniciens de démonstration sans jamais créer de doublons
    @Transactional
    public void seedDefaultTechnicians() {
        for (DefaultTechnician demo : DEFAULT_TECHNICIANS) {
            if (!technicianRepository.existsByEmailIgnoreCase(demo.email())) {
                technicianRepository.save(new Technician(demo.name(), demo.email(), true));
            }
        }
    }
}
