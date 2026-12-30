# 06 — Diagrammes d'Architecture et UML (Mermaid — Fidèles au Code Réel)

> **Règle de fidélité :** Chaque composant, flèche, table, relation et transition ci-dessous correspond **strictement** à un flux, une entité ou une règle vérifiée dans le code source et les fichiers Docker/Prometheus/Grafana existants. Aucun flux fictif (ex. Grafana créant des incidents ou Alertmanager inexistant) n'est représenté.

---

## 1. Diagramme d'Architecture Globale Réelle

```mermaid
flowchart LR
    subgraph Users["Utilisateurs (Navigateur)"]
        RIT["Responsable IT"]
        TECH["Technicien IT"]
        ERP["Consultant ERP"]
    end

    subgraph Host["Hôte Applicatif (Local)"]
        FE["Frontend React 19 + Vite\n(http://localhost:5173)\nAxios Bearer JWT"]
        BE["Backend Spring Boot 3.5.7\n(http://localhost:8080)\nREST API + JWT/RBAC + MonitoringScheduler\n+ AnomalyDetectionService (15 règles)"]
    end

    subgraph OdooTest["Docker : odoo-aiops-test (Réseau aiops-test-network)"]
        ODOO["Odoo 17 Test\naiops_test_odoo (:8070 -> :8069)\nstock, purchase, sale_management, sale_stock"]
        PG["PostgreSQL 16\naiops_test_db (127.0.0.1:5434 -> :5432)\nBase aiops_test (+ aiops_it_test)"]
    end

    subgraph Mon["Docker : aiops-monitoring (Réseau aiops-monitoring)"]
        PROM["Prometheus\naiops_prometheus (:9090)\nScrape 15s (5 jobs)"]
        GRAF["Grafana\naiops_grafana (:3000)\nDashboard aiops-global-overview"]
        CADV["cAdvisor\naiops_cadvisor (:8081)"]
        BB["Blackbox Exporter\naiops_blackbox_exporter (:9115)"]
        PGE["PostgreSQL Exporter\naiops_postgres_exporter (:9187)"]
    end

    RIT --> FE
    TECH --> FE
    ERP --> FE
    RIT -.->|"Consultation dashboards"| GRAF

    FE -->|"HTTP REST /api/** + /actuator/health (JWT)"| BE
    BE -->|"JDBC JPA (incidents, audit, users)"| PG
    BE -->|"PromQL GET /api/v1/query"| PROM
    BE -->|"HTTP GET /web/health"| ODOO
    BE -->|"JSON-RPC 2.0 POST /jsonrpc (MM & SD)"| ODOO
    ODOO -->|"SQL interne db:5432"| PG

    PROM -->|"Scrape /actuator/prometheus\n(host.docker.internal:8080)"| BE
    PROM -->|"Scrape /metrics"| CADV
    PROM -->|"Probe /probe?module=http_odoo_health"| BB
    BB -->|"GET http://aiops_test_odoo:8069/web/health"| ODOO
    PROM -->|"Scrape /metrics"| PGE
    PGE -->|"SQL aiops_test_db:5432/aiops_test"| PG
    GRAF -->|"PromQL datasource prometheus-aiops"| PROM
```

**Explication étape par étape :**
1. Les trois profils utilisateurs accèdent au **Frontend React (`:5173`)** qui transmet des requêtes REST authentifiées par JWT au **Backend Spring Boot (`:8080`)**.
2. **Prometheus (`:9090`)** collecte toutes les 15 s les métriques du backend (`/actuator/prometheus`), de l'hôte Docker (`cAdvisor`), de la disponibilité Odoo (`Blackbox Exporter`) et de PostgreSQL (`PostgreSQL Exporter`). **Grafana (`:3000`)** visualise uniquement ces séries Prometheus (il ne crée pas d'incidents).
3. **Spring Boot (`MonitoringScheduler` + `AnomalyDetectionService`)** centralise la détection toutes les 30 s en interrogeant : **Prometheus** (ressources, backend, connexions/pool SQL), **Odoo `/web/health`** (disponibilité & latence), **PostgreSQL JDBC** (`isValid`) et **Odoo JSON-RPC 2.0** (règles métier MM & SD). Les incidents et l'audit sont persistés dans `aiops_test_db` (`aiops_test`).

---

## 2. Diagramme de Classes UML (Entités JPA et Enums)

