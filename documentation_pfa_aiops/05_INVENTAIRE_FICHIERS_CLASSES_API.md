# 05 — Inventaire Exhaustif des Fichiers, Classes, API REST et Tests

> **Périmètre vérifié :** 67 classes Java principales + 19 classes de test (`aiops-backend`), 49 fichiers sources React (`aiops-frontend`), 3 piles Docker Compose (`aiops-monitoring`, `odoo-aiops-test`, `odoo-docker`). Aucun secret inclus.

---

## 1. Inventaire Backend Spring Boot (`C:\Users\DELL\IdeaProjects\aiops-backend`)

### 1.1 Configuration & Entrée (`src/main/java/com/aiops/backend/` et `src/main/resources/`)

| Classe / Fichier | Chemin relatif | Rôle & responsabilités | Dépendances / Appels clés |
|---|---|---|---|
| `AiopsBackendApplication` | `AiopsBackendApplication.java` | Point d'entrée (`@SpringBootApplication`, `@EnableScheduling`, `@EnableConfigurationProperties(AnomalyDetectionProperties.class)`) | Bootstrapping Spring Boot |
| `AnomalyDetectionProperties` | `config/AnomalyDetectionProperties.java` | 23 seuils/paramètres centralisés (`prefix = "aiops.anomaly"`), dont `consecutiveChecks=2`, `odooSalesDelayGraceMinutes=0`, `odooSalesCriticalDelayHours=48` | Injecté dans `AnomalyDetectionService` |
| `SecurityConfig` | `config/SecurityConfig.java` | `BCryptPasswordEncoder`, `SecurityFilterChain` stateless, 25 règles `authorizeHttpRequests`, handlers JSON `401`/`403` | Injecte `JwtAuthenticationFilter`, `ObjectMapper` |
| `CorsConfig` | `config/CorsConfig.java` | CORS pour `http://localhost:5173` sur `/api/**` (`GET,POST,PUT,PATCH,DELETE,OPTIONS`, expose `Authorization`) et `/actuator/**` (`GET,OPTIONS`) | Utilisé par `SecurityConfig` |
| `TechnicianDataInitializer` | `config/TechnicianDataInitializer.java` | `ApplicationRunner` `@Order(1)` : appelle `technicianService.seedDefaultTechnicians()` | Appelle `TechnicianService` |
| `AuthDataInitializer` | `config/AuthDataInitializer.java` | `ApplicationRunner` `@Order(2)` : appelle `authService.seedDefaultUsers()` | Appelle `AuthService` |
| `application.properties` | `src/main/resources/application.properties` | Datasource `localhost:5434/aiops_test`, `ddl-auto=update`, Actuator, Prometheus, Odoo health + JSON-RPC (`AIOPS_ODOO_*`), seuils AIOps, JWT (`AIOPS_JWT_SECRET`) | Configuration profil par défaut |
| `application-test.properties` | `src/test/resources/application-test.properties` | H2 `MODE=PostgreSQL` (`create-drop`), scheduler/Odoo/PG/ERP désactivés, `consecutive-checks=1` | Profil `test` (134 tests H2) |
| `application-postgres-test.properties` | `src/test/resources/application-postgres-test.properties` | PostgreSQL `localhost:5434/aiops_it_test` (`ddl-auto=update`), scheduler/Odoo/ERP désactivés | Profil `postgres-test` (3 tests PG) |

### 1.2 Sécurité (`com.aiops.backend.security`)

| Classe | Rôle | Attributs / Méthodes clés | Appels |
|---|---|---|---|
| `AuthenticatedUser` (`record`) | Principal authentifié en contexte sécurité | `userId`, `email`, `fullName`, `role`, `technicianId`, `tokenId`, `expiresAt`, `hasRole(UserRole)` | Utilisé par `JwtAuthenticationFilter`, `AuthController`, `IncidentController`, `ErpQualificationController` |
| `JwtService` | Génération & validation JWT `HS256` (JDK `Mac`, zéro lib externe) | `generateToken(UserAccount)`, `parseAndValidate(String)` (signature temps constant `MessageDigest.isEqual`, `alg=HS256`, `exp`, révocation, claims) | Injecte `ObjectMapper`, `TokenRevocationService` ; appelé par `AuthService`, `JwtAuthenticationFilter` |
| `JwtAuthenticationFilter` | Filtre `OncePerRequestFilter` exécuté avant `UsernamePasswordAuthenticationFilter` | Lit `Bearer`, valide JWT, relit `UserAccount` en base (`active` + `technician.active`), peuple `SecurityContextHolder` ou `JWT_ERROR_ATTRIBUTE` | Injecte `JwtService`, `UserAccountRepository` |
| `TokenRevocationService` | Liste noire en mémoire des `jti` révoqués | `ConcurrentHashMap<String, Instant>`, `revoke(tokenId, expiresAt)`, `isRevoked(tokenId)`, purge des expirés | Appelé par `AuthService.logout`, `JwtService.parseAndValidate` |

