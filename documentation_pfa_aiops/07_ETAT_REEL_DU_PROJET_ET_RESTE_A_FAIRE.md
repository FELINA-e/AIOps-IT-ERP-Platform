# 07 — État Réel du Projet, Décisions Techniques, Limites et Reste à Faire

> **Engagement d'objectivité :** Ce document distingue strictement ce qui est **codé**, **testé automatiquement** (H2 ou PostgreSQL `aiops_it_test`), **validé en conditions réelles** (Odoo 17 / PostgreSQL `aiops_test` / navigateur), **partiel ou incohérent** et **non réalisé**.

---

## 1. Matrice honnête d'avancement réel

| Fonctionnalité | Codé | Testé auto | Validé réel | Statut global | Preuves / Précisions |
|---|---|---|---|---|---|
| Gestion CRUD incidents, filtres (6 critères), 404/400/409, CORS `PATCH` | Oui | H2 (24) + PG (3) | Oui | **Validé** | `IncidentApiIntegrationTest`, `CorsConfigurationTest`, `PostgresIntegrationTest` |
| Dashboard statistique (statuts, priorités, 5 modules ERP dont `NULL`) | Oui | H2 (3) + PG (3) | Oui | **Validé** | `DashboardStatisticsIntegrationTest`, `ITManagerDashboard.jsx` |
| Historique & audit durable (12 actions, `SYSTEM`, suppression détachée) | Oui | H2 (20) + PG (3) | Oui | **Validé** | `IncidentHistoryIntegrationTest`, `IncidentHistoryTransactionalTest` |
| Techniciens, affectation/réaffectation, priorité | Oui | H2 (12) + PG (3) | Oui | **Validé** | `TechnicianAndAssignmentIntegrationTest` |
| Interventions technicien (`take-charge`, `interventions`, `resolve`) | Oui | H2 (10) + PG (3) | Oui | **Validé** | `TechnicianInterventionIntegrationTest`, `MonitoringSchedulerProtectionTest` |
| Qualification ERP (`MM`, `SD`, `FI`, `TRANSVERSAL`, `NON_DETERMINE`) | Oui | H2 (13) + PG (3) | Oui | **Validé** | `ErpQualificationIntegrationTest`, `ErpContextServiceTest` |
| Authentification BCrypt + JWT `HS256` + RBAC 3 rôles + isolation technicien | Oui | H2 (6) + PG (3) | Oui | **Validé** | `AuthAndSecurityIntegrationTest` (tests manuels UI validés) |
| Règles AIOps infra : `HIGH_CPU`, `CPU_HIGH`, `HIGH_MEMORY`, `MEMORY_HIGH`, `DISK_LOW`, `HIGH_RESPONSE_TIME`, `HIGH_HTTP_ERROR_RATE`, `DB_CONNECTIONS_HIGH`, `DB_POOL_SATURATED`, `ODOO_SLOW`, `POSTGRES_UNAVAILABLE` | Oui | H2 (18) | Métriques vérifiées, seuils **non provoqués en live** | **Testé en intégration** | `ExtendedAnomalyDetectionIntegrationTest`, `OdooAndPostgresSupervisionIntegrationTest` (pannes disque/PG partagé non provoquées par sécurité) |
| Règle `BACKEND_UNAVAILABLE` | Oui | H2 | Limite structurelle | **Partiellement validé** | Prometheus détecte `up=0`, mais si le backend est arrêté, le scheduler interne s'arrête aussi |
| Règle `ODOO_UNAVAILABLE` | Oui | H2 (5+) | **Oui (Phase 11.1, `#21`)** | **Validé en réel** | Création + auto-résolution vérifiées sur arrêt/redémarrage de `aiops_test_odoo` |
| Règle ERP MM `STOCK_CRITICALLY_LOW` (Odoo JSON-RPC) | Oui | Unit (11) + H2 (14) | **Oui (`aiops_test`, `#31`)** | **Validé en réel** | 15→0 inc, 4→`HIGH`, 0→`CRITICAL`, 15→`AUTO_RESOLVED` par `SYSTEM` |
| Règle ERP SD `SALES_ORDER_DELAYED` (Odoo JSON-RPC) | Oui | Unit (11) + H2 (14) | **Oui (`aiops_test`, `#32`)** | **Validé en réel** | `draft`→0 inc, `sale -6h`→`HIGH`, picking `done`→`AUTO_RESOLVED` par `SYSTEM` |
| Frontend React 3 espaces (19 pages) | Oui | **0 test auto JS** | Validé manuellement | **Partiellement synchronisé** | **Écart :** `labels.js`/`SupervisionPage.jsx`/`roles.js` référencent encore 13 règles (MM/SD visibles en secours dans `AiopsRulesPage`) |
| Dashboard Grafana (`aiops-global-overview.json`, 10 panneaux) | Oui | N/A | Oui | **Validé (visualisation seule)** | Aucune règle d'alerte Grafana/Alertmanager |
| Règle ERP FI (comptabilité Odoo), CRUD comptes UI, Flyway, ML prédictif | Non | Non | Non | **Non réalisé** | Hors périmètre actuel (perspectives) |