```mermaid
classDiagram
    class Incident {
        +Long id
        +String title
        +String description
        +IncidentSeverity severity
        +IncidentPriority priority
        +IncidentStatus status
        +String affectedService
        +String anomalyType
        -String anomalyKey
        +LocalDateTime detectedAt
        +LocalDateTime resolvedAt
        +LocalDateTime assignedAt
        +LocalDateTime takenInChargeAt
        +String diagnosis
        +String actionsTaken
        +String resolutionReport
        +String erpModule
        +String businessProcess
        +String businessImpact
        +BusinessCriticality businessCriticality
        +String erpQualificationJustification
        +LocalDateTime erpQualifiedAt
        +String erpQualifiedBy
    }

    class Technician {
        +Long id
        +String name
        +String email
        +boolean active
    }

    class UserAccount {
        +Long id
        +String fullName
        +String email
        -String passwordHash
        +UserRole role
        +boolean active
        +LocalDateTime createdAt
    }

    class IncidentIntervention {
        +Long id
        +String diagnosis
        +String actionsTaken
        +String report
        +String performedBy
        +LocalDateTime interventionAt
    }

    class IncidentHistory {
        +Long id
        +Long incidentReferenceId
        +HistoryAction action
        +String oldValue
        +String newValue
        +String comment
        +String performedBy
        +LocalDateTime performedAt
    }

    Incident "0..*" --> "0..1" Technician : assignedTechnician (EAGER)
    UserAccount "0..1" --> "0..1" Technician : technician (OneToOne EAGER)
    IncidentIntervention "0..*" --> "1" Incident : incident (LAZY)
    IncidentIntervention "0..*" --> "1" Technician : technician (EAGER)
    IncidentHistory "0..*" --> "0..1" Incident : incident (LAZY, nullable)
```

**Explication des relations :**
- Un `Incident` peut être affecté à zéro ou un `Technician` (`assigned_technician_id`, nullable).
- Un `UserAccount` de rôle `TECHNICIEN_IT` est lié par une relation `@OneToOne` unique à son `Technician` ; les comptes `RESPONSABLE_IT` et `CONSULTANT_ERP` ont `technician = null`.
- Un `Incident` peut cumuler plusieurs `IncidentIntervention` (chaque intervention mémorise le technicien auteur, le diagnostic, les actions et le rapport ; les derniers champs sont également recopiés sur `Incident` selon la décision D4).
- Un `IncidentHistory` référence un `Incident` via une FK **nullable** et stocke systématiquement `incidentReferenceId` (`NOT NULL`) : avant la suppression d'un incident, la FK est détachée (`UPDATE ... SET incident = null`) afin de préserver tout le journal d'audit et d'enregistrer l'action `DELETED`.

---

## 3. Diagramme de Séquence — Authentification JWT et Contrôle RBAC

```mermaid
sequenceDiagram
    actor U as Utilisateur
    participant FE as Frontend React (LoginPage / api.js)
    participant AC as AuthController / AuthService
    participant JWT as JwtService / TokenRevocationService
    participant FILT as JwtAuthenticationFilter
    participant SEC as SecurityConfig / Controller
    participant DB as PostgreSQL (user_accounts)

    U->>FE: Saisit email + mot de passe
    FE->>AC: POST /api/auth/login
    AC->>DB: findByEmailIgnoreCase(email)
    DB-->>AC: UserAccount (passwordHash BCrypt, role, active, technician)
    AC->>AC: BCrypt.matches() + contrôle active & technicien actif
    AC->>JWT: generateToken(UserAccount)
    JWT-->>AC: JWT HS256 (uid, sub, name, role, tid, jti, exp)
    AC-->>FE: 200 OK {token, tokenType: Bearer, expiresAt, user}
    FE->>FE: Stocke token dans localStorage["aiops_auth_token"]

    Note over FE,SEC: Requête protégée ultérieure (ex. PATCH /api/incidents/9/take-charge)
    FE->>FILT: Requête + Header Authorization: Bearer <JWT>
    FILT->>JWT: parseAndValidate(token) (HS256, exp, !isRevoked(jti))
    FILT->>DB: findById(uid) (vérification état actif en temps réel)
    DB-->>FILT: UserAccount actif
    FILT->>SEC: SecurityContext = AuthenticatedUser + ROLE_<role>
    SEC->>SEC: Contrôle RBAC (hasRole) + ownership technicien (JWT tid)
    SEC-->>FE: 200 OK (ou 401/403 JSON uniforme)
```

