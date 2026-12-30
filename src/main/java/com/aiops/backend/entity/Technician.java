package com.aiops.backend.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Entity
@Table(name = "technicians")
public class Technician {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank(message = "Le nom du technicien est obligatoire")
    @Size(max = 100, message = "Le nom du technicien ne doit pas dépasser 100 caractères")
    @Column(nullable = false, length = 100)
    private String name;

    @NotBlank(message = "L'email du technicien est obligatoire")
    @Email(message = "L'email du technicien est invalide")
    @Size(max = 150, message = "L'email du technicien ne doit pas dépasser 150 caractères")
    @Column(nullable = false, unique = true, length = 150)
    private String email;

    @Column(nullable = false)
    private boolean active = true;

    public Technician() {
    }

    public Technician(String name, String email, boolean active) {
        this.name = name;
        this.email = email;
        this.active = active;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }
}
