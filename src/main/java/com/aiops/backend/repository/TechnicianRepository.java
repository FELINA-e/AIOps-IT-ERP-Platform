package com.aiops.backend.repository;

import com.aiops.backend.entity.Technician;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TechnicianRepository extends JpaRepository<Technician, Long> {

    // Techniciens actifs triés par nom
    List<Technician> findByActiveTrueOrderByNameAsc();

    // Tous les techniciens triés par nom
    List<Technician> findAllByOrderByNameAsc();

    Optional<Technician> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
}