---

## 2. Historique des décisions techniques (vérifiées dans le code et les commentaires)

| Décision | Raison identifiable | Avantages | Limites | Alternatives |
|---|---|---|---|---|
| **Spring Boot 3.5.7 + Java 21** (remplaçant un ancien prototype FastAPI inutilisé) | Écosystème mature JPA/Security/Actuator/Scheduling | Robustesse typée, tests MockMvc complets, packaging JAR autonome | Empreinte mémoire JVM plus élevée que Python/Go | FastAPI, Quarkus, NestJS |
| **JWT `HS256` implémenté avec JDK `Mac`** (`JwtService.java`) | Zéro dépendance tierce supplémentaire (`pom.xml` léger, build hors-ligne garanti) | Contrôle total du code, validation temps constant | Révocation en mémoire (`ConcurrentHashMap`) non partagée multi-instances | `jjwt`, Spring Authorization Server / Keycloak |
| **4 statuts stricts (`NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`) — décision D3** | Préserver la compatibilité frontend et éviter la redondance avec `assignedTechnician` | Machine à états simple et déterministe | Ne distingue pas visuellement « nouveau affecté » de « nouveau non affecté » sans lire le champ technicien | Ajouter un 5e statut `ASSIGNED` |
| **Double stockage des rapports (entité `IncidentIntervention` + derniers champs sur `Incident`) — décision D4** | Conserver un historique complet de toutes les interventions tout en affichant immédiatement le dernier diagnostic sur `Incident` | Requêtes de liste rapides + audit complet multi-interventions | Légère dénormalisation maîtrisée dans `IncidentInterventionService` | Jointure systématique sur la dernière intervention |
| **Détachement FK de `IncidentHistory` + `incidentReferenceId`** | Garantir une trace `DELETED` durable sans erreur de clé étrangère PostgreSQL | Audit immuable même après suppression | Nécessite une requête bulk `@Modifying` avant `deleteById` | Soft-delete (`deletedAt`) sur `Incident` |
| **Champ interne `@JsonIgnore anomalyKey` + index non unique `(anomaly_key, status)`** | Dédupliquer finement par produit/commande MM/SD sans casser `INCIDENT_JSON_KEYS` ni bloquer la recréation après résolution | Zéro régression API/React ; réapparition d'anomalie gérée | Clé interne non visible dans les réponses REST `/api/incidents` | Table séparée `incident_anomaly_links` |
| **MM exclusivement sur `stock.warehouse.orderpoint` + `qty_on_hand`** | Respecter le paramétrage métier réel d'Odoo dans l'entrepôt cible sans seuil arbitraire | Fidélité ERP ; détecte les vraies ruptures physiques | Ne couvre pas les produits sans règle de réapprovisionnement Odoo | Utiliser `qty_forecast` ou un seuil global |
| **SD sur `commitment_date` puis `stock.picking.scheduled_date` (exclusion de `date_deadline`)** | Constat réel sur Odoo 17 : `date_deadline` vaut `date_order` quand `commitment_date` est vide | Zéro faux positif sur les commandes planifiées dans le futur (`S00021`–`S00023`) | Dépend de la bonne tenue des dates dans Odoo | N'utiliser que `commitment_date` |
| **Tests H2 isolés + PostgreSQL opt-in (`aiops_it_test`) — décision D5** | Rapidité et sécurité absolue vis-à-vis de `aiops_test` | 134 tests H2 rapides + 3 tests PG réels non destructifs | Requiert Docker démarré pour la suite PG | Testcontainers PostgreSQL |

---

## 3. Incohérences, limites, risques et plan d'amélioration

