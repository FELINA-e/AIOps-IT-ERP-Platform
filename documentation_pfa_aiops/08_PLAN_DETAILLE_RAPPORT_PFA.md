# 08 — Plan Détaillé de Rédaction du Rapport Académique PFA

> **Intitulé du mémoire :** *« Conception et développement d'une plateforme intelligente de supervision et de gestion automatisée des incidents IT et ERP basée sur une approche AIOps »*  
> **Usage :** Feuille de route chapitre par chapitre précisant le contenu réel à rédiger, les classes/fichiers à citer, les diagrammes UML à intégrer (issus de `06_DIAGRAMMES_ARCHITECTURE_UML.md`), les captures d'écran à réaliser et les vérifications préalables.

---

## Structure complète en 16 chapitres (ou regroupable en 5 grandes parties académiques)

### Chapitre 1 — Introduction générale
- **Sujets à traiter :** Importance critique des ERP dans les entreprises, convergence IT/ERP, montée de la complexité des infrastructures hybrides (Docker, BDD, API, ERP), annonce de la problématique, des objectifs et du plan du rapport.
- **Éléments du projet à exploiter :** Titre exact, périmètre (Spring Boot + React + Prometheus/Grafana + PostgreSQL + Odoo 17).

### Chapitre 2 — Contexte et problématique
- **Sujets à traiter :** Présentation du contexte académique PFA ; insuffisances de la supervision traditionnelle (alertes silotées, faux positifs, doublons, absence de lien entre métriques techniques et processus ERP `MM`/`SD`/`FI`) ; intérêt de l'approche AIOps.
- **Source interne :** Section 1 de `02_DOCUMENTATION_FONCTIONNELLE.md`.