**Explication :** La session est entièrement stateless (`SessionCreationPolicy.STATELESS`). Lors du `POST /api/auth/logout`, le `jti` est enregistré dans `TokenRevocationService` : toute réutilisation du jeton est rejetée en `401` par `JwtAuthenticationFilter`, ce qui déclenche l'intercepteur Axios `aiops:auth-expired` côté React.

---

## 4. Diagramme de Séquence — Cycle Automatique AIOps (`MonitoringScheduler`)

```mermaid
sequenceDiagram
    participant SCH as MonitoringScheduler (30s)
    participant ADS as AnomalyDetectionService (synchronized)
    participant PROM as PrometheusService
    participant OH as OdooHealthService
    participant PG as PostgresHealthService
    participant RPC as OdooErpClientService (JSON-RPC)
    participant IS as IncidentService
    participant ERP as ErpContextService
    participant HIST as IncidentHistoryService
    participant DB as PostgreSQL (aiops_test)

    SCH->>ADS: detectAnomalies()
    ADS->>PROM: Requêtes PromQL (backend, CPU, RAM, disque, 5xx, latence)
    PROM-->>ADS: Valeurs numériques (ou ResourceAccessException isolée)

    ADS->>OH: checkHealth() (GET /web/health)
    OH-->>ADS: OdooHealthStatus (healthy, responseTimeMs)

    ADS->>PG: checkHealth() (JDBC isValid + pg_up)
    PG-->>ADS: PostgresHealthStatus (healthy, persistenceAvailable)

    alt odooHealthy == true ET dbPersistenceAvailable == true
        ADS->>RPC: fetchActiveOrderpoints() [try/catch MM isolé]
        RPC-->>ADS: OrderpointSnapshot[] (ou OdooErpAccessException)
        ADS->>RPC: fetchConfirmedUndeliveredSalesOrders() [try/catch SD isolé]
        RPC-->>ADS: SalesOrderSnapshot[] (ou OdooErpAccessException)
    else Odoo DOWN ou PG KO
        Note over ADS: Aucun appel RPC MM/SD, aucune fausse résolution
    end

    loop Pour chaque anomalie confirmée (streak >= consecutiveChecks)
        ADS->>IS: createAutomaticIncident(..., anomalyKey, businessImpact)
        IS->>DB: Recherche doublon actif (NEW / IN_PROGRESS)
        alt Aucun doublon actif
            IS->>ERP: enrichIncident(incident)
            IS->>IS: calculatePriority(incident)
            IS->>DB: INSERT incidents (status=NEW)
            IS->>HIST: recordCreation(incident, "SYSTEM", comment)
            HIST->>DB: INSERT incident_history (action=CREATED)
        end
    end

    loop Pour chaque règle ou entité revenue à la normale
        ADS->>IS: resolveAutomaticIncident / resolveAutomaticIncidentByKey
        IS->>DB: SELECT incidents WHERE status = 'NEW' (IN_PROGRESS protégé)
        IS->>DB: UPDATE incidents SET status = 'RESOLVED', resolved_at = now
        IS->>HIST: recordAutoResolution(incident, NEW, comment)
        HIST->>DB: INSERT incident_history (action=AUTO_RESOLVED, SYSTEM)
    end
```

---

## 5. Diagramme d'États — Cycle de Vie d'un Incident (`IncidentStatus`)

```mermaid
stateDiagram-v2
    [*] --> NEW : Création manuelle (RESPONSABLE_IT)\nou détection AIOps 2/2 (SYSTEM)

    NEW --> IN_PROGRESS : Prise en charge technicien affecté\n(PATCH /take-charge) ou Responsable IT (PATCH /status)
    NEW --> RESOLVED : Résolution automatique AIOps (AUTO_RESOLVED)\nou Responsable IT (PATCH /status)
    NEW --> CLOSED : Clôture directe (RESPONSABLE_IT, PATCH /status)

    IN_PROGRESS --> IN_PROGRESS : Ajout intervention(s)\n(POST /interventions)\n[Protégé contre auto-résolution AIOps]
    IN_PROGRESS --> RESOLVED : Résolution technicien (PATCH /resolve)\nou Responsable IT (PATCH /status)
    IN_PROGRESS --> CLOSED : Clôture (RESPONSABLE_IT, PATCH /status)

    RESOLVED --> IN_PROGRESS : Réouverture (RESPONSABLE_IT, PATCH /status)\n[resolvedAt remis à null]
    RESOLVED --> CLOSED : Clôture finale (RESPONSABLE_IT, PATCH /status)

    CLOSED --> [*] : État terminal\n(toute transition refusée en 409,\naffectation refusée en 400)
```