| # | Limite / Incohérence réelle observée | Risque | Amélioration proposée | Priorité |
|---:|---|---|---|---|
| 1 | **Base PostgreSQL partagée (`aiops_test`)** entre AIOps et Odoo 17 test | Si `aiops_test_db` tombe, AIOps ne peut persister `POSTGRES_UNAVAILABLE` qu'au rétablissement | Déployer une instance/base PostgreSQL dédiée à AIOps distincte de celle d'Odoo | **Haute** |
| 2 | **Frontend non mis à jour pour MM/SD** (`labels.js` liste 13 règles, `roles.js` indique « 13 règles », `SupervisionPage.jsx` n'affiche que 4 domaines ; `ErpIncidentSummaryResponse` omet `anomalyType`) | `STOCK_CRITICALLY_LOW` et `SALES_ORDER_DELAYED` apparaissent en catégorie générique « Autres règles détectées » sans seuil formaté | Ajouter une catégorie `ERP_BUSINESS` + métadonnées MM/SD dans `labels.js`, mettre à jour `roles.js` et ajouter `anomalyType` à `ErpIncidentSummaryResponse` | **Haute** |
| 3 | **Auto-supervision limitée si le backend s'arrête** (`MonitoringScheduler` s'arrête avec la JVM ; pas d'Alertmanager) | Un arrêt complet du backend n'ouvre pas automatiquement d'incident tant que le backend reste éteint | Ajouter Prometheus Alertmanager avec webhook vers un service léger / e-mail / Slack | **Haute** |
| 4 | **`performedBy` fourni par le client sur endpoints Manager/Consultant** (`IncidentController` assign/priority/status/create/delete et `ErpQualificationController` acceptent le nom envoyé dans le JSON au lieu de l'imposer depuis le JWT) | Un Responsable IT ou Consultant ERP pourrait saisir un autre nom d'auteur dans l'audit | Dériver systématiquement `performedBy = currentUser.fullName()` côté backend comme déjà fait pour `TECHNICIEN_IT` | **Moyenne** |
| 5 | **État en mémoire perdu au redémarrage** (`TokenRevocationService`, `consecutiveBreaches`, clé JWT dynamique si `AIOPS_JWT_SECRET` absent) | Un jeton déconnecté redeviendrait valide si la même clé était conservée, ou toutes les sessions expirent au restart si clé dynamique ; compteurs `1/2` réinitialisés | Fixer `AIOPS_JWT_SECRET` en production et stocker révocations JWT / streaks dans PostgreSQL ou Redis | **Moyenne** |
| 6 | **Absence de migrations versionnées (Flyway/Liquibase)** (`ddl-auto=update`) | Risque de dérive de schéma lors de renommages/suppressions de colonnes en production | Introduire Flyway avec scripts `V1__init.sql`, `V2__...` et passer Hibernate à `validate` | **Moyenne** |
| 7 | **Endpoints Actuator `/actuator/mappings`** accessibles à tout rôle authentifié (`.anyRequest().authenticated()`) et absence de handler `500` générique dans `GlobalExceptionHandler` | Exposition d'informations techniques internes aux rôles non-IT ; format JSON différent sur erreur 500 imprévue | Restreindre `/actuator/mappings` à `RESPONSABLE_IT` (ou le retirer d'exposure) et ajouter un handler `Exception.class` propre | **Moyenne** |
| 8 | **Absence de tests automatisés Frontend** (ni Vitest ni Playwright/Cypress) | Risque de régression visuelle ou d'intégration lors d'évolutions React | Ajouter des tests Vitest sur `errors.js`, `labels.js`, `RoleGuard` et un test E2E | **Moyenne** |
| 9 | **Indexation DB partielle sur `incidents` & `EAGER` fetch** (`assignedTechnician`, `technician`) + 1 `SELECT user_accounts` par requête dans `JwtAuthenticationFilter` | Ralentissement potentiel si la volumétrie atteint plusieurs centaines de milliers d'incidents | Ajouter des index sur `(status)`, `(erp_module)`, `(assigned_technician_id)`, `(detected_at)` et un cache court sur les comptes actifs | **Basse** (à l'échelle PFA) |
| 10 | **Éléments résiduels mineurs** (`aiops-monitoring/aiops-backend/` FastAPI inutilisé, `RoleSelect.jsx` orphelin, 3 méthodes PromQL inutilisées dans `PrometheusService`, absence de CRUD comptes UI et de règle ERP `FI`) | Confusion possible lors d'une relecture de code externe | Archiver le prototype FastAPI, documenter la règle `FI` et le CRUD utilisateurs dans les perspectives | **Basse** |