### 1.3 Entités JPA (`com.aiops.backend.entity`) et Enums (`com.aiops.backend.enums`)

| Entité | Table | PK & Relations | Champs métier clés |
|---|---|---|---|
| `Incident` | `incidents` (index `(anomaly_key, status)`) | PK `id` ; `@ManyToOne(EAGER)` `assignedTechnician -> technicians.id` | `title`, `description`, `severity`, `priority`, `status`, `affectedService`, `anomalyType`, `@JsonIgnore anomalyKey`, `detectedAt`, `resolvedAt`, `assignedAt`, `takenInChargeAt`, `diagnosis`, `actionsTaken`, `resolutionReport`, `erpModule`, `businessProcess`, `businessImpact`, `businessCriticality`, `erpQualificationJustification`, `erpQualifiedAt`, `erpQualifiedBy` |
| `IncidentHistory` | `incident_history` (3 index) | PK `id` ; `@ManyToOne(LAZY)` `incident -> incidents.id` (nullable) | `incidentReferenceId` (`NOT NULL`), `action` (`HistoryAction`), `oldValue`, `newValue`, `comment`, `performedBy`, `performedAt` |
| `IncidentIntervention` | `incident_interventions` (3 index) | PK `id` ; `@ManyToOne(LAZY)` `incident` (`NOT NULL`) ; `@ManyToOne(EAGER)` `technician` (`NOT NULL`) | `diagnosis`, `actionsTaken`, `report`, `performedBy`, `interventionAt` |
| `Technician` | `technicians` | PK `id` ; unique `email` | `name`, `email`, `active` |
| `UserAccount` | `user_accounts` (2 index) | PK `id` ; `@OneToOne(EAGER)` `technician -> technicians.id` (unique, nullable) | `fullName`, `email` (unique), `@JsonIgnore passwordHash`, `role` (`UserRole`), `active`, `createdAt` |