**Explication :** Les transitions interdites (`CLOSED → *` et `* → NEW`) lèvent `InvalidStatusTransitionException` (`HTTP 409 Conflict`). L'affectation (`PATCH /assign`), le changement de priorité (`PATCH /priority`) et la qualification ERP (`POST`/`PUT /erp-qualification`) ne modifient pas le statut.

---

## 6. Diagramme Entité-Relation (ER) PostgreSQL (Tables AIOps)

```mermaid
erDiagram
    TECHNICIANS ||--o| USER_ACCOUNTS : "technician_id (unique, nullable)"
    TECHNICIANS ||--o{ INCIDENTS : "assigned_technician_id (nullable)"
    TECHNICIANS ||--o{ INCIDENT_INTERVENTIONS : "technician_id (not null)"
    INCIDENTS ||--o{ INCIDENT_INTERVENTIONS : "incident_id (not null)"
    INCIDENTS |o--o{ INCIDENT_HISTORY : "incident_id (nullable, détaché avant delete)"

    TECHNICIANS {
        bigint id PK
        varchar_100 name
        varchar_150 email UK
        boolean active
    }

    USER_ACCOUNTS {
        bigint id PK
        varchar_100 full_name
        varchar_150 email UK
        varchar_100 password_hash
        varchar_30 role
        boolean active
        bigint technician_id FK
        timestamp created_at
    }

    INCIDENTS {
        bigint id PK
        varchar_255 title
        text description
        varchar severity
        varchar priority
        varchar status
        varchar affected_service
        varchar_64 anomaly_type
        varchar_128 anomaly_key
        timestamp detected_at
        timestamp resolved_at
        bigint assigned_technician_id FK
        timestamp assigned_at
        timestamp taken_in_charge_at
        text diagnosis
        text actions_taken
        text resolution_report
        varchar_50 erp_module
        varchar_150 business_process
        text business_impact
        varchar_30 business_criticality
        text erp_qualification_justification
        timestamp erp_qualified_at
        varchar_100 erp_qualified_by
    }

    INCIDENT_INTERVENTIONS {
        bigint id PK
        bigint incident_id FK
        bigint technician_id FK
        text diagnosis
        text actions_taken
        text report
        varchar_100 performed_by
        timestamp intervention_at
    }

    INCIDENT_HISTORY {
        bigint id PK
        bigint incident_id FK
        bigint incident_reference_id
        varchar_50 action
        text old_value
        text new_value
        text comment
        varchar_100 performed_by
        timestamp performed_at
    }
```

---

## 7. Diagramme de Déploiement Docker et Isolation des Environnements

```mermaid
flowchart TB
    subgraph WindowsHost["Poste Hôte Windows"]
        VITE["Node / Vite Dev\nlocalhost:5173"]
        JVM["JVM Spring Boot 3.5.7\nlocalhost:8080"]
    end

    subgraph NetMon["Réseau Docker : aiops-monitoring_aiops-monitoring"]
        P["aiops_prometheus\n:9090"]
        G["aiops_grafana\n:3000"]
        C["aiops_cadvisor\n:8081 -> :8080"]
        B["aiops_blackbox_exporter\n:9115"]
        E["aiops_postgres_exporter\n:9187"]
    end

    subgraph NetTest["Réseau Docker : odoo-aiops-test_aiops-test-network"]
        OT["aiops_test_odoo (Odoo 17)\n:8070 -> :8069"]
        DBT["aiops_test_db (PostgreSQL 16)\n127.0.0.1:5434 -> :5432\nBases : aiops_test, aiops_it_test"]
    end

    subgraph NetOrig["Réseau Docker Isolé : odoo-docker_default (HORS PÉRIMÈTRE)"]
        OO["odoo_app (Odoo 17 original)\n:8069"]
        DBO["odoo_db (PostgreSQL 16 original)\n:5432"]
        OO --- DBO
    end

    VITE --> JVM
    JVM --> DBT
    JVM --> OT
    JVM --> P
    P --> JVM
    P --> C
    P --> B
    P --> E
    G --> P
    B --> OT
    E --> DBT
    OT --> DBT
```

**Explication :** L'environnement Odoo original (`odoo_app` + `odoo_db`, réseau `odoo-docker_default`) n'a **aucune connexion réseau** avec les piles AIOps et Monitoring. Seuls `aiops_blackbox_exporter` et `aiops_postgres_exporter` sont raccordés en double-attachement aux réseaux `aiops-monitoring` et `odoo-aiops-test_aiops-test-network`.