### Chapitre 3 — Étude de l'existant et état de l'art
- **Sujets à traiter :** Panorama des approches ITSM/supervision (Nagios/Zabbix, Prometheus + Grafana seuls, GLPI/Jira Service Management, plateformes AIOps commerciales comme Dynatrace/Datadog) ; tableau comparatif mettant en évidence le manque d'intégration native ERP Odoo + gestion du cycle de vie des incidents dans les solutions légères.
- **À vérifier avant rédaction :** Citer des sources bibliographiques officielles (documentation Prometheus, Grafana, Odoo 17, définition Gartner de l'AIOps).

### Chapitre 4 — Analyse des besoins
- **Sujets à traiter :** Identification des 4 acteurs (`Responsable IT`, `Technicien IT`, `Consultant ERP`, acteur automatique `SYSTEM`) ; recensement des besoins fonctionnels par espace et des besoins non fonctionnels (sécurité JWT/RBAC, résilience, anti-faux-positifs, isolation de l'environnement Odoo original, maintenabilité, testabilité).
- **Diagramme UML à créer :** Diagramme de cas d'utilisation global (4 acteurs + cas d'utilisation réels : se connecter, superviser, consulter les règles, créer/affecter/prioriser/clôturer un incident, prendre en charge, intervenir, résoudre, qualifier ERP, détecter/auto-résoudre automatiquement).

### Chapitre 5 — Spécifications fonctionnelles et non fonctionnelles
- **Sujets à traiter :** Spécification détaillée des règles métier : distinction `severity` / `priority` / `businessCriticality` ; 4 statuts (`NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`) ; règle MM exclusivement basée sur `stock.warehouse.orderpoint` ; règle SD sur commandes confirmées non livrées ; protection des incidents `IN_PROGRESS` ; matrice RBAC exacte.
- **Tableaux à inclure :** Matrice des rôles/permissions (`01_DOCUMENTATION_TECHNIQUE_COMPLETE.md` §4.3) ; tableau de calcul de priorité (`IncidentService.calculatePriority`).

### Chapitre 6 — Conception générale
- **Sujets à traiter :** Architecture globale 4 tiers (Présentation React, Métier/Sécurité/AIOps Spring Boot, Données PostgreSQL, Supervision Prometheus/Grafana + ERP Odoo 17) ; flux de données synchrones (REST/JSON-RPC) et périodiques (scraping 15 s, scheduler 30 s).
- **Diagramme à intégrer :** **Diagramme 1** (Architecture globale réelle) de `06_DIAGRAMMES_ARCHITECTURE_UML.md`.

### Chapitre 7 — Architecture technique et choix technologiques
- **Sujets à traiter :** Justification argumentée de chaque brique (Java 21, Spring Boot 3.5.7, Spring Security/BCrypt/JWT `HS256`, PostgreSQL 16, React 19/Vite/Axios/Recharts, Docker Compose, Prometheus, Grafana, cAdvisor, Blackbox Exporter, PostgreSQL Exporter, Odoo 17) ; architecture réseau Docker isolant `odoo_app`/`odoo_db` de `aiops_test_odoo`/`aiops_test_db`.
- **Diagramme à intégrer :** **Diagramme 7** (Déploiement Docker & réseaux) + tableau des 9 conteneurs (`01_DOCUMENTATION_TECHNIQUE_COMPLETE.md` §8.2).
- **Fichiers à citer :** `pom.xml`, `aiops-frontend/package.json`, `aiops-monitoring/docker-compose.yml`, `odoo-aiops-test/docker-compose.yml`, `prometheus.yml`, `blackbox.yml`.

### Chapitre 8 — Conception détaillée
- **Sujets à traiter :** Modèle conceptuel/logique de données (5 tables AIOps, détachement de `incident_history`, index `(anomaly_key, status)`), cycle de vie d'un incident, cinématique d'authentification JWT et de détection AIOps.
- **Diagrammes UML à intégrer (tous dans `06_DIAGRAMMES_ARCHITECTURE_UML.md`) :**
  - **Diagramme 2 :** Diagramme de classes UML des 5 entités JPA.
  - **Diagramme 3 :** Diagramme de séquence d'authentification JWT + RBAC.
  - **Diagramme 4 :** Diagramme de séquence du cycle `MonitoringScheduler` → `AnomalyDetectionService`.
  - **Diagramme 5 :** Diagramme d'états `IncidentStatus`.
  - **Diagramme 6 :** Diagramme Entité-Relation (ER) PostgreSQL.
  - *(Optionnel recommandé :)* Diagramme d'activité du traitement complet d'un incident (de la détection `SYSTEM` jusqu'à la clôture `CLOSED`).

### Chapitre 9 — Réalisation Backend (Spring Boot)
- **Sujets à traiter :** Arborescence en 10 packages ; sécurité stateless (`SecurityConfig`, `JwtService`, `JwtAuthenticationFilter`, `TokenRevocationService`, `AuthService`) ; gestion des incidents et transactions (`IncidentService`, `IncidentHistoryService`, `IncidentInterventionService`, `ErpQualificationService`) ; gestion centralisée des exceptions (`GlobalExceptionHandler`) ; tableau synthétique de l'API REST (33 endpoints).
- **Classes à citer :** `SecurityConfig.java`, `JwtService.java`, `Incident.java`, `IncidentService.java`, `IncidentInterventionService.java`, `ErpQualificationService.java`, `GlobalExceptionHandler.java`, `IncidentController.java`.
- **Captures conseillées :** Extrait Postman/Swagger ou réponse JSON structurée (`GET /api/incidents`, `404` propre sur `/api/incidents/99999`, `403` RBAC).

### Chapitre 10 — Réalisation Frontend (React + Vite)
- **Sujets à traiter :** Architecture modulaire (`App.jsx`, `MainLayout.jsx`, `RoleProvider.jsx`, `RoleGuard.jsx`, 7 services Axios, hooks `useAsync`/`useIncident`) ; présentation des 3 espaces métiers (`Responsable IT`, `Technicien IT`, `Consultant ERP`) ; gestion des erreurs API (`parseApiError`) et code-splitting Recharts.
- **Captures d'écran indispensables à réaliser (avec backend + frontend + Docker démarrés) :**
  1. Page de connexion (`LoginPage` — `/login`).
  2. Tableau de bord Responsable IT (KPI + 3 graphiques Recharts + santé Actuator).
  3. Liste des incidents (badges Origine « Automatique AIOps » / « Manuel », sévérité vs priorité, filtres).
  4. Fiche incident Responsable IT (section Détection AIOps, actions d'affectation/priorité/statut, timeline d'audit).
  5. Page Supervision (`/responsable-it/supervision`) et page Règles AIOps (`/responsable-it/regles`).
  6. Tableau de bord et page Mes interventions Technicien IT (prise en charge, saisie diagnostic/actions/rapport).
  7. Tableau de bord Consultant ERP, file de qualification et formulaire de qualification (bandeau 3 niveaux : Sévérité / Priorité / Criticité métier).
  8. Écran `403 Accès refusé` (`RoleGuard`) démontrant la protection inter-espaces.

### Chapitre 11 — Supervision et approche AIOps
- **Sujets à traiter :** Pipeline Prometheus (5 jobs, 20 requêtes PromQL dans `PrometheusService`), cAdvisor, Blackbox Exporter, PostgreSQL Exporter et Grafana (`aiops-global-overview.json`) ; moteur `AnomalyDetectionService` (tableau complet des 15 règles), confirmation multi-contrôles (`consecutive-checks=2`), déduplication et protection absolue des incidents `IN_PROGRESS`.
- **Classes/fichiers à citer :** `MonitoringScheduler.java`, `AnomalyDetectionService.java`, `AnomalyDetectionProperties.java`, `AnomalyType.java`, `PrometheusService.java`, `OdooHealthService.java`, `PostgresHealthService.java`, `prometheus.yml`, `aiops-global-overview.json`.
- **Captures d'écran indispensables :**
  1. Prometheus Targets (`http://localhost:9090/targets` montrant les 5 jobs `UP`).
  2. Dashboard Grafana `AIOps — Supervision Globale IT & ERP` (`http://localhost:3000`).
  3. Réponse JSON de `GET /api/anomalies/rules`.

### Chapitre 12 — Intégration ERP Odoo 17 (MM et SD)
- **Sujets à traiter :** Diagnostic et résolution de la connexion Odoo test (`odoo.conf` monté dans `aiops_test_odoo`, rôle `aiops`) ; installation sécurisée des 4 modules ERP (`stock`, `purchase`, `sale_management`, `sale_stock`) dans `aiops_test` ; protocole JSON-RPC 2.0 dans `OdooErpClientService.java` ; logique détaillée MM (`stock.warehouse.orderpoint`, `qty_on_hand < product_min_qty`) et SD (`sale.order`, `commitment_date` puis `stock.picking.scheduled_date`, exclusion de `date_deadline`) ; contextualisation `ErpContextService` et déduplication par `anomaly_key`.
- **Captures d'écran indispensables :**
  1. Fiche produit + règle de réapprovisionnement dans Odoo 17 (`http://localhost:8070`).
  2. Commande client confirmée en retard + transfert `WH/OUT/...` dans Odoo 17.
  3. Incidents automatiques correspondants (`STOCK_CRITICALLY_LOW` et `SALES_ORDER_DELAYED`) dans l'interface AIOps et leur historique `CREATED` / `AUTO_RESOLVED` par `SYSTEM`.

### Chapitre 13 — Tests et validation
- **Sujets à traiter :** Stratégie de test en 3 niveaux : 1) tests unitaires (`ErpContextServiceTest`, `OdooErpClientServiceTest`), 2) tests d'intégration isolés H2 (134 tests couvrant API, sécurité, transactions, 15 règles, résilience), 3) tests d'intégration PostgreSQL (`PostgresIntegrationTest` sur `aiops_it_test`) + validations réelles sur `aiops_test`.
- **Tableaux à inclure :** Synthèse des 19 fichiers de test (`05_INVENTAIRE_FICHIERS_CLASSES_API.md` §3) et matrice de validation réelle (`07_ETAT_REEL_DU_PROJET_ET_RESTE_A_FAIRE.md` §1).
- **Captures conseillées :** Sortie console Maven (`Tests run: 137, Failures: 0, Errors: 0, Skipped: 3` + `PostgresIntegrationTest: Tests run: 3, Failures: 0`).

