package com.aiops.backend.service;

import com.aiops.backend.entity.Incident;
import org.springframework.stereotype.Service;

@Service
public class ErpContextService {

    private static final String UNDETERMINED_PROCESS = "Processus non identifié";
    private static final String UNDETERMINED_IMPACT =
            "L'impact métier doit être évalué par un technicien.";

    // Contexte ERP par défaut (module, processus métier, impact métier)
    private record ErpContext(String module, String process, String impact) {
    }

    // Enrichit l'incident avec le contexte ERP sans écraser
    // les valeurs explicitement fournies dans la requête
    public void enrichIncident(Incident incident) {

        String providedModule = normalizeModule(incident.getErpModule());
        String service = incident.getAffectedService();

        ErpContext defaults;

        if (providedModule == null) {

            // Aucun module fourni : déduction à partir du service affecté
            if (service == null) {
                return;
            }

            defaults = contextForService(service);

        } else {

            // Module fourni : il est conservé, seuls les champs vides sont complétés
            ErpContext fromService =
                    service == null ? null : contextForService(service);

            defaults = fromService != null
                    && fromService.module().equals(providedModule)
                    ? fromService
                    : contextForModule(providedModule);
        }

        incident.setErpModule(defaults.module());

        if (isBlank(incident.getBusinessProcess())) {
            incident.setBusinessProcess(defaults.process());
        }

        if (isBlank(incident.getBusinessImpact())) {
            incident.setBusinessImpact(defaults.impact());
        }
    }

    // Correspondance service affecté -> contexte ERP
    private ErpContext contextForService(String service) {

        switch (service.toUpperCase()) {

            case "ODOO PURCHASE":
            case "PURCHASE":
            case "MM":
                return new ErpContext(
                        "MM",
                        "Gestion des achats",
                        "Impossibilité potentielle de créer ou traiter " +
                                "les commandes fournisseurs."
                );

            case "ODOO SALES":
            case "SALES":
            case "SD":
                return new ErpContext(
                        "SD",
                        "Gestion des ventes",
                        "Risque de retard dans le traitement des commandes " +
                                "clients et la livraison."
                );

            case "ODOO ACCOUNTING":
            case "ACCOUNTING":
            case "FI":
                return new ErpContext(
                        "FI",
                        "Gestion financière et comptable",
                        "Risque de blocage dans la validation des factures " +
                                "et le suivi comptable."
                );

            case "AIOPS BACKEND":
                return new ErpContext(
                        "TRANSVERSAL",
                        "Supervision de la plateforme",
                        "Indisponibilité potentielle des fonctions de " +
                                "supervision et de gestion des incidents."
                );

            case "CPU":
            case "SYSTEM CPU":
            case "JVM MEMORY":
            case "SYSTEM MEMORY":
                return new ErpContext(
                        "TRANSVERSAL",
                        "Performance du système ERP",
                        "Risque de ralentissement des opérations ERP " +
                                "et des traitements métier."
                );

            case "DISK SPACE":
                return new ErpContext(
                        "TRANSVERSAL",
                        "Stockage et capacité de l'infrastructure ERP",
                        "Risque de saturation disque empêchant les écritures " +
                                "en base de données et les journaux ERP."
                );

            case "ODOO 17":
            case "ODOO":
            case "ODOO ERP":
                return new ErpContext(
                        "TRANSVERSAL",
                        "Accès et disponibilité de l'ERP Odoo 17",
                        "Indisponibilité de l'ERP Odoo 17 impactant les opérations " +
                                "achats (MM), ventes (SD) et finance (FI)."
                );

            case "POSTGRESQL":
            case "POSTGRESQL ODOO":
            case "DATABASE":
                return new ErpContext(
                        "TRANSVERSAL",
                        "Base de données PostgreSQL ERP",
                        "Indisponibilité ou erreur de connexion à la base PostgreSQL " +
                                "bloquant les traitements ERP et la gestion des incidents."
                );

            default:
                return new ErpContext(
                        "NON_DETERMINE",
                        UNDETERMINED_PROCESS,
                        UNDETERMINED_IMPACT
                );
        }
    }

    // Contexte par défaut d'un module ERP explicitement fourni
    private ErpContext contextForModule(String module) {

        switch (module) {

            case "MM":
            case "SD":
            case "FI":
                return contextForService(module);

            default:
                return new ErpContext(
                        module,
                        UNDETERMINED_PROCESS,
                        UNDETERMINED_IMPACT
                );
        }
    }

    private String normalizeModule(String module) {

        if (isBlank(module)) {
            return null;
        }

        return module.trim().toUpperCase();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
