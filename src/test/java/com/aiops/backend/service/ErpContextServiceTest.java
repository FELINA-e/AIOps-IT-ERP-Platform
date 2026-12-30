package com.aiops.backend.service;

import com.aiops.backend.entity.Incident;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// Tests unitaires de l'enrichissement ERP
class ErpContextServiceTest {

    private final ErpContextService erpContextService = new ErpContextService();

    private Incident incident(String service, String module, String process, String impact) {
        Incident incident = new Incident();
        incident.setAffectedService(service);
        incident.setErpModule(module);
        incident.setBusinessProcess(process);
        incident.setBusinessImpact(impact);
        return incident;
    }

    @Test
    void deducesContextFromServiceWhenNothingProvided() {
        Incident incident = incident("Odoo Sales", null, null, null);

        erpContextService.enrichIncident(incident);

        assertThat(incident.getErpModule()).isEqualTo("SD");
        assertThat(incident.getBusinessProcess()).isEqualTo("Gestion des ventes");
        assertThat(incident.getBusinessImpact()).isNotBlank();
    }

    @Test
    void automaticIncidentsKeepTheirExistingMapping() {
        Incident cpu = incident("CPU", null, null, null);
        Incident backend = incident("AIops Backend", null, null, null);
        Incident unknown = incident("Service inconnu", null, null, null);

        erpContextService.enrichIncident(cpu);
        erpContextService.enrichIncident(backend);
        erpContextService.enrichIncident(unknown);

        assertThat(cpu.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(cpu.getBusinessProcess()).isEqualTo("Performance du système ERP");
        assertThat(backend.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(backend.getBusinessProcess()).isEqualTo("Supervision de la plateforme");
        assertThat(unknown.getErpModule()).isEqualTo("NON_DETERMINE");
    }

    @Test
    void keepsExplicitlyProvidedContext() {
        Incident incident = incident(
                "Service inconnu", "FI", "Clôture mensuelle", "Retard de clôture");

        erpContextService.enrichIncident(incident);

        assertThat(incident.getErpModule()).isEqualTo("FI");
        assertThat(incident.getBusinessProcess()).isEqualTo("Clôture mensuelle");
        assertThat(incident.getBusinessImpact()).isEqualTo("Retard de clôture");
    }

    @Test
    void providedModuleWinsOverServiceAndMissingFieldsAreCompleted() {
        Incident incident = incident("Odoo Sales", "mm", null, "  ");

        erpContextService.enrichIncident(incident);

        assertThat(incident.getErpModule()).isEqualTo("MM");
        assertThat(incident.getBusinessProcess()).isEqualTo("Gestion des achats");
        assertThat(incident.getBusinessImpact()).isNotBlank();
    }

    @Test
    void providedProcessIsKeptWhenModuleIsDeduced() {
        Incident incident = incident("Odoo Accounting", null, "Facturation", null);

        erpContextService.enrichIncident(incident);

        assertThat(incident.getErpModule()).isEqualTo("FI");
        assertThat(incident.getBusinessProcess()).isEqualTo("Facturation");
        assertThat(incident.getBusinessImpact()).isNotBlank();
    }

    @Test
    void leavesIncidentUntouchedWithoutServiceAndContext() {
        Incident incident = incident(null, null, null, null);

        erpContextService.enrichIncident(incident);

        assertThat(incident.getErpModule()).isNull();
        assertThat(incident.getBusinessProcess()).isNull();
    }

    @Test
    void deducesTransversalContextForOdoo17AndPostgresql() {
        Incident odoo = incident("Odoo 17", null, null, null);
        Incident postgres = incident("PostgreSQL", null, null, null);

        erpContextService.enrichIncident(odoo);
        erpContextService.enrichIncident(postgres);

        assertThat(odoo.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(odoo.getBusinessProcess()).contains("Odoo 17");
        assertThat(odoo.getBusinessImpact()).isNotBlank();

        assertThat(postgres.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(postgres.getBusinessProcess()).contains("PostgreSQL");
        assertThat(postgres.getBusinessImpact()).isNotBlank();
    }

    @Test
    void deducesTransversalContextForSystemCpuMemoryAndDiskSpace() {
        Incident sysCpu = incident("System CPU", null, null, null);
        Incident sysMem = incident("System Memory", null, null, null);
        Incident disk = incident("Disk Space", null, null, null);

        erpContextService.enrichIncident(sysCpu);
        erpContextService.enrichIncident(sysMem);
        erpContextService.enrichIncident(disk);

        assertThat(sysCpu.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(sysMem.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(disk.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(disk.getBusinessProcess()).contains("Stockage");
    }
}
