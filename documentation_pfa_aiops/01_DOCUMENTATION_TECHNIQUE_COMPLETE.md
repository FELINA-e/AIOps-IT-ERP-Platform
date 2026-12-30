# 01 — Documentation Technique Complète — Plateforme PFA AIOps IT & ERP

> **Projet :** Conception et développement d'une plateforme intelligente de supervision et de gestion automatisée des incidents IT et ERP basée sur une approche AIOps.  
> **Nature du document :** Référence technique vérifiée sur le code source réel (audit en lecture seule du 23/12/2026, complété par les preuves d'exécution réelle sur Docker/PostgreSQL/Odoo 17 des 19–20/12/2026).  
> **Sécurité :** Aucun secret, mot de passe, jeton JWT ou empreinte BCrypt n'est reproduit dans ce document.

---

## 1. Architecture globale réelle

La plateforme repose sur une architecture modulaire multi-couches articulée autour de quatre dépôts/dossiers locaux :

| Composant | Emplacement local observé | Technologie principale | Port | Rôle réel |
|---|---|---|---|---|
| **Backend AIOps** | `C:\Users\DELL\IdeaProjects\aiops-backend` | Java 21, Spring Boot 3.5.7, Maven | `8080` | API REST sécurisée (JWT/RBAC), moteur de détection AIOps (15 règles), client JSON-RPC Odoo 17, persistance JPA |
| **Frontend Web** | `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\aiops-frontend` | React 19.3.1, Vite 8.4.0, Axios 1.21.1, Recharts 3.11.3, React Router 7.18.7 | `5173` | Interface web SPA découpée en 3 espaces métiers protégés (`Responsable IT`, `Technicien IT`, `Consultant ERP`) |
| **Stack Monitoring Docker** | `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\aiops-monitoring` | Docker Compose, Prometheus, Grafana, cAdvisor, Blackbox Exporter, PostgreSQL Exporter | `9090`, `3000`, `8081`, `9115`, `9187` | Collecte de métriques techniques/infrastructure et visualisation Grafana |
| **ERP Odoo 17 (Test AIOps)** | `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\odoo-aiops-test` | Docker Compose, Odoo 17.0 (`aiops_test_odoo`), PostgreSQL 16 (`aiops_test_db`) | `8070`, `127.0.0.1:5434` | Instance ERP supervisée et base partagée `aiops_test` (tables AIOps + tables Odoo 17 test) |
| **ERP Odoo 17 (Original — Hors périmètre)** | `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\odoo-docker` | Docker Compose, Odoo 17.0 (`odoo_app`), PostgreSQL 16 (`odoo_db`) | `8069`, `5432` | Environnement original strictement isolé et jamais modifié par AIOps |

> **Remarque factuelle (héritage technique) :** Un ancien prototype Python/FastAPI (`aiops-monitoring/aiops-backend/app/main.py` avec deux routes `/` et `/test-db`) est encore présent dans le dossier de monitoring mais n'est **ni référencé dans `docker-compose.yml` ni utilisé** par la plateforme Spring Boot.

### Couches techniques détaillées

1. **Couche Présentation (Frontend React)** : SPA Vite + React 19 servie sur `http://localhost:5173`, consommant exclusivement `http://localhost:8080/api` (et `http://localhost:8080/actuator/health`) via `src/services/api.js` (Axios). Découpage par code-splitting (`React.lazy` dans `src/App.jsx` et groupes Rollup/Rolldown dans `vite.config.js`).
2. **Couche Sécurité (Spring Security + JWT maison)** : `SecurityConfig`, `CorsConfig`, `JwtAuthenticationFilter`, `JwtService`, `TokenRevocationService`, `AuthService`. Politique strictement stateless (`SessionCreationPolicy.STATELESS`), authentification email/mot de passe vérifiée par BCrypt, jeton JWT signé en HMAC-SHA256 (`HS256`) avec identifiant unique `jti` révocable à la déconnexion, contrôle RBAC par rôle et contrôle d'appartenance (ownership) pour les techniciens.
3. **Couche API REST (Controllers)** : 8 contrôleurs exposant **33 endpoints `/api/**`**, complétés par 4 endpoints Spring Boot Actuator (`/actuator/health`, `/actuator/info`, `/actuator/prometheus`, `/actuator/mappings`).
4. **Couche Métier (Services)** : 14 services Spring gérant les incidents (`IncidentService`), la traçabilité (`IncidentHistoryService`), les interventions (`IncidentInterventionService`), la contextualisation automatique (`ErpContextService`), la qualification ERP manuelle (`ErpQualificationService`), les techniciens (`TechnicianService`), les statistiques (`DashboardService`) et l'authentification (`AuthService`).
5. **Couche Supervision & Détection AIOps** : `MonitoringScheduler` (toutes les 30 s par défaut), `AnomalyDetectionService` (15 règles centralisées), `AnomalyDetectionProperties`, `PrometheusService` (20 requêtes PromQL), `OdooHealthService` (`GET /web/health`), `PostgresHealthService` (sonde JDBC + `pg_up`), `OdooErpClientService` (JSON-RPC 2.0 Odoo 17 pour MM et SD).
6. **Couche Accès aux Données (Spring Data JPA / Hibernate)** : 5 entités JPA (`Incident`, `IncidentHistory`, `IncidentIntervention`, `Technician`, `UserAccount`) et 5 repositories Spring Data (`JpaRepository` + `JpaSpecificationExecutor` sur `IncidentRepository`).

---

## 2. Stack technologique et justifications

| Technologie | Version vérifiée | Rôle dans le projet | Problème résolu | Intégration réelle | Alternatives possibles |
|---|---|---|---|---|---|
| **Java** | 21 (compilé en release 21, exécuté JDK 27 en local) | Langage backend | Typage fort, `record` immuables, performances JVM | `pom.xml` (`<java.version>21</java.version>`) | Kotlin, C# (.NET), Node.js/TypeScript |
| **Spring Boot** | 3.5.7 | Framework applicatif backend | Auto-configuration REST, JPA, Security, Actuator, Scheduling | `spring-boot-starter-parent:3.5.7` | Quarkus, Micronaut, FastAPI |
| **Spring Data JPA / Hibernate** | 6.6.33 (via Boot 3.5.7) | ORM et requêtes dynamiques | Mapping objet-relationnel et filtres combinables (`Specification`) | 5 entités + 5 repositories | jOOQ, MyBatis, JDBC pur |
| **Spring Security** | 6.x (via Boot 3.5.7) | Authentification & RBAC | Protection des routes HTTP par rôle et filtre JWT | `SecurityConfig.java`, `JwtAuthenticationFilter.java` | Keycloak / OAuth2 Resource Server |
| **JWT (HMAC-SHA256)** | Implémentation JDK (`javax.crypto.Mac`) | Gestion de session stateless | Authentification SPA sans session serveur | `JwtService.java` (zéro lib externe) | `jjwt`, `nimbus-jose-jwt`, cookies HttpOnly |
| **BCrypt** | `BCryptPasswordEncoder` (coût 10) | Hachage des mots de passe | Stockage irréversible et salé des mots de passe | `SecurityConfig.java` + `AuthService.java` | Argon2, SCrypt |
| **PostgreSQL** | 16 (conteneur `postgres:16`) | SGBD relationnel | Persistance transactionnelle ACID des incidents et données Odoo | Port `5434` (`aiops_test`), `aiops_it_test` pour tests IT | MySQL, MariaDB |
| **H2 Database** | Scope `test` | Base en mémoire isolée | Exécution rapide des 134 tests sans toucher `aiops_test` | `application-test.properties` (`MODE=PostgreSQL`) | Testcontainers PostgreSQL |
| **Maven** | Wrapper 3.9.16 | Build, dépendances, tests | Compilation, packaging JAR exécutable, Surefire | `pom.xml` (build hors-ligne vérifié `-o`) | Gradle |
| **React** | 19.3.1 | Bibliothèque UI | Interfaces réactives par composants et hooks | `aiops-frontend/package.json` | Vue.js, Angular |
| **Vite** | 8.4.0 | Bundler / serveur dev | Rechargement instantané HMR et build découpé | `vite.config.js` | Webpack, Next.js |
| **React Router** | 7.18.7 | Routage SPA | Espaces par rôle + garde `RoleGuard` | `src/App.jsx` | TanStack Router |
| **Axios** | 1.21.1 | Client HTTP frontend | Intercepteurs JWT (`Bearer`) et gestion centralisée des `401` | `src/services/api.js` | `fetch` natif, TanStack Query |
| **Recharts** | 3.11.3 | Visualisation frontend | Histogrammes de répartition (statut, priorité, module ERP) | `DistributionChart.jsx` | Chart.js, ECharts |
| **Lucide React** | 1.85.0 | Icônes UI | Cohérence visuelle sur les 3 espaces | Importé dans les pages/composants | Heroicons, Material Icons |
| **Docker / Docker Compose** | Images officielles | Conteneurisation | Reproductibilité de l'ERP et du monitoring sans conflit | 3 fichiers `docker-compose.yml` | Kubernetes, Podman |
| **Prometheus** | `prom/prometheus:latest` | Base séries temporelles (TSDB) | Scraping périodique (15 s) et requêtage PromQL | `prometheus.yml` (5 jobs) | VictoriaMetrics, InfluxDB |
| **Micrometer / Actuator** | Via Spring Boot Starter | Métriques JVM/HTTP/HikariCP | Exposition `/actuator/prometheus` et `/actuator/health` | `application.properties` | Dropwizard Metrics |
| **Grafana** | `grafana/grafana:latest` | Tableaux de bord temps réel | Visualisation unifiée (10 panneaux provisionnés) | `aiops-global-overview.json` | Kibana, Datadog |
| **cAdvisor** | `gcr.io/cadvisor/cadvisor:latest` | Métriques conteneurs & hôte Docker | CPU et RAM hôte Docker (`container_memory_working_set_bytes`, etc.) | Port `8081` → scrapé par Prometheus | Node Exporter |
| **Blackbox Exporter** | `prom/blackbox-exporter:latest` | Sonde HTTP boîte noire | Contrôle HTTP 200 + regex `"status":"pass"` sur Odoo `/web/health` | `blackbox.yml`, port `9115` | Uptime Kuma, sondes custom |
| **PostgreSQL Exporter** | `prometheuscommunity/postgres-exporter:latest` | Métriques SGBD | Exposition `pg_up`, `pg_stat_activity_count`, `pg_settings_max_connections` | Port `9187`, cible `aiops_test_db:5432/aiops_test` | pg_stat_monitor |
| **Odoo 17** | `odoo:17.0` | ERP cible (MM, SD, etc.) | Simulation réelle d'un ERP d'entreprise interrogé en JSON-RPC 2.0 | `aiops_test_odoo:8070` (`stock`, `purchase`, `sale_management`, `sale_stock`) | SAP (inaccessible en PFA), Dolibarr |

---

## 3. Architecture détaillée du Backend Spring Boot

### 3.1 Organisation des packages (`src/main/java/com/aiops/backend`)

```text
com.aiops.backend
├── AiopsBackendApplication.java   (@SpringBootApplication, @EnableScheduling, @EnableConfigurationProperties)
├── config/       (5 classes)  Configuration sécurité, CORS, seuils AIOps, seeders au démarrage
├── security/     (4 classes)  Principal AuthenticatedUser, JwtService, JwtAuthenticationFilter, TokenRevocationService
├── entity/       (5 classes)  Modèle JPA persistant (tables PostgreSQL)
├── enums/        (8 enums)    Catalogues typés (statuts, priorités, sévérités, rôles, actions, anomalies, modules ERP)
├── repository/   (5 interf.)  Accès Spring Data JPA + Specifications dynamiques
├── dto/          (14 records) Contrats d'entrée/sortie API REST avec Bean Validation
├── exception/    (3 classes)  Exceptions métier + @RestControllerAdvice global
├── service/      (14 classes) Logique métier, supervision, détection AIOps, intégration Odoo JSON-RPC
└── controller/   (8 classes)  Exposition des 33 endpoints REST
```

### 3.2 Entités JPA et relations (`com.aiops.backend.entity`)

1. **`Incident`** (`table = "incidents"`, index `idx_incidents_anomaly_key_status (anomaly_key, status)`) :
   - **Identité & description :** `id` (PK `IDENTITY`), `title` (`NOT NULL`, `@NotBlank`, max 255), `description` (`TEXT`).
   - **Classification technique & statut :** `severity` (`IncidentSeverity`, `NOT NULL`), `priority` (`IncidentPriority`, `NOT NULL`), `status` (`IncidentStatus`, `NOT NULL`), `affectedService`, `anomalyType` (`VARCHAR(64)`), `anomalyKey` (`@JsonIgnore`, `VARCHAR(128)` — clé interne de déduplication par entité MM/SD masquée du contrat JSON public).
   - **Horodatage :** `detectedAt` (`NOT NULL`), `resolvedAt`, `assignedAt`, `takenInChargeAt`.
   - **Affectation & dernier rapport (décision D4) :** `assignedTechnician` (`@ManyToOne(fetch = EAGER)`, FK `assigned_technician_id` nullable), `diagnosis` (`TEXT`), `actionsTaken` (`TEXT`), `resolutionReport` (`TEXT`).
   - **Contexte & qualification ERP :** `erpModule` (`VARCHAR(50)`), `businessProcess` (`VARCHAR(150)`), `businessImpact` (`TEXT`), `businessCriticality` (`BusinessCriticality`, `VARCHAR(30)`), `erpQualificationJustification` (`TEXT`), `erpQualifiedAt`, `erpQualifiedBy` (`VARCHAR(100)`).
2. **`IncidentHistory`** (`table = "incident_history"`, 3 index sur `incident_id`, `incident_reference_id`, `performed_at`) :
   - Relation `@ManyToOne(fetch = LAZY)` vers `Incident` (`incident_id` **nullable** pour permettre de détacher l'historique avant suppression d'un incident et conserver une trace `DELETED` durable via `incidentReferenceId` `NOT NULL`).
   - Champs : `action` (`HistoryAction`, 12 valeurs), `oldValue` (`TEXT`), `newValue` (`TEXT`), `comment` (`TEXT`), `performedBy` (`VARCHAR(100)`, `NOT NULL`), `performedAt` (`NOT NULL`).
3. **`IncidentIntervention`** (`table = "incident_interventions"`, 3 index sur `incident_id`, `technician_id`, `intervention_at`) :
   - Relations : `@ManyToOne(fetch = LAZY, optional = false)` vers `Incident` (`incident_id`), `@ManyToOne(fetch = EAGER, optional = false)` vers `Technician` (`technician_id`).
   - Champs : `diagnosis` (`TEXT`, `NOT NULL`), `actionsTaken` (`TEXT`, `NOT NULL`), `report` (`TEXT`, `NOT NULL`), `performedBy` (`VARCHAR(100)`, `NOT NULL`), `interventionAt` (`NOT NULL`).
4. **`Technician`** (`table = "technicians"`) :
   - Champs : `id` (PK), `name` (`VARCHAR(100)`, `@NotBlank`), `email` (`VARCHAR(150)`, `@Email`, `unique = true`), `active` (`boolean`, défaut `true`).
5. **`UserAccount`** (`table = "user_accounts"`, index unique `email` + index `role`) :
   - Champs : `id` (PK), `fullName` (`VARCHAR(100)`), `email` (`VARCHAR(150)`, unique), `passwordHash` (`@JsonIgnore`, `VARCHAR(100)`), `role` (`UserRole`), `active` (`boolean`), `technician` (`@OneToOne(fetch = EAGER)`, FK unique `technician_id` nullable), `createdAt` (`NOT NULL`).

### 3.3 Gestion globale des exceptions (`GlobalExceptionHandler.java`)

Toute erreur applicative ou de sécurité retourne un objet JSON uniforme :
`{ "timestamp", "status", "error", "message", "path" }` (+ `"errors": { champ: message }` en cas de violation Bean Validation).

| Exception | Code HTTP | Cas typiques |
|---|---|---|
| `AuthenticationException` / échec filtre JWT | `401 Unauthorized` | Identifiants erronés, compte désactivé, jeton absent/expiré/révoqué |
| `AccessDeniedException` | `403 Forbidden` | Rôle insuffisant ou technicien tentant d'accéder/agir sur l'incident d'un collègue |
| `ResourceNotFoundException` | `404 Not Found` | `GET`/`PATCH`/`DELETE` sur incident, technicien ou compte inexistant (ex. `/api/incidents/99999`) |
| `InvalidStatusTransitionException` | `409 Conflict` | Transition interdite (`CLOSED -> *`, `* -> NEW`, `take-charge` hors `NEW`, intervention/résolution hors `IN_PROGRESS`, double `POST /erp-qualification`) |
| `MethodArgumentNotValidException`, `ConstraintViolationException`, `HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException`, `MissingServletRequestParameterException`, `IllegalArgumentException` | `400 Bad Request` | Champ obligatoire absent, module ERP invalide, technicien inactif, incident non affecté |
| `ResourceAccessException` | `503 Service Unavailable` | Prometheus injoignable sur `/api/monitoring/backend`, `/cpu`, `/memory` |

---

## 4. Sécurité, authentification et autorisation (RBAC)

### 4.1 Distinction authentification vs autorisation
- **Authentification** (*qui es-tu ?*) : `POST /api/auth/login` vérifie l'email (`findByEmailIgnoreCase`), l'état `active`, le mot de passe via `BCryptPasswordEncoder.matches()` et, pour un `TECHNICIEN_IT`, l'existence d'un profil `Technician` actif. En cas de succès, `JwtService` émet un JWT `HS256` signé (durée par défaut : `480 min` = 8 h, configurable via `AIOPS_JWT_EXPIRATION_MINUTES`) contenant `sub`, `uid`, `name`, `role`, `tid` (si technicien), `jti`, `iat`, `exp`.
- **Autorisation** (*qu'as-tu le droit de faire ?*) : à chaque requête, `JwtAuthenticationFilter` valide la signature constante (`MessageDigest.isEqual`), l'algorithme `HS256`, l'expiration, l'absence de révocation (`TokenRevocationService`), puis **relit le `UserAccount` en base** afin d'appliquer immédiatement toute désactivation de compte ou de profil technicien et de construire le principal `AuthenticatedUser` avec l'autorité `ROLE_<UserRole>`.

### 4.2 Initialisation idempotente des comptes
Au démarrage, `TechnicianDataInitializer` (`@Order(1)`) puis `AuthDataInitializer` (`@Order(2)`) initialisent sans doublons :
- 4 techniciens actifs (`TechnicianService.seedDefaultTechnicians`) liés chacun à un compte `TECHNICIEN_IT` (`youssef.benali@aiops.local`, `salma.elidrissi@aiops.local`, `karim.mansouri@aiops.local`, `nadia.berrada@aiops.local`).
- 1 compte `RESPONSABLE_IT` (`responsable@aiops.local`).
- 1 compte `CONSULTANT_ERP` (`consultant@aiops.local`).
- Il n'existe **pas d'inscription publique** (`/register` inexistant), ce qui est un choix volontaire adapté à une plateforme d'exploitation interne.

### 4.3 Matrice des autorisations backend (contrôle réel côté serveur)

| Catégorie d'endpoints | `RESPONSABLE_IT` | `TECHNICIEN_IT` | `CONSULTANT_ERP` | Public |
|---|---|---|---|---|
| `POST /api/auth/login`, `GET /api/health`, `GET /actuator/health\|prometheus\|info` | Oui | Oui | Oui | **Oui** |
| `GET /api/auth/me`, `POST /api/auth/logout` | Oui | Oui | Oui | Non (401) |
| `/api/monitoring/**`, `/api/anomalies/**`, `/api/technicians/**` | **Oui** | Non (403) | Non (403) | Non (401) |
| `POST /api/incidents`, `DELETE /api/incidents/{id}`, `PATCH /assign`, `/priority`, `/status` | **Oui** | Non (403) | Non (403) | Non (401) |
| `GET /api/incidents/assigned/me`, `PATCH /take-charge`, `POST /interventions`, `PATCH /resolve` | Non (403) | **Oui (ses incidents seuls)** | Non (403) | Non (401) |
| `GET /api/incidents/assigned/{technicianId}` | Oui | **Oui (si ID = son JWT)** | Non (403) | Non (401) |
| `POST` & `PUT /api/incidents/{id}/erp-qualification` | Non (403) | Non (403) | **Oui** | Non (401) |
| `GET /api/incidents/unqualified`, `GET /api/incidents/erp` | Oui | Non (403) | **Oui** | Non (401) |
| `GET /api/dashboard/stats` | Oui | Oui | Oui | Non (401) |
| `GET /api/incidents`, `/{id}`, `/{id}/history`, `/{id}/interventions`, `/{id}/erp-qualification` | Tous | **Ses incidents seuls (403 sinon)** | Tous | Non (401) |

> **Protection anti-usurpation (`IncidentController` + `IncidentInterventionService`) :** Même si le frontend envoie `technicianId` dans le corps JSON, `IncidentController.resolveAuthorizedTechnicianId()` refuse en **403** toute tentative où `technicianId != currentUser.technicianId()` (issu du JWT), et `IncidentController.resolveTechnicianActor()` impose `currentUser.fullName()`. Le contrôle ne repose donc pas sur React.

---

## 5. Système AIOps, supervision et détection automatique

### 5.1 Séparation claire des responsabilités

| Composant | Rôle réel | Crée-t-il des incidents ? |
|---|---|---|
| **Prometheus (`:9090`)** | Collecte (scraping 15 s) de 5 jobs : `prometheus`, `cadvisor`, `aiops-backend` (`/actuator/prometheus`), `odoo-health` (via Blackbox Exporter), `postgresql-test` (via PostgreSQL Exporter). **Aucune règle d'alerte Alertmanager configurée.** | **Non** |
| **Grafana (`:3000`)** | Visualisation du dashboard provisionné `aiops-global-overview.json` (10 panneaux : Backend, Odoo 17, PostgreSQL, latence `/web/health`, connexions PG, Heap JVM, CPU/RAM). **Aucune alerte Grafana configurée.** | **Non** |
| **Spring Boot `MonitoringScheduler` + `AnomalyDetectionService`** | Exécute `detectAnomalies()` toutes les `30 000 ms` (`aiops.monitoring.fixed-delay-ms`), interroge Prometheus, `/web/health` Odoo, JDBC PostgreSQL et JSON-RPC Odoo 17, applique la persistance anti-faux-positifs (`consecutive-checks=2`) et persiste/résout les incidents. | **Oui (seul moteur créateur)** |

### 5.2 Catalogue complet des 15 règles de détection (`AnomalyType.java`)

Toutes les règles exigent **`consecutive-checks = 2`** vérifications consécutives (configurable via `aiops.anomaly.consecutive-checks`) avant création d'incident, évitant les faux positifs sur pics isolés.

| # | `AnomalyType` | Service affecté | Source réelle | Condition de déclenchement | Sévérité (`HIGH` / `CRITICAL`) | Déduplication & Auto-résolution (`NEW` seul) |
|---:|---|---|---|---|---|---|
| 1 | `BACKEND_UNAVAILABLE` | `AIops Backend` | Prometheus `up{job="aiops-backend"}` | `up == 0` | `CRITICAL` | `(service, type)` + legacy null |
| 2 | `HIGH_RESPONSE_TIME` | `AIops Backend` | Prometheus `http_server_requests_seconds` (5m, hors `/actuator`) | `>= 1500 ms` | `HIGH` (`>= 3000 ms` → `CRITICAL`) | `(service, type)` |
| 3 | `HIGH_HTTP_ERROR_RATE` | `AIops Backend` | Prometheus 5xx / total (5m) | `req >= 5` ET taux 5xx `>= 5 %` | `HIGH` (`>= 20 %` → `CRITICAL`) | `(service, type)` |
| 4 | `HIGH_CPU` | `CPU` | Prometheus `process_cpu_usage * 100` | `>= 80 %` | `HIGH` (`>= 95 %` → `CRITICAL`) | `(service, type)` + legacy null |
| 5 | `CPU_HIGH` | `System CPU` | Prometheus `system_cpu_usage * 100` (repli cAdvisor) | `>= 85 %` | `HIGH` (`>= 95 %` → `CRITICAL`) | `(service, type)` |
| 6 | `HIGH_MEMORY` | `JVM Memory` | Prometheus Heap JVM % | `>= 85 %` | `HIGH` (`>= 95 %` → `CRITICAL`) | `(service, type)` + legacy null |
| 7 | `MEMORY_HIGH` | `System Memory` | Prometheus cAdvisor `working_set / machine_memory` | `>= 90 %` | `HIGH` (`>= 95 %` → `CRITICAL`) | `(service, type)` |
| 8 | `DISK_LOW` | `Disk Space` | Prometheus `disk_free_bytes / disk_total_bytes` | `<= 10 %` libre | `HIGH` (`<= 5 %` → `CRITICAL`) | `(service, type)` |
| 9 | `POSTGRES_UNAVAILABLE` | `PostgreSQL` | JDBC `isValid(3)` + `pg_up` | JDBC KO ou `pg_up == 0` | `CRITICAL` | Mémoire si base partagée KO, persistance au rétablissement |
| 10 | `DB_CONNECTIONS_HIGH` | `PostgreSQL` | Prometheus `pg_stat_activity_count` / `max_connections` | `>= 80 %` ou `>= 80` conn. | `HIGH` (`>= 90 %` ou `>= 92` → `CRITICAL`) | `(service, type)` |
| 11 | `DB_POOL_SATURATED` | `PostgreSQL` | Prometheus `hikaricp_connections_pending` / `active/max` | `pending >= 1` ou usage `>= 90 %` | `HIGH` (`pending >= 5` → `CRITICAL`) | `(service, type)` |
| 12 | `ODOO_UNAVAILABLE` | `Odoo 17` | HTTP `GET http://localhost:8070/web/health` | HTTP `!= 200` ou `status != pass` ou timeout | `CRITICAL` | `(service, type)` + suspend MM/SD |
| 13 | `ODOO_SLOW` | `Odoo 17` | Latence HTTP `/web/health` (si UP) | `>= 2000 ms` | `HIGH` (`>= 4000 ms` → `CRITICAL`) | `(service, type)` |
| 14 | `STOCK_CRITICALLY_LOW` | `Odoo Purchase` | JSON-RPC Odoo `stock.warehouse.orderpoint` + `product.product` | Règle active, `min > 0`, produit stockable actif, **`qty_on_hand < product_min_qty`** | `qty <= 0` → `CRITICAL` ; `0 < qty < min` → `HIGH` | Par entité `STOCK_CRITICALLY_LOW:PRODUCT:<pid>:ORDERPOINT:<opid>` |
| 15 | `SALES_ORDER_DELAYED` | `Odoo Sales` | JSON-RPC Odoo `sale.order` + `stock.picking` | `state='sale'`, `delivery_status IN (pending,started,partial)`, date exploitable dépassée (+ grâce `0 min`) | Retard `< 48h` → `HIGH` ; `>= 48h` → `CRITICAL` | Par entité `SALES_ORDER_DELAYED:ORDER:<oid>` |

### 5.3 Résilience, concurrence et protection des interventions humaines
- `AnomalyDetectionService.detectAnomalies()` est **`synchronized`** : un appel manuel `GET /api/anomalies/detect` ne peut pas entrer en concurrence avec `MonitoringScheduler.monitorSystem()`.
- Les règles MM et SD s'exécutent dans deux blocs `try/catch` **indépendants** : une erreur MM ne bloque jamais SD et inversement.
- Si Odoo est indisponible (`ODOO_UNAVAILABLE`), les appels JSON-RPC MM et SD ne sont pas lancés et **aucun incident MM/SD existant n'est résolu à tort**.
- De même, une erreur d'authentification, JSON-RPC, timeout, réponse malformée ou donnée incomplète lève `OdooErpAccessException`, n'engendre **aucun faux incident** et **aucune fausse résolution**.
- **Règle absolue de protection :** `resolveAutomaticIncident` et `resolveAutomaticIncidentByKey` filtrent strictement sur `IncidentStatus.NEW`. Un incident `IN_PROGRESS` pris en charge par un technicien n'est **jamais** auto-résolu ni écrasé.

---

## 6. Intégration ERP Odoo 17 (JSON-RPC 2.0)

### 6.1 Protocole et configuration (`OdooErpClientService.java`)
- **URL :** `${AIOPS_ODOO_RPC_URL:http://localhost:8070/jsonrpc}` (`POST`, `Content-Type: application/json`, timeouts 3 s connexion / 5 s lecture).
- **Base cible :** `${AIOPS_ODOO_DB:aiops_test}` (uniquement l'instance de test).
- **Identifiants :** `${AIOPS_ODOO_USERNAME:}` et `${AIOPS_ODOO_PASSWORD:}` fournis par variables d'environnement (aucun mot de passe codé en dur ni journalisé).
- **Activation indépendante :** `aiops.odoo.erp.mm.enabled` et `aiops.odoo.erp.sd.enabled` (`true` par défaut, `false` dans `application-test.properties` et `application-postgres-test.properties`).
- **Session :** appel `common.authenticate` mis en cache dans `AtomicReference<Integer> cachedUid` avec ré-authentification transparente sur `AccessDenied`, puis appels `object.execute_kw`.

### 6.2 Modèles et champs réellement vérifiés dans Odoo 17 (`aiops_test`)
Modules installés dans `aiops_test` (vérifiés par SQL et ORM le 19/12/2026) : `stock`, `purchase`, `sale`, `sale_management`, `sale_stock`, `account` (+ dépendances transitives).

- **MM (`stock.warehouse.orderpoint` + `product.product`) :**
  - Domaine : `[["active", "=", true], ["product_min_qty", ">", 0]]`.
  - Champ de quantité retenu : **`qty_on_hand`** (calculé par `_compute_qty` dans le contexte exact `location_id`/`warehouse_id` de la règle de réapprovisionnement, évitant de masquer une rupture physique derrière des commandes fournisseurs en attente comptabilisées dans `qty_forecast`).
  - Produits filtrés sur `active = true` et `detailed_type = 'product'` (produits stockables uniquement ; services et consommables exclus).
  - **Zéro seuil global arbitraire** : un produit sans règle de réapprovisionnement active dans Odoo ne génère aucun incident.
- **SD (`sale.order` + `stock.picking`) :**
  - Domaine : `[["state", "=", "sale"], ["delivery_status", "in", ["pending", "started", "partial"]]]` (exclut devis `draft`/`sent`, annulées `cancel`, commandes de services sans livraison physique où `delivery_status = False`, et commandes totalement livrées `delivery_status = 'full'`).
  - Priorité de détermination de la date exploitable (vérifiée sur le comportement réel d'Odoo 17) :
    1. `sale.order.commitment_date` (date promise explicite au client — prioritaire).
    2. Repli : `stock.picking.scheduled_date` la plus proche parmi les transferts sortants ouverts (`state NOT IN ('done', 'cancel')`) — en excluant volontairement `stock.picking.date_deadline` qu'Odoo 17 initialise à `date_order` lorsque `commitment_date` est vide.
    3. Repli secondaire : `sale.order.expected_date` **uniquement** si `expected_date > date_order` (délai commercial explicitement non nul).
    4. Sinon, commande ignorée (pas de retard sur simple ancienneté).

---

## 7. Frontend React (`aiops-frontend`)

### 7.1 Architecture et configuration
- **Client HTTP (`src/services/api.js`) :** instance Axios sur `http://localhost:8080/api`.
  - Intercepteur requête : ajoute `Authorization: Bearer <token>` depuis `localStorage["aiops_auth_token"]`.
  - Intercepteur réponse : sur `401` (hors `/auth/login` et `/auth/logout`), purge le jeton et émet l'événement navigateur `aiops:auth-expired` écouté par `RoleProvider.jsx`.
- **Gestion d'état :** Contexte React (`RoleProvider` + hook `useRole`) revalidant la session au chargement via `GET /api/auth/me` ; hook générique `useAsync` pour les appels asynchrones (états `loading`, `error`, `data`, `reload`) ; hook `useIncident(id)` ; gestion structurée des erreurs backend dans `src/utils/errors.js` (`parseApiError` exploitant `{ timestamp, status, error, message, path, errors }`).
- **Routage (`src/App.jsx`) :** `/`, `/login` → `LoginPage` ; `/responsable-it/*` (7 pages), `/technicien-it/*` (6 pages), `/consultant-erp/*` (6 pages), toutes protégées par `RoleGuard` (redirection `/login` si non connecté, écran `403 Accès refusé` si mauvais rôle).
- **Pagination et graphiques :** pagination intégrée dans `IncidentTable.jsx` (10 lignes/page par défaut) ; 3 histogrammes Recharts sur `ITManagerDashboard.jsx` (statut, priorité, module ERP).

### 7.2 Cohérence frontend / backend constatée
- Tous les endpoints consommés par les 7 services frontend (`authService`, `dashboardService`, `incidentService`, `erpService`, `monitoringService`, `technicianService`, `api`) correspondent exactement aux 33 endpoints réels du backend.
- **Écart mineur vérifié :** `src/utils/labels.js` (`ANOMALY_TYPE_METADATA` et `ANOMALY_CATEGORIES`) ainsi que le libellé de `src/config/roles.js` référencent encore les **13 règles de la Phase 11**. Les 2 nouvelles règles (`STOCK_CRITICALLY_LOW` et `SALES_ORDER_DELAYED`) apparaissent néanmoins dans `AiopsRulesPage.jsx` grâce à la section de secours `"Autres règles détectées"`, et leurs incidents portent bien le badge `"Automatique AIOps"` dans `IncidentTable.jsx`. En revanche, `SupervisionPage.jsx` ne les inclut pas encore dans ses 4 cartes de domaine, et `ErpIncidentSummaryResponse` n'expose pas `anomalyType` côté Consultant ERP.

---

## 8. Base de données PostgreSQL et infrastructure Docker

### 8.1 Base de données (`aiops_test` et `aiops_it_test`)
- **Moteur :** PostgreSQL 16 (`aiops_test_db`, port hôte `127.0.0.1:5434`, interne `5432`, rôle `aiops`).
- **Bases présentes sur `aiops_test_db` (vérifiées le 19/12/2026) :** `aiops_test` (base applicative + Odoo 17 test), `aiops_it_test` (base dédiée aux tests d'intégration PostgreSQL opt-in), `aiops_platform`, `postgres`.
- **Gestion du schéma :** `spring.jpa.hibernate.ddl-auto=update` (aucun outil Flyway/Liquibase). Les 5 tables AIOps (`incidents`, `incident_history`, `incident_interventions`, `technicians`, `user_accounts`) cohabitent sans collision de noms avec les tables Odoo (`res_*`, `ir_*`, `stock_*`, `sale_*`, `product_*`, `account_*`).
- **Note d'audit du 23/12/2026 :** Docker Desktop étant arrêté lors de cet audit en lecture seule, le schéma PostgreSQL live n'a pas été ré-interrogé par `psql` le 23/12/2026 ; la conformité du schéma avec les entités JPA (incluant `anomaly_key` et son index) a été vérifiée en conditions réelles le 20/12/2026 via `PostgresIntegrationTest` (`aiops_it_test`) et via les requêtes SQL sur `aiops_test`.

### 8.2 Conteneurs Docker (9 conteneurs sur 3 piles Compose)

| Conteneur | Image | Ports | Réseau(x) | Pile | Rôle |
|---|---|---|---|---|---|
| `aiops_test_db` | `postgres:16` | `127.0.0.1:5434->5432` | `odoo-aiops-test_aiops-test-network` | Test AIOps | Base PostgreSQL (`aiops_test`, `aiops_it_test`) |
| `aiops_test_odoo` | `odoo:17.0` | `8070->8069` | `odoo-aiops-test_aiops-test-network` | Test AIOps | ERP Odoo 17 supervisé (`odoo.conf` monté en `:ro`) |
| `aiops_prometheus` | `prom/prometheus:latest` | `9090->9090` | `aiops-monitoring_aiops-monitoring` | Monitoring | Collecte TSDB (5 jobs, intervalle 15 s) |
| `aiops_grafana` | `grafana/grafana:latest` | `3000->3000` | `aiops-monitoring_aiops-monitoring` | Monitoring | Dashboards provisionnés (`aiops-global-overview`) |
| `aiops_cadvisor` | `gcr.io/cadvisor/cadvisor:latest` | `8081->8080` | `aiops-monitoring_aiops-monitoring` | Monitoring | Métriques CPU/RAM conteneurs et hôte Docker |
| `aiops_blackbox_exporter` | `prom/blackbox-exporter:latest` | `9115->9115` | `aiops-monitoring` + `aiops-test-network` | Monitoring | Sonde HTTP `/web/health` sur `aiops_test_odoo:8069` |
| `aiops_postgres_exporter` | `prometheuscommunity/postgres-exporter:latest` | `9187->9187` | `aiops-monitoring` + `aiops-test-network` | Monitoring | Métriques PostgreSQL sur `aiops_test_db:5432/aiops_test` |
| `odoo_app` *(hors périmètre)* | `odoo:17.0` | `8069->8069` | `odoo-docker_default` | Original | Instance Odoo originale (jamais touchée) |
| `odoo_db` *(hors périmètre)* | `postgres:16` | `5432->5432` | `odoo-docker_default` | Original | Base `odoo_db` originale (jamais touchée) |

> **Exécution du backend et du frontend :** Spring Boot (`:8080`) et Vite/React (`:5173`) s'exécutent directement sur l'hôte Windows (hors conteneur Docker) ; Prometheus rejoint le backend via `host.docker.internal:8080/actuator/prometheus`.

---

## 9. Qualité logicielle et synthèse des tests

Le backend comporte **18 classes de tests (+ 1 utilitaire `AuthTestSupport`) totalisant 137 méthodes `@Test`** (vérifiées et exécutées le 20/12/2026) :
- **134 tests H2** (19 tests unitaires purs + 115 tests d'intégration `@SpringBootTest` / `MockMvc` / `ApplicationContextRunner`) : **134/134 réussis** (`mvn -o -B clean package`).
- **3 tests PostgreSQL opt-in** (`PostgresIntegrationTest` sur `aiops_it_test` via `-Daiops.pg.test=true`) : **3/3 réussis**.
- **Tests réels de bout en bout (Odoo 17 `aiops_test` + PostgreSQL `aiops_test`)** : validés en conditions réelles pour `ODOO_UNAVAILABLE` (Phase 11.1, incident `#21`), `STOCK_CRITICALLY_LOW` (incident `#31`) et `SALES_ORDER_DELAYED` (incident `#32`).
- **Tests frontend :** aucun test automatisé Jest/Vitest dans `aiops-frontend` (validations manuelles UI + build Vite + ESLint uniquement).