### Chapitre 14 — Résultats obtenus
- **Sujets à traiter :** Bilan quantitatif et qualitatif : 15 règles opérationnelles, 33 endpoints sécurisés, 137 tests automatisés réussis, 3 scénarios réels de bout en bout validés sur Odoo 17 (`#21` `ODOO_UNAVAILABLE`, `#31` `STOCK_CRITICALLY_LOW`, `#32` `SALES_ORDER_DELAYED`), conformité aux objectifs initiaux.

### Chapitre 15 — Limites et perspectives
- **Sujets à traiter :** Présentation honnête et lucide des limites (base `aiops_test` partagée, arrêt total du backend sans Alertmanager, révocation JWT/streaks en mémoire, absence de Flyway, synchronisation mineure frontend MM/SD, absence de tests auto JS) et perspectives réalistes (séparation BDD, Alertmanager, règle ERP `FI`, Redis, Flyway, ajout ultérieur d'un module ML de détection de dérives/prédiction de pannes).
- **Source interne :** Section 3 de `07_ETAT_REEL_DU_PROJET_ET_RESTE_A_FAIRE.md`.

### Chapitre 16 — Conclusion générale
- **Sujets à traiter :** Synthèse des apports techniques et méthodologiques du PFA, compétences acquises (Spring Boot, sécurité JWT/RBAC, observabilité Prometheus/Grafana, intégration ERP Odoo JSON-RPC, tests rigoureux) et ouverture vers une exploitation AIOps prédictive.

---

## Liste de contrôle avant rédaction finale du rapport

- [ ] Démarrer Docker (`odoo-aiops-test` + `aiops-monitoring`), Backend (`:8080` avec `AIOPS_ODOO_USERNAME` / `AIOPS_ODOO_PASSWORD`) et Frontend (`:5173`) pour réaliser des captures d'écran propres et à jour.
- [ ] Vérifier qu'aucune capture d'écran ni aucun extrait de code du rapport ne laisse apparaître un mot de passe, un jeton JWT ou une empreinte BCrypt.
- [ ] Décider si le binôme met à jour `aiops-frontend/src/utils/labels.js` et `SupervisionPage.jsx` pour afficher les 15 règles avec leurs libellés MM/SD avant les captures (sinon le mentionner honnêtement dans les limites).
- [ ] Harmoniser la terminologie dans tout le rapport : ne jamais confondre *sévérité technique*, *priorité opérationnelle* et *criticité métier*.
- [ ] Toujours distinguer clairement les règles validées en conditions réelles (`ODOO_UNAVAILABLE`, `STOCK_CRITICALLY_LOW`, `SALES_ORDER_DELAYED`) de celles validées par tests d'intégration automatisés.
