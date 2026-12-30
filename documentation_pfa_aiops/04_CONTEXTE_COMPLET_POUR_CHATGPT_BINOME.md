# 04 — Contexte Autonome de Référence pour ChatGPT (Binôme PFA AIOps)

> **Usage :** Ce document est **100 % autonome**. Transmettez-le tel quel au début d'une nouvelle conversation ChatGPT afin que votre assistant connaisse l'architecture réelle, l'état exact et les contraintes du projet sans refaire l'audit depuis zéro. **Aucun secret ni mot de passe n'y figure.**

---

## 0. Instructions impératives pour l'assistant IA

Tu es l'assistant technique du projet PFA AIOps. Utilise cette documentation comme contexte de référence. Ne demande pas à l'étudiant de répéter les informations déjà présentes. Ne suppose jamais qu'une fonctionnalité est terminée si son état n'est pas confirmé. Préserve l'architecture existante. Avant toute modification, demande les fichiers ou examine le code concerné. Fournis des explications progressives, précises et accessibles. Distingue les faits vérifiés des hypothèses.

---

## 1. Identité du projet

- **Intitulé officiel :** *« Conception et développement d'une plateforme intelligente de supervision et de gestion automatisée des incidents IT et ERP basée sur une approche AIOps »*
- **Contexte :** Projet de Fin d'Année (PFA) réalisé en binôme (EMSI).
- **Objectif :** Superviser automatiquement une infrastructure IT (backend Spring Boot, ressources hôte/JVM/disque, PostgreSQL 16) et un ERP Odoo 17 (disponibilité applicative + anomalies métier MM et SD), convertir les anomalies persistantes en incidents contextualisés ERP, et offrir un pilotage complet sur 3 espaces web sécurisés (`Responsable IT`, `Technicien IT`, `Consultant ERP`).
- **Stack réelle vérifiée :**
  - **Backend :** Java 21, Spring Boot 3.5.7, Spring Data JPA (Hibernate 6.6.33), Spring Security (BCrypt + JWT HS256 maison), Spring Actuator + Micrometer Prometheus, Maven (wrapper 3.9.16).
  - **Frontend :** React 19.3.1, Vite 8.4.0, React Router 7.18.7, Axios 1.21.1, Recharts 3.11.3, Lucide React 1.85.0.
  - **Base de données :** PostgreSQL 16 (production/test sur port `5434`, base `aiops_test` ; base isolée `aiops_it_test` pour les tests d'intégration PostgreSQL ; H2 en mémoire pour les tests automatisés rapides).
  - **Supervision & ERP :** Docker Compose, Prometheus (`:9090`), Grafana (`:3000`), cAdvisor (`:8081`), Blackbox Exporter (`:9115`), PostgreSQL Exporter (`:9187`), Odoo 17 (`aiops_test_odoo:8070`).

---

## 2. Architecture, ports et flux réels

- **Frontend React (`http://localhost:5173`)** → appels REST `http://localhost:8080/api/**` (+ `/actuator/health`) avec `Authorization: Bearer <JWT>`.
- **Backend Spring Boot (`http://localhost:8080`)** :
  - Persiste dans PostgreSQL `jdbc:postgresql://localhost:5434/aiops_test` (rôle `aiops`, `ddl-auto=update`).
  - Expose `/actuator/prometheus` scrapé par `aiops_prometheus` via `host.docker.internal:8080`.
  - Interroge `http://localhost:9090/api/v1/query` (PromQL), `http://localhost:8070/web/health` (Odoo HTTP), PostgreSQL JDBC, et `http://localhost:8070/jsonrpc` (Odoo 17 JSON-RPC 2.0 pour MM & SD).
- **Prometheus (`:9090`)** scrape toutes les 15 s : lui-même, `cadvisor:8080`, `host.docker.internal:8080/actuator/prometheus`, `blackbox_exporter:9115` (ciblant `http://aiops_test_odoo:8069/web/health`), `postgres_exporter:9187` (ciblant `aiops_test_db:5432/aiops_test`). **Pas d'Alertmanager.**
- **Grafana (`:3000`)** lit Prometheus (`prometheus-aiops`) et affiche 1 dashboard provisionné (`aiops-global-overview.json`, 10 panneaux). **Grafana ne crée aucun incident.**
- **Environnements locaux observés :**
  - Backend : `C:\Users\DELL\IdeaProjects\aiops-backend`
  - Frontend : `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\aiops-frontend`
  - Monitoring : `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\aiops-monitoring` *(contient aussi un ancien prototype Python FastAPI inutilisé dans `aiops-monitoring/aiops-backend`)*
  - Odoo test : `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\odoo-aiops-test` (`aiops_test_odoo:8070`, `aiops_test_db:5434`)
  - Odoo original (**INTERDIT D'Y TOUCHER**) : `C:\Users\DELL\OneDrive - Ecole Marocaine des Sciences de l'Ingénieur\Documents\odoo-docker` (`odoo_app:8069`, `odoo_db:5432`)

---

## 3. État réel du projet (fait vérifié)

| Domaine / Fonctionnalité | État réel | Précision |
|---|---|---|
| Gestion CRUD incidents, filtres combinables (6 params), dashboard stats | **Implémentée, testée, validée** | Contrats JSON stabilisés, 404/400/409 propres (`GlobalExceptionHandler`) |
| Historique & traçabilité d'audit (12 `HistoryAction`, trace `DELETED` durable) | **Implémentée, testée, validée** | Acteur `SYSTEM` pour l'automatique, rollback transactionnel testé |
| Gestion techniciens, affectation/réaffectation, priorité | **Implémentée, testée, validée** | 4 techniciens seedés sans doublons, pas de statut `ASSIGNED` |
| Cycle interventions technicien (prise en charge, diagnostic, actions, rapport, résolution) | **Implémentée, testée, validée** | `IncidentIntervention` séparée + derniers champs synchronisés sur `Incident` |
| Qualification ERP (`MM`, `SD`, `FI`, `TRANSVERSAL`, `NON_DETERMINE`) | **Implémentée, testée, validée** | Ne modifie jamais `severity`/`priority` ; file `/unqualified` + `/erp` |
| Authentification réelle BCrypt + JWT HS256 + RBAC 3 rôles + isolation technicien | **Implémentée, testée, validée** | 6 comptes seedés, logout révocatoire en mémoire, anti-spoofing `technicianId` |
| Moteur AIOps 13 règles infra/services (CPU, RAM, Disque, Backend, PG, Odoo health/slow) | **Implémentée, testée** (`ODOO_UNAVAILABLE` **validée en live**) | `consecutive-checks=2`, protection `IN_PROGRESS`, `POSTGRES_UNAVAILABLE` mémoire si base partagée KO |
| Règles AIOps ERP Odoo 17 : `STOCK_CRITICALLY_LOW` (MM) & `SALES_ORDER_DELAYED` (SD) | **Implémentée, testée (25 tests), validée en live sur `aiops_test`** | JSON-RPC 2.0, déduplication `@JsonIgnore anomaly_key`, auto-résolution ciblée `NEW` seul |
| Frontend React (3 espaces, 19 pages, Axios JWT, `RoleGuard`, Recharts) | **Implémentée, validée manuellement** | **Partiel sur MM/SD** : `labels.js`/`SupervisionPage.jsx` listent encore 13 règles (MM/SD visibles en secours dans `AiopsRulesPage`) ; pas de tests unitaires JS |
| Règle métier ERP FI (comptabilité), Alertmanager externe, CRUD utilisateurs UI, Flyway, ML prédictif | **Non réalisée** | Hors périmètre actuel (perspectives rapport) |

---

## 4. Résumé Backend (`com.aiops.backend`)

- **5 Entités JPA :** `Incident` (`incidents`, index `(anomaly_key, status)`), `IncidentHistory` (`incident_history`, FK `incident_id` nullable + `incident_reference_id`), `IncidentIntervention` (`incident_interventions`), `Technician` (`technicians`), `UserAccount` (`user_accounts`, `@OneToOne` vers `Technician`).
- **4 Statuts stricts (`IncidentStatus`) :** `NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`.
- **3 Rôles (`UserRole`) :** `RESPONSABLE_IT`, `TECHNICIEN_IT`, `CONSULTANT_ERP`.
- **15 `AnomalyType` :** `BACKEND_UNAVAILABLE`, `HIGH_RESPONSE_TIME`, `HIGH_HTTP_ERROR_RATE`, `HIGH_CPU`, `CPU_HIGH`, `HIGH_MEMORY`, `MEMORY_HIGH`, `DISK_LOW`, `POSTGRES_UNAVAILABLE`, `DB_CONNECTIONS_HIGH`, `DB_POOL_SATURATED`, `ODOO_UNAVAILABLE`, `ODOO_SLOW`, `STOCK_CRITICALLY_LOW`, `SALES_ORDER_DELAYED`.
- **14 Services :** `AnomalyDetectionService`, `MonitoringScheduler`, `PrometheusService`, `OdooHealthService`, `OdooErpClientService`, `PostgresHealthService`, `IncidentService`, `IncidentHistoryService`, `IncidentInterventionService`, `ErpContextService`, `ErpQualificationService`, `DashboardService`, `TechnicianService`, `AuthService`.
- **8 Contrôleurs (33 endpoints `/api/**`) :**
  - Public : `GET /api/health`, `POST /api/auth/login`, `GET /actuator/health|prometheus|info`
  - Authentifié : `GET /api/auth/me`, `POST /api/auth/logout`
  - `RESPONSABLE_IT` seul : `/api/monitoring/{backend,cpu,memory,odoo,postgresql,overview}`, `/api/anomalies/{detect,rules}`, `GET /api/technicians`, `POST /api/incidents`, `DELETE /api/incidents/{id}`, `PATCH /api/incidents/{id}/{assign,priority,status}`
  - `TECHNICIEN_IT` seul (ownership vérifié via JWT) : `GET /api/incidents/assigned/me`, `PATCH /api/incidents/{id}/take-charge`, `POST /api/incidents/{id}/interventions`, `PATCH /api/incidents/{id}/resolve`
  - `CONSULTANT_ERP` seul : `POST` & `PUT /api/incidents/{id}/erp-qualification`
  - Partagés : `GET /api/dashboard/stats` (3 rôles), `GET /api/incidents/assigned/{technicianId}` (`RESPONSABLE_IT` + `TECHNICIEN_IT` sur son ID), `GET /api/incidents/unqualified` & `/api/incidents/erp` (`CONSULTANT_ERP` + `RESPONSABLE_IT`), `GET /api/incidents`, `/{id}`, `/{id}/history`, `/{id}/interventions`, `/{id}/erp-qualification` (3 rôles, filtrés aux seuls incidents affectés pour `TECHNICIEN_IT`).

---

## 5. Résumé Frontend (`aiops-frontend`)

- **Authentification :** `LoginPage.jsx` (`/login`), `RoleProvider.jsx` (revalide `/api/auth/me`), `RoleGuard.jsx` (redirection `/login` ou 403), `api.js` (Bearer JWT + intercepteur 401).
- **Espace Responsable IT (`/responsable-it`) :** `ITManagerDashboard`, `IncidentsPage`, `IncidentDetailPage`, `TechniciansPage`, `SupervisionPage`, `AiopsRulesPage`, `ManagerHistoryPage`.
- **Espace Technicien IT (`/technicien-it`) :** `TechnicianDashboard`, `MyIncidentsPage`, `QueuePage` (`/a-traiter`), `InterventionsPage`, `TechnicianIncidentPage`, `TechnicianHistoryPage`.
- **Espace Consultant ERP (`/consultant-erp`) :** `ErpDashboard`, `ErpIncidentsPage`, `QualificationQueuePage`, `ProcessesPage`, `ErpIncidentPage`, `ErpHistoryPage`.
- **Services API (`src/services/`) :** `api.js`, `authService.js`, `dashboardService.js`, `incidentService.js`, `erpService.js`, `monitoringService.js`, `technicianService.js`.

---

## 6. Résumé ERP Odoo 17 & Supervision

- **Base cible :** `aiops_test` dans `aiops_test_db` (`aiops_test_odoo:8070`, login admin `admin@aiops.local`).
- **Modules installés dans `aiops_test` :** `stock`, `purchase`, `sale`, `sale_management`, `sale_stock`, `account`.
- **Règle MM (`STOCK_CRITICALLY_LOW`) :** interroge `stock.warehouse.orderpoint` (`active=true`, `product_min_qty > 0`) + `product.product` (`active=true`, `detailed_type='product'`). Déclenche si `qty_on_hand < product_min_qty` (`<= 0` → `CRITICAL`, sinon `HIGH`). Clé : `STOCK_CRITICALLY_LOW:PRODUCT:<pid>:ORDERPOINT:<opid>`. Service : `Odoo Purchase` → module `MM`, `Gestion des achats`. **Aucun seuil global arbitraire.**
- **Règle SD (`SALES_ORDER_DELAYED`) :** interroge `sale.order` (`state='sale'`, `delivery_status IN ('pending','started','partial')`) + `stock.picking`. Date retenue : `commitment_date`, sinon `stock.picking.scheduled_date` (jamais `date_deadline`), sinon `expected_date > date_order`. En retard si dépassée en UTC (`>= 48h` → `CRITICAL`, sinon `HIGH`). Clé : `SALES_ORDER_DELAYED:ORDER:<oid>`. Service : `Odoo Sales` → module `SD`, `Gestion des ventes`.
- **Scheduler :** `MonitoringScheduler` (toutes les 30 s, `consecutive-checks=2`, `synchronized`), auto-résolution ciblée `NEW` uniquement, zéro action MM/SD si Odoo DOWN ou erreur JSON-RPC.

---

## 7. Commandes de démarrage et de test (sans secret)

- **Démarrer Odoo test :** `docker compose up -d` dans `odoo-aiops-test/`.
- **Démarrer Monitoring :** `docker compose up -d` dans `aiops-monitoring/`.
- **Démarrer Backend :** définir `AIOPS_ODOO_USERNAME=admin@aiops.local` et `AIOPS_ODOO_PASSWORD=<votre_mdp>` (plus optionnellement `AIOPS_JWT_SECRET`), puis lancer Spring Boot (port `8080`).
- **Démarrer Frontend :** `npm run dev` dans `aiops-frontend/` (port `5173`).
- **Tests H2 isolés (134 tests) + build JAR offline :** `mvn -o -B clean package` (avec `-DargLine=-javaagent:<chemin_byte-buddy-agent.jar>` sous Windows si nécessaire).
- **Tests PostgreSQL isolés (3 tests sur `aiops_it_test`, jamais `aiops_test`) :** `mvn -o -B test -Dtest=PostgresIntegrationTest -Daiops.pg.test=true`.

---

## 8. Décisions d'architecture et contraintes impératives

1. **Ne jamais toucher** à l'environnement Odoo original (`odoo_app:8069`, `odoo_db:5432`, dossier `odoo-docker`).
2. Travailler exclusivement sur `aiops_test` pour les démos et `aiops_it_test` / H2 pour les tests automatisés ; ne jamais supprimer ni réinitialiser `aiops_test`.
3. Ne jamais réécrire l'architecture, ne pas ajouter de 5e statut (conserver `NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`), ne pas supprimer d'endpoints ni casser le contrat JSON `Incident` (`anomalyKey` reste `@JsonIgnore`).
4. Ne jamais inventer de seuil MM global hors `stock.warehouse.orderpoint`.
5. Ne jamais auto-résoudre un incident `IN_PROGRESS`, et ne jamais auto-résoudre MM/SD si Odoo est indisponible ou en erreur RPC.
6. Ne jamais casser `ODOO_UNAVAILABLE` ni le système d'authentification JWT/BCrypt/RBAC.
7. Ne jamais stocker de secret en clair dans le code, Git ou la documentation.
8. Toujours exécuter la suite Maven H2 + PostgreSQL après toute modification backend.

---

## 9. Répartition du travail en binôme (constat vs proposition)

- **Constat factuel dans le code :** le dépôt ne contient pas d'historique Git (`.git` absent) permettant d'attribuer formellement chaque fichier à un auteur précis.
- **Proposition d'organisation cohérente pour la fin du PFA et la rédaction :**
  - **Membre 1 (Backend, AIOps & ERP Odoo) :** architecture Spring Boot, sécurité JWT/RBAC, moteur de détection 15 règles, intégration JSON-RPC Odoo 17 (MM/SD), persistance PostgreSQL, tests Maven H2/PG, chapitres Conception/Backend/AIOps/ERP/Tests du rapport.
  - **Membre 2 (Frontend React, Monitoring & Documentation fonctionnelle) :** mise à jour mineure `labels.js`/`SupervisionPage.jsx` pour les 2 règles MM/SD (si décidée), captures d'écran des 3 espaces et dashboards Grafana/Prometheus, étude de l'existant, analyse des besoins, diagrammes UML propres, chapitres Contexte/Besoins/Frontend/Résultats du rapport.
  - **Dépendances clés :** toute modification de DTO backend (`ErpIncidentSummaryResponse`, `AnomalyDetectionService.getRulesSummary`) doit être synchronisée avec les services/composants React correspondants ; les captures de soutenance dépendent du démarrage simultané de Docker (Odoo test + Monitoring), Backend (`:8080`) et Frontend (`:5173`).