- **8 Enums (`com.aiops.backend.enums`) :**
  - `AnomalyType` (15 valeurs avec `affectedService`, `defaultTitle`, `legacyPrimary`)
  - `IncidentStatus` (`NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`)
  - `IncidentSeverity` (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`)
  - `IncidentPriority` (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`)
  - `BusinessCriticality` (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`)
  - `ErpModule` (`MM`, `SD`, `FI`, `TRANSVERSAL`, `NON_DETERMINE` + `fromValue()`, `requiresBusinessProcess()`)
  - `HistoryAction` (12 valeurs : `CREATED`, `STATUS_CHANGED`, `ASSIGNED`, `REASSIGNED`, `PRIORITY_CHANGED`, `TAKEN_IN_CHARGE`, `INTERVENTION_ADDED`, `RESOLVED`, `ERP_QUALIFIED`, `ERP_QUALIFICATION_UPDATED`, `AUTO_RESOLVED`, `DELETED`)
  - `UserRole` (`RESPONSABLE_IT`, `TECHNICIEN_IT`, `CONSULTANT_ERP`)

### 1.4 Repositories (`com.aiops.backend.repository`)

| Repository | Entité & Interfaces | Méthodes personnalisées |
|---|---|---|
| `IncidentRepository` | `Incident` (`JpaRepository`, `JpaSpecificationExecutor`) | `findFirstBy/findByAffectedServiceAndStatusIn`, `...AndAnomalyTypeAndStatusIn`, `...AndAnomalyTypeIsNullAndStatusIn`, `findFirstBy/findByAnomalyKeyAndStatusIn`, `findByAnomalyTypeAndAnomalyKeyIsNotNullAndStatusIn`, `countByStatus`, `countByPriority`, `countByErpModule`, `countByErpModuleIgnoreCase`, `findByAssignedTechnicianId[AndStatus]OrderByDetectedAtDesc` |
| `IncidentHistoryRepository` | `IncidentHistory` (`JpaRepository`) | `findByIncidentIdOrderByPerformedAtDescIdDesc`, `findByIncidentReferenceIdOrderByPerformedAtDescIdDesc`, `@Modifying @Query detachByIncidentId` |
| `IncidentInterventionRepository` | `IncidentIntervention` (`JpaRepository`) | `findByIncidentIdOrderByInterventionAtDescIdDesc`, `existsByIncidentId`, `@Modifying @Query deleteByIncidentId` |
| `TechnicianRepository` | `Technician` (`JpaRepository`) | `findByActiveTrueOrderByNameAsc`, `findAllByOrderByNameAsc`, `findByEmailIgnoreCase`, `existsByEmailIgnoreCase` |
| `UserAccountRepository` | `UserAccount` (`JpaRepository`) | `findByEmailIgnoreCase`, `existsByEmailIgnoreCase`, `findByTechnicianId` |

### 1.5 DTOs (`com.aiops.backend.dto` — 14 `record`s) & Exceptions (`com.aiops.backend.exception`)

- **7 Requêtes (`@Valid`) :** `LoginRequest`, `AssignIncidentRequest`, `TakeChargeRequest`, `CreateInterventionRequest`, `ResolveIncidentRequest`, `UpdatePriorityRequest`, `ErpQualificationRequest`.
- **7 Réponses :** `LoginResponse`, `UserProfileResponse`, `TechnicianResponse`, `IncidentHistoryResponse`, `InterventionResponse`, `ErpQualificationResponse`, `ErpIncidentSummaryResponse`.
- **3 Classes d'exceptions :** `ResourceNotFoundException` (`404`), `InvalidStatusTransitionException` (`409`), `GlobalExceptionHandler` (`@RestControllerAdvice` mappant `400`, `401`, `403`, `404`, `409`, `503`).

### 1.6 Services (`com.aiops.backend.service` — 14 classes)

| Service | Dépendances injectées | Responsabilités & méthodes principales |
|---|---|---|
| `MonitoringScheduler` | `AnomalyDetectionService` | `@Scheduled(fixedDelay=30000)` (`aiops.monitoring.enabled`), appelle `detectAnomalies()` |
| `AnomalyDetectionService` | `PrometheusService`, `IncidentService`, `OdooHealthService`, `OdooErpClientService`, `PostgresHealthService`, `AnomalyDetectionProperties`, `Clock` | `synchronized detectAnomalies()` (15 règles), `getRulesSummary()`, `resetDetectionState()`, confirmation multi-contrôles par clé, isolation MM/SD |
| `PrometheusService` | `RestTemplate` interne (3s/5s) | 20 requêtes PromQL (`up`, CPU JVM/système/cAdvisor, Heap/RAM, Disque, HTTP latence/5xx, PG up/connexions, HikariCP) |
| `OdooHealthService` | `ObjectMapper`, `RestTemplate` (3s/5s) | `checkHealth()` sur `GET /web/health` (`HTTP 200` + `status == "pass"`) + mesure latence |
| `OdooErpClientService` | `ObjectMapper`, `RestTemplate` (3s/5s) | Client JSON-RPC 2.0 Odoo 17 : `authenticate()`, `fetchActiveOrderpoints()` (MM), `fetchConfirmedUndeliveredSalesOrders()` (SD), `OdooErpAccessException` |
| `PostgresHealthService` | `DataSource`, `PrometheusService` | `checkHealth()` : validation JDBC `isValid(3)` + `SELECT current_database()` + `pg_up` & connexions actives |
| `IncidentService` | `IncidentRepository`, `ErpContextService`, `IncidentHistoryService`, `TechnicianService`, `IncidentInterventionRepository` | CRUD manuel, `createAutomaticIncident` (3 surcharges avec déduplication + escalade `NEW`), `getIncidents` (6 filtres), `assignIncident`, `updateIncidentPriority`, `updateIncidentStatus`, `deleteIncident` (trace durable), `resolveAutomaticIncident`, `resolveAutomaticIncidentByKey`, `findResolvableEntityAnomalyKeys` |
| `IncidentHistoryService` | `IncidentHistoryRepository`, `IncidentRepository` | Centralise les 12 types d'événements d'audit (`SYSTEM` / acteur manuel), `detachHistoryForIncident`, `recordDeletion`, `getHistoryForIncident` |
| `IncidentInterventionService` | `IncidentRepository`, `IncidentInterventionRepository`, `TechnicianService`, `IncidentHistoryService` | `takeIncidentInCharge`, `addIntervention`, `getInterventionsForIncident`, `resolveIncident` (contrôle technicien actif affecté + transitions strictes) |
| `ErpContextService` | aucune | `enrichIncident(Incident)` : mapping automatique service → `(erpModule, businessProcess, businessImpact)` sans écraser les saisies explicites |
| `ErpQualificationService` | `IncidentRepository`, `IncidentHistoryService` | `qualifyIncident`, `updateQualification`, `getQualification`, `getUnqualifiedIncidents`, `getIncidentsByErpCriteria` + 3 `Specification` statiques |
| `DashboardService` | `IncidentRepository` | `getDashboardStatistics()` : total, par statut, par priorité, par module ERP (`NON_DETERMINE` incluant `NULL`/vides) |
| `TechnicianService` | `TechnicianRepository` | `getActiveTechnicians`, `getAllTechnicians`, `getTechnicianById`, `getActiveTechnicianById`, `seedDefaultTechnicians` (4 techniciens idempotents) |
| `AuthService` | `UserAccountRepository`, `TechnicianRepository`, `TechnicianService`, `PasswordEncoder`, `JwtService`, `TokenRevocationService` | `login`, `getCurrentUserProfile`, `logout`, `seedDefaultUsers` (6 comptes idempotents) |

---

## 2. Catalogue Complet de l'API REST (33 Endpoints `/api/**` + 4 Actuator)

| Méthode | Endpoint | Controller | Fonction | Paramètres / Corps | Réponse (codes HTTP) | Sécurité réelle |
|---|---|---|---|---|---|---|
| `GET` | `/api/health` | `HealthController` | Santé applicative | — | `{application, status, message}` (200) | Public |
| `POST` | `/api/auth/login` | `AuthController` | Connexion BCrypt/JWT | Body `LoginRequest` | `LoginResponse` (200, 400, 401) | Public |
| `GET` | `/api/auth/me` | `AuthController` | Profil courant | JWT `Bearer` | `UserProfileResponse` (200, 401, 404) | Authentifié |
| `POST` | `/api/auth/logout` | `AuthController` | Déconnexion / révocation `jti` | JWT `Bearer` | Vide (204, 401) | Authentifié |
| `GET` | `/api/dashboard/stats` | `DashboardController` | Statistiques globales | — | `Map` 4 clés (200, 401, 403) | 3 rôles |
| `GET` | `/api/technicians` | `TechnicianController` | Liste techniciens | Query `includeInactive` (déf. `false`) | `List<TechnicianResponse>` (200, 400, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/backend` | `MonitoringController` | Métrique `up` backend | — | JSON Prometheus (200, 401, 403, 503) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/cpu` | `MonitoringController` | Métrique `process_cpu_usage` | — | JSON Prometheus (200, 401, 403, 503) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/memory` | `MonitoringController` | Métrique `jvm_memory_used_bytes` | — | JSON Prometheus (200, 401, 403, 503) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/odoo` | `MonitoringController` | Sonde Odoo 17 `/web/health` | — | `OdooHealthStatus` (200, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/postgresql` | `MonitoringController` | Sonde JDBC + `pg_up` | — | `PostgresHealthStatus` (200, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/monitoring/overview` | `MonitoringController` | Vue consolidée 3 services | — | `{odoo, postgresql, backend, prometheusAvailable}` (200, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/anomalies/detect` | `AnomalyDetectionController` | Déclenche cycle détection AIOps | — | `List<Map>` anomalies confirmées (200, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/anomalies/rules` | `AnomalyDetectionController` | Seuils et séries en cours | — | `{consecutiveChecksRequired, thresholds, currentConsecutiveBreaches}` (200, 401, 403) | `RESPONSABLE_IT` |
| `POST` | `/api/incidents` | `IncidentController` | Création manuelle | Body `Incident` (`@Valid`), Query `performedBy` | `Incident` (201, 400, 401, 403) | `RESPONSABLE_IT` |
| `GET` | `/api/incidents` | `IncidentController` | Liste filtrable | Query `status`, `priority`, `erpModule`, `technicianId`, `businessProcess`, `qualified` | `List<Incident>` (200, 400, 401, 403) | 3 rôles (filtré au tech si `TECHNICIEN_IT`) |
| `GET` | `/api/incidents/assigned/me` | `IncidentController` | Mes incidents (JWT) | Query `status` (opt.) | `List<Incident>` (200, 400, 401, 403, 404) | `TECHNICIEN_IT` |
| `GET` | `/api/incidents/assigned/{technicianId}` | `IncidentController` | Incidents d'un technicien | Path `technicianId`, Query `status` | `List<Incident>` (200, 400, 401, 403, 404) | `RESPONSABLE_IT`, `TECHNICIEN_IT` (son ID seul) |
| `GET` | `/api/incidents/{id}` | `IncidentController` | Détail d'un incident | Path `id` | `Incident` (200, 400, 401, 403, 404) | 3 rôles (ownership tech) |
| `GET` | `/api/incidents/{id}/history` | `IncidentController` | Historique d'audit | Path `id` | `List<IncidentHistoryResponse>` (200, 400, 401, 403, 404) | 3 rôles (ownership tech) |
| `PATCH` | `/api/incidents/{id}/assign` | `IncidentController` | Affecter / réaffecter | Path `id`, Body `AssignIncidentRequest` | `Incident` (200, 400, 401, 403, 404) | `RESPONSABLE_IT` |
| `PATCH` | `/api/incidents/{id}/priority` | `IncidentController` | Modifier priorité | Path `id`, Body `UpdatePriorityRequest` | `Incident` (200, 400, 401, 403, 404) | `RESPONSABLE_IT` |
| `PATCH` | `/api/incidents/{id}/status` | `IncidentController` | Changer statut | Path `id`, Query `status` (req.), `performedBy`, `comment` | `Incident` (200, 400, 401, 403, 404, 409) | `RESPONSABLE_IT` |
| `DELETE` | `/api/incidents/{id}` | `IncidentController` | Supprimer (trace durable) | Path `id`, Query `performedBy`, `comment` | Vide (204, 400, 401, 403, 404) | `RESPONSABLE_IT` |
| `PATCH` | `/api/incidents/{id}/take-charge` | `IncidentController` | Prise en charge `NEW→IN_PROGRESS` | Path `id`, Body `TakeChargeRequest` | `Incident` (200, 400, 401, 403, 404, 409) | `TECHNICIEN_IT` (affecté + anti-spoofing) |
| `POST` | `/api/incidents/{id}/interventions` | `IncidentController` | Ajouter intervention | Path `id`, Body `CreateInterventionRequest` | `InterventionResponse` (201, 400, 401, 403, 404, 409) | `TECHNICIEN_IT` (affecté + anti-spoofing) |
| `GET` | `/api/incidents/{id}/interventions` | `IncidentController` | Lister interventions | Path `id` | `List<InterventionResponse>` (200, 400, 401, 403, 404) | 3 rôles (ownership tech) |
| `PATCH` | `/api/incidents/{id}/resolve` | `IncidentController` | Résoudre `IN_PROGRESS→RESOLVED` | Path `id`, Body `ResolveIncidentRequest` | `Incident` (200, 400, 401, 403, 404, 409) | `TECHNICIEN_IT` (affecté + anti-spoofing) |
| `POST` | `/api/incidents/{id}/erp-qualification` | `ErpQualificationController` | Qualification ERP initiale | Path `id`, Body `ErpQualificationRequest` | `ErpQualificationResponse` (201, 400, 401, 403, 404, 409) | `CONSULTANT_ERP` |
| `PUT` | `/api/incidents/{id}/erp-qualification` | `ErpQualificationController` | Mise à jour qualification ERP | Path `id`, Body `ErpQualificationRequest` | `ErpQualificationResponse` (200, 400, 401, 403, 404) | `CONSULTANT_ERP` |
| `GET` | `/api/incidents/{id}/erp-qualification` | `ErpQualificationController` | Consulter qualification ERP | Path `id` | `ErpQualificationResponse` (200, 400, 401, 403, 404) | 3 rôles (ownership tech) |
| `GET` | `/api/incidents/unqualified` | `ErpQualificationController` | File incidents à qualifier | — | `List<ErpIncidentSummaryResponse>` (200, 401, 403) | `CONSULTANT_ERP`, `RESPONSABLE_IT` |
| `GET` | `/api/incidents/erp` | `ErpQualificationController` | Incidents filtrés ERP | Query `erpModule`, `businessProcess`, `qualified` | `List<ErpIncidentSummaryResponse>` (200, 400, 401, 403) | `CONSULTANT_ERP`, `RESPONSABLE_IT` |
| `GET` | `/actuator/health`, `/prometheus`, `/info` | Spring Boot Actuator | Santé / métriques Micrometer | — | JSON / OpenMetrics (200) | Public (`permitAll`) |
| `GET` | `/actuator/mappings` | Spring Boot Actuator | Cartographie routes | — | JSON (200, 401) | Authentifié (tout rôle) |

---

## 3. Inventaire des 19 Fichiers de Tests Backend (`src/test/java/com/aiops/backend/`)

| Classe de test | Type | `@Test` | Objet vérifié |
|---|---|---:|---|
| `service/ErpContextServiceTest.java` | Unitaire | 8 | Mapping automatique service → ERP, préservation des saisies manuelles |
| `service/OdooErpClientServiceTest.java` | Unitaire (`MockRestServiceServer`) | 11 | Protocole JSON-RPC 2.0 MM/SD, cache UID, auth/RPC/HTTP/timeout/malformé/incomplet |
| `TestEnvironmentSafetyTest.java` | Intégration H2 + `ApplicationContextRunner` | 3 | Isolation H2 (jamais `:5434`), activation/désactivation `MonitoringScheduler` |
| `config/CorsConfigurationTest.java` | Intégration MockMvc (H2) | 4 | Preflight `PATCH`/`GET`/`POST`/`PUT`/`DELETE` pour `localhost:5173`, rejet origine tierce |
| `controller/AuthAndSecurityIntegrationTest.java` | Intégration MockMvc (H2) | 6 | Seeding BCrypt, login/me/logout JWT, révocation, expiration, RBAC 3 rôles, isolation technicien |
| `controller/DashboardStatisticsIntegrationTest.java` | Intégration MockMvc (H2) | 3 | Statistiques sur les 5 modules ERP (dont `NULL`/vide → `NON_DETERMINE`), contrats JSON |
| `controller/IncidentApiIntegrationTest.java` | Intégration MockMvc (H2) | 20 | CRUD complet, 404/400/409, ignorance `id` à la création, contrat exact `INCIDENT_JSON_KEYS` |
| `controller/IncidentHistoryIntegrationTest.java` | Intégration MockMvc (H2) | 9 | Chronologie décroissante, `SYSTEM`, création/statut/auto-résolution/suppression durable |
| `service/IncidentHistoryTransactionalTest.java` | Intégration transactionnelle (H2) | 11 | Rollback atomique sur création, statut, affectation, priorité, prise en charge, intervention, résolution, qualification ERP |
| `controller/TechnicianAndAssignmentIntegrationTest.java` | Intégration MockMvc (H2) | 12 | Seeding techniciens sans doublon, affectation/réaffectation, refus inactif/clôturé, priorité, filtres combinés |
| `controller/TechnicianInterventionIntegrationTest.java` | Intégration MockMvc (H2) | 8 | Cycle prise en charge, interventions, résolution, refus non affecté/inactif/transitions invalides |
| `service/MonitoringSchedulerProtectionTest.java` | Intégration (H2) | 2 | Protection absolue des incidents `IN_PROGRESS` lors du retour à la normale du scheduler |
| `controller/ErpQualificationIntegrationTest.java` | Intégration MockMvc (H2) | 5 | `POST`/`PUT`/`GET` qualification, 5 modules, non-modification sévérité/priorité, anti-doublon historique, filtres ERP |
| `controller/MonitoringAndAnomalyApiTest.java` | Intégration MockMvc (H2) | 4 | Endpoints `/api/monitoring/**`, `/api/anomalies/detect`, 503 Prometheus down |
| `controller/OdooAndPostgresSupervisionIntegrationTest.java` | Intégration MockMvc (H2) | 5 | Sondes `/api/monitoring/odoo`, `/postgresql`, `/overview`, cycles `ODOO_UNAVAILABLE` et `POSTGRES_UNAVAILABLE` |
| `controller/ExtendedAnomalyDetectionIntegrationTest.java` | Intégration MockMvc (H2) | 9 | 13 règles Phase 11, persistance `2/2`, anti-collision multi-anomalies, `IN_PROGRESS`, `/api/anomalies/rules` |
| `controller/OdooErpAnomalyDetectionIntegrationTest.java` | Intégration MockMvc (H2) | 14 | 11 cas MM, 10 cas SD (dont `scheduled_date` vs `date_deadline`), 10 cas résilience, isolation MM/SD, `@JsonIgnore anomalyKey` |
| `PostgresIntegrationTest.java` | Intégration PostgreSQL (`aiops_it_test`) | 3 | Schéma réel PostgreSQL 16 (`ddl-auto=update`), cycle E2E complet, rollback transactionnel |
| `security/AuthTestSupport.java` | Utilitaire test | 0 | Générateur de `RequestPostProcessor` JWT pour les 3 rôles dans MockMvc |
| **TOTAL** | **18 classes + 1 utilitaire** | **137** | **134 H2 + 3 PostgreSQL opt-in (100 % verts le 20/12/2026)** |

---

## 4. Inventaire Frontend React (`aiops-frontend/src/` — 49 fichiers)

- **Configuration & cœur (7) :** `main.jsx`, `App.jsx`, `index.css`, `config/roles.js`, `context/roleContext.js`, `context/RoleProvider.jsx`, `layouts/MainLayout.jsx`.
- **Hooks (3) :** `hooks/useAsync.js`, `hooks/useIncident.js`, `hooks/useRole.js`.
- **Services API (7) :** `services/api.js`, `authService.js`, `dashboardService.js`, `incidentService.js`, `erpService.js`, `monitoringService.js`, `technicianService.js`.
- **Utilitaires (5) :** `utils/erp.js`, `errors.js`, `format.js`, `labels.js`, `stats.js`.
- **Composants communs (9) :** `Badges.jsx`, `ComingSoon.jsx`, `DataState.jsx`, `DistributionChart.jsx`, `FormErrorBox.jsx`, `PageHeader.jsx`, `Pagination.jsx`, `RoleGuard.jsx`, `StatCard.jsx`.
- **Composants métier (8) :** `ErpProcessCard.jsx`, `IncidentChain.jsx`, `IncidentFacts.jsx`, `IncidentHistoryTimeline.jsx`, `IncidentTable.jsx`, `InterventionsList.jsx`, `ServiceHealth.jsx`, `TechnicianSelector.jsx`.
- **Pages (19) :**
  - Communes (3) : `LoginPage.jsx`, `NotFound.jsx`, `RoleSelect.jsx` *(redirection héritée vers `/login`)*.
  - Responsable IT (7) : `ITManagerDashboard.jsx`, `IncidentsPage.jsx`, `IncidentDetailPage.jsx`, `TechniciansPage.jsx`, `SupervisionPage.jsx`, `AiopsRulesPage.jsx`, `ManagerHistoryPage.jsx`.
  - Technicien IT (6) : `TechnicianDashboard.jsx`, `MyIncidentsPage.jsx`, `QueuePage.jsx`, `InterventionsPage.jsx`, `TechnicianIncidentPage.jsx`, `TechnicianHistoryPage.jsx`.
  - Consultant ERP (6) : `ErpDashboard.jsx`, `ErpIncidentsPage.jsx`, `QualificationQueuePage.jsx`, `ProcessesPage.jsx`, `ErpIncidentPage.jsx`, `ErpHistoryPage.jsx`.

---

## 5. Fichiers d'Infrastructure Docker & Monitoring

- `aiops-monitoring/docker-compose.yml` (5 conteneurs : `aiops_prometheus`, `aiops_blackbox_exporter`, `aiops_postgres_exporter`, `aiops_grafana`, `aiops_cadvisor`)
- `aiops-monitoring/prometheus/prometheus.yml` (5 jobs de scraping, 15 s)
- `aiops-monitoring/blackbox/blackbox.yml` (module `http_odoo_health`)
- `aiops-monitoring/grafana/provisioning/datasources/prometheus.yml` (datasource `prometheus-aiops`)
- `aiops-monitoring/grafana/provisioning/dashboards/dashboards.yml` + `json/aiops-global-overview.json` (10 panneaux)
- `odoo-aiops-test/docker-compose.yml` + `config/odoo.conf` (`aiops_test_db`, `aiops_test_odoo`)
- `odoo-docker/docker-compose.yml` + `config/odoo.conf` *(environnement original — hors périmètre)*
