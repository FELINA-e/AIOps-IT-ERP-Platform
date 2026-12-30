# 02 — Documentation Fonctionnelle — Plateforme PFA AIOps IT & ERP

> **Projet :** Conception et développement d'une plateforme intelligente de supervision et de gestion automatisée des incidents IT et ERP basée sur une approche AIOps.  
> **Objet :** Décrire fidèlement la problématique, les objectifs, les acteurs, les processus métier, les règles de gestion et le cycle de vie complet des incidents tels qu'ils sont réellement implémentés dans la plateforme.

---

## 1. Problématique

### 1.1 Limites de la supervision traditionnelle
Dans un système d'information combinant infrastructure IT (serveurs, conteneurs, bases de données, API) et progiciel de gestion intégré (**ERP**, ici Odoo 17), les outils classiques de supervision (graphes de métriques, vérifications manuelles, journaux isolés) souffrent de quatre insuffisances majeures :
1. **Supervision passive et cloisonnée :** des tableaux de bord techniques (CPU, RAM, connexions SQL) existent, mais la transformation d'une dérive technique en ticket exploitable reste manuelle et tardive.
2. **Déconnexion entre technique et métier ERP :** une alerte brute (« latence élevée », « service indisponible », « erreur base ») n'indique pas immédiatement quel module ERP (`MM`, `SD`, `FI`, `TRANSVERSAL`) ni quel processus métier (achats, ventes, comptabilité) est impacté.
3. **Bruit d'alertes et faux positifs :** une surcharge ponctuelle de quelques secondes ou une requête isolée peut déclencher des alertes inutiles, ou générer des dizaines de tickets en doublon tant que la panne persiste.
4. **Absence d'un cycle de traitement unifié et traçable :** l'affectation aux techniciens, l'historique des diagnostics, les rapports d'intervention et la qualification métier par un consultant ERP sont souvent dispersés entre plusieurs outils (mails, tableurs, ticketing séparé).

### 1.2 Intérêt d'une approche AIOps
L'approche **AIOps** (*Artificial Intelligence / Algorithmic IT Operations*, ici orientée automatisation intelligente par corrélation de métriques, seuils centralisés, persistance multi-contrôles et enrichissement contextuel ERP) permet :
- De **collecter automatiquement** des signaux multi-sources (métriques système/JVM/HTTP, disponibilité applicative ERP, état base de données et indicateurs métier ERP Odoo).
- De **filtrer le bruit** en confirmant qu'une anomalie persiste sur plusieurs vérifications consécutives avant d'ouvrir un incident.
- De **créer, dédupliquer, enrichir et prioriser automatiquement** les incidents sans intervention humaine initiale.
- De **résoudre automatiquement** un incident lorsque le service revient à la normale — **uniquement s'il n'a pas encore été pris en charge par un technicien** (`NEW`), afin de ne jamais perturber ni effacer un diagnostic humain en cours (`IN_PROGRESS`).

---

## 2. Objectifs du projet

### Objectif général
Concevoir et développer une plateforme web unifiée capable de superviser en continu une infrastructure IT et un ERP Odoo 17, de détecter automatiquement les anomalies techniques et métier, de convertir ces anomalies en incidents contextualisés ERP et de piloter l'ensemble de leur cycle de vie jusqu'à leur clôture avec une traçabilité d'audit complète.

### Objectifs fonctionnels
- Permettre au **Responsable IT** de superviser l'infrastructure, consulter les règles AIOps, créer/affecter/prioriser/suivre/clôturer tous les incidents et auditer leur historique.
- Permettre au **Technicien IT** de consulter exclusivement ses incidents affectés, démarrer leur prise en charge, enregistrer des interventions détaillées (diagnostic, actions, rapport) et déclarer la résolution.
- Permettre au **Consultant ERP** de qualifier les incidents sur le plan fonctionnel (module `MM`, `SD`, `FI`, `TRANSVERSAL` ou `NON_DETERMINE`, processus métier, impact métier, criticité métier, justification) sans altérer leur sévérité technique.
- Garantir un journal d'audit complet horodaté et attribué (`SYSTEM` pour l'automatique, acteur humain pour les opérations manuelles).

### Objectifs techniques
- Centraliser la détection sur 15 règles configurables couvrant 5 domaines (Ressources système, Backend Spring Boot, PostgreSQL, Odoo 17 technique, Processus métier ERP MM & SD).
- Intégrer réellement Odoo 17 (sonde HTTP `/web/health` + protocole JSON-RPC 2.0) et PostgreSQL 16 (JDBC + PostgreSQL Exporter).
- Sécuriser les accès par authentification réelle (BCrypt + JWT) et contrôle d'accès par rôle (RBAC + isolation technicien) vérifié côté backend.
- Valider l'ensemble par des tests automatisés (H2 et PostgreSQL isolés) et des démonstrations en conditions réelles sur Odoo 17 test.

### Objectifs opérationnels
- Réduire le délai de détection (MTTD) grâce à un cycle de supervision toutes les 30 secondes.
- Éliminer les doublons d'incidents actifs (déduplication par couple `(service, type)` ou par entité métier produit/commande).
- Maintenir une séparation stricte entre l'environnement de test (`aiops_test_odoo` / `aiops_test`) et l'environnement Odoo original (`odoo_app` / `odoo_db`).

---

## 3. Solution proposée : fonctionnement de bout en bout

1. **Collecte :** Prometheus collecte toutes les 15 s les métriques du backend (`/actuator/prometheus`), de cAdvisor (CPU/RAM hôte Docker), de Blackbox Exporter (`/web/health` Odoo) et de PostgreSQL Exporter (`pg_up`, connexions). En parallèle, le backend Spring Boot interroge directement `/web/health`, la connexion JDBC PostgreSQL et les modèles métier Odoo 17 en JSON-RPC 2.0.
2. **Détection :** `MonitoringScheduler` appelle `AnomalyDetectionService.detectAnomalies()` toutes les 30 s. Chaque dépassement de seuil incrémente un compteur de confirmation ; l'anomalie est confirmée au bout de `2` vérifications consécutives (`aiops.anomaly.consecutive-checks=2`).
3. **Transformation en incident & déduplication :** `IncidentService.createAutomaticIncident()` vérifie qu'aucun incident actif (`NEW` ou `IN_PROGRESS`) n'existe déjà pour la même anomalie (ou la même entité produit/commande via `anomalyKey`), crée l'incident au statut `NEW` et trace l'événement `CREATED` avec l'acteur `SYSTEM`.
4. **Enrichissement ERP & priorisation :** `ErpContextService.enrichIncident()` associe automatiquement le module ERP (`MM`, `SD`, `FI`, `TRANSVERSAL`, `NON_DETERMINE`), le processus métier et l'impact métier par défaut (sans écraser un impact métier spécifique déjà calculé pour MM/SD). `IncidentService.calculatePriority()` déduit ensuite la priorité opérationnelle.
5. **Traitement humain multi-acteurs :** le Responsable IT affecte l'incident à un technicien actif (et peut ajuster la priorité) ; le Consultant ERP enrichit/valide la qualification fonctionnelle ; le Technicien IT prend en charge (`NEW → IN_PROGRESS`), saisit une ou plusieurs interventions et résout l'incident (`IN_PROGRESS → RESOLVED`) ; le Responsable IT clôture (`CLOSED`).
6. **Auto-résolution contrôlée :** si l'anomalie disparaît alors que l'incident est encore `NEW`, AIOps passe automatiquement l'incident à `RESOLVED` avec l'action `AUTO_RESOLVED` (acteur `SYSTEM`).

---

## 4. Acteurs et espaces métiers (cas d'utilisation réels)

| Acteur (Rôle JWT) | Espace frontend | Fonctionnalités réellement disponibles |
|---|---|---|
| **Responsable IT** (`RESPONSABLE_IT`) | `/responsable-it` | Tableau de bord global (KPI, 3 graphiques Recharts, alertes prioritaires, santé Actuator) ; création manuelle, recherche, filtrage multi-critères, consultation, affectation/réaffectation, modification de priorité, changement de statut et suppression d'incidents ; gestion/vue charge des techniciens ; page **Supervision** (métriques temps réel + déclenchement manuel `GET /api/anomalies/detect` + liens Grafana/Prometheus) ; page **Règles AIOps** (lecture seule des seuils et compteurs) ; **Historique** distinguant créations/résolutions automatiques (`SYSTEM`) et manuelles. |
| **Technicien IT** (`TECHNICIEN_IT`) | `/technicien-it` | Tableau de bord personnel (uniquement ses incidents affectés via `GET /api/incidents/assigned/me`) ; liste **Mes incidents** avec filtres statut/priorité/tri par urgence ; file `/a-traiter` des incidents `NEW` à prendre en charge ; page **Mes interventions** (saisie diagnostic, actions, rapport + résolution directe) ; fiche incident détaillée (`take-charge`, `addIntervention`, `resolve`, consultation historique/interventions/contexte ERP) ; **Historique personnel** des incidents résolus/clôturés et rapports d'intervention. |
| **Consultant ERP** (`CONSULTANT_ERP`) | `/consultant-erp` | Tableau de bord ERP (KPI qualification, cartes MM/SD/FI, file prioritaire à qualifier, top impacts métier) ; **Incidents ERP** avec filtres combinables (`erpModule`, `businessProcess`, `qualified`, `status`, `priority`) ; **File de qualification** (`/api/incidents/unqualified`) ; **Processus métier** (synthèse sur les 5 modules) ; fiche de qualification (`POST` initiale / `PUT` mise à jour : module, processus, impact, criticité métier, justification) affichant distinctement Sévérité technique / Priorité opérationnelle / Criticité métier ; **Historique ERP** avec journal d'audit. |
| **Moteur AIOps** (`SYSTEM`, acteur automatique) | Backend (scheduler) | Détection automatique toutes les 30 s, création d'incidents `NEW` sans doublon, escalade `HIGH → CRITICAL` sur `NEW` (entités MM/SD), résolution automatique `AUTO_RESOLVED` sur `NEW` uniquement, journalisation systématique dans `incident_history`. |

---

## 5. Règles métier vérifiées

### 5.1 Distinction des trois niveaux d'évaluation (règle fondamentale)
Le projet distingue strictement trois concepts qui ne sont jamais confondus (vérifié dans `Incident.java`, `ErpQualificationService.java` et `ErpIncidentPage.jsx`) :
1. **`severity` (Sévérité technique — `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`) :** gravité technique de l'incident (déterminée à la détection ou à la déclaration manuelle). La qualification ERP ne la modifie **jamais**.
2. **`priority` (Priorité opérationnelle — `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`) :** urgence de traitement calculée automatiquement dans `IncidentService.calculatePriority()` :
   - `severity == CRITICAL` → `CRITICAL`
   - `severity == HIGH` et module ERP dans `{MM, SD, FI}` → **`CRITICAL`** (escalade métier)
   - `severity == HIGH` (autres modules) → `HIGH`
   - `severity == MEDIUM` → `MEDIUM` ; `severity == LOW` → `LOW`
   - Modifiable explicitement par le `RESPONSABLE_IT` via `PATCH /api/incidents/{id}/priority` (tracé `PRIORITY_CHANGED`).
3. **`businessCriticality` (Criticité métier ERP — `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`) :** évaluation fonctionnelle renseignée exclusivement par le `CONSULTANT_ERP` lors de la qualification.

### 5.2 Mapping automatique de contextualisation ERP (`ErpContextService.java`)

| Service affecté (`affectedService`) | Module ERP déduit | Processus métier par défaut |
|---|---|---|
| `Odoo Purchase`, `Purchase`, `MM` | `MM` | `Gestion des achats` |
| `Odoo Sales`, `Sales`, `SD` | `SD` | `Gestion des ventes` |
| `Odoo Accounting`, `Accounting`, `FI` | `FI` | `Gestion financière et comptable` |
| `AIops Backend` | `TRANSVERSAL` | `Supervision de la plateforme` |
| `CPU`, `System CPU`, `JVM Memory`, `System Memory` | `TRANSVERSAL` | `Performance du système ERP` |
| `Disk Space` | `TRANSVERSAL` | `Stockage et capacité de l'infrastructure ERP` |
| `Odoo 17`, `Odoo`, `Odoo ERP` | `TRANSVERSAL` | `Accès et disponibilité de l'ERP Odoo 17` |
| `PostgreSQL`, `PostgreSQL Odoo`, `Database` | `TRANSVERSAL` | `Base de données PostgreSQL ERP` |
| Tout autre service non reconnu | `NON_DETERMINE` | `Processus non identifié` |

- Lors d'une création manuelle avec un contexte ERP explicitement renseigné, `ErpContextService` **conserve** les valeurs fournies et ne complète que les champs vides.

### 5.3 Processus métier MM — Détection de stock critique (`STOCK_CRITICALLY_LOW`)
- **Source ERP réelle :** règles de réapprovisionnement Odoo (`stock.warehouse.orderpoint`) associées aux produits stockables (`product.product` avec `detailed_type = 'product'`).
- **Règle métier imposée :** utilisation **exclusive** des règles de réapprovisionnement actives dans Odoo ayant `product_min_qty > 0`. Aucun seuil global ni minimum arbitraire dans Spring Boot.
- **Déclenchement :** `qty_on_hand < product_min_qty` (inégalité stricte ; si `qty_on_hand == product_min_qty`, aucun incident) confirmé sur 2 vérifications consécutives.
- **Sévérité :** `qty_on_hand <= 0` → `CRITICAL` ; `0 < qty_on_hand < product_min_qty` → `HIGH` (priorité `CRITICAL` car module `MM`).
- **Contenu de l'incident :** nom du produit, référence interne (`default_code` si présente), entrepôt et emplacement, quantité physique disponible (`qty_on_hand`), minimum (`product_min_qty`), déficit constaté, ID produit, ID et nom de la règle, impact sur l'approvisionnement.
- **Résolution automatique :** dès que `qty_on_hand >= product_min_qty` (ou règle désactivée), seul l'incident `NEW` correspondant à `STOCK_CRITICALLY_LOW:PRODUCT:<pid>:ORDERPOINT:<opid>` est résolu (`AUTO_RESOLVED`).

### 5.4 Processus métier SD — Détection de commande client en retard (`SALES_ORDER_DELAYED`)
- **Source ERP réelle :** commandes clients Odoo (`sale.order`) et transferts de livraison associés (`stock.picking`).
- **Périmètre :** uniquement les commandes confirmées (`state = 'sale'`) ayant une livraison physique non terminée (`delivery_status IN ('pending', 'started', 'partial')` et au moins un transfert sortant non `done`/`cancel`). Les devis (`draft`, `sent`), commandes annulées (`cancel`), services sans transfert (`delivery_status = False`) et commandes totalement livrées (`full`) sont exclus.
- **Date retenue :** `commitment_date` (date promise) en priorité, sinon `stock.picking.scheduled_date` la plus proche, sinon `expected_date` uniquement si `expected_date > date_order`. Sans date exploitable, la commande est ignorée.
- **Déclenchement & sévérité :** date dépassée en UTC (avec grâce configurable `0 min` par défaut) confirmée sur 2 vérifications : retard `< 48h` → `HIGH`, retard `>= 48h` (`aiops.anomaly.odoo-sales-critical-delay-hours`) → `CRITICAL` (priorité `CRITICAL` car module `SD`).
- **Contenu de l'incident :** numéro de commande, client, ID commande, date de livraison retenue, date promise (si renseignée), statut de livraison, durée de retard formatée, transferts ouverts (`WH/OUT/... [état]`), impact commercial.
- **Résolution automatique :** lorsque la livraison passe à `full` (tous transferts validés `done`) ou que la date n'est plus dépassée, seul l'incident `NEW` de `SALES_ORDER_DELAYED:ORDER:<oid>` est résolu (`AUTO_RESOLVED`).

### 5.5 Règles de qualification ERP manuelle (`ErpQualificationService.java`)
- Première qualification via `POST /api/incidents/{id}/erp-qualification` (retourne `409 Conflict` si déjà qualifié) ; mise à jour via `PUT /api/incidents/{id}/erp-qualification`.
- `erpModule` doit appartenir à `ErpModule` (`MM`, `SD`, `FI`, `TRANSVERSAL`, `NON_DETERMINE`).
- `businessProcess` est **obligatoire** pour `MM`, `SD`, `FI`, `TRANSVERSAL`, et optionnel uniquement pour `NON_DETERMINE`.
- `businessImpact`, `businessCriticality`, `justification` et `performedBy` sont obligatoires.
- Si les 5 valeurs sont strictement identiques à la qualification existante, aucune écriture ni doublon d'historique n'est généré.
- Un incident est considéré `qualified = true` si et seulement si `erpQualifiedAt != null` ET `erpModule` n'est ni vide ni `NON_DETERMINE`.

---

## 6. Cycle de vie complet d'un incident

Les quatre statuts existants sont strictement préservés (décision D3 : aucun statut `ASSIGNED` n'a été ajouté) : **`NEW`**, **`IN_PROGRESS`**, **`RESOLVED`**, **`CLOSED`**.

| Étape | Acteur | Transition de statut | Règles & contrôles appliqués | Événement d'historique |
|---|---|---|---|---|
| 1. Détection & Création | `SYSTEM` ou `RESPONSABLE_IT` | `∅ → NEW` | Déduplication (auto) ; enrichissement ERP ; calcul priorité ; ignore `id` client | `CREATED` |
| 2. Qualification ERP *(à tout moment)* | `CONSULTANT_ERP` | Inchangé | Ne modifie jamais `severity`/`priority` ; évite doublon si identique | `ERP_QUALIFIED` / `ERP_QUALIFICATION_UPDATED` |
| 3. Modification priorité *(à tout moment)* | `RESPONSABLE_IT` | Inchangé | Valide `priority != null` ; no-op si identique | `PRIORITY_CHANGED` |
| 4. Affectation / Réaffectation | `RESPONSABLE_IT` | Inchangé | Refusée si `CLOSED` ou technicien inactif (`400`) ; conserve l'ancien technicien en historique | `ASSIGNED` / `REASSIGNED` |
| 5. Prise en charge | `TECHNICIEN_IT` (affecté) | `NEW → IN_PROGRESS` | Technicien actif + incident affecté à lui + statut `NEW` (`409` sinon) | `TAKEN_IN_CHARGE` |
| 6. Intervention(s) | `TECHNICIEN_IT` (affecté) | Reste `IN_PROGRESS` | Statut `IN_PROGRESS` requis (`409`) ; crée `IncidentIntervention` + met à jour les derniers champs sur `Incident` | `INTERVENTION_ADDED` |
| 7a. Résolution technique | `TECHNICIEN_IT` (affecté) | `IN_PROGRESS → RESOLVED` | Statut `IN_PROGRESS` ; rapport obligatoire + au moins une intervention (ou diagnostic + actions fournis) | `RESOLVED` (+ `INTERVENTION_ADDED` si saisie) |
| 7b. Auto-résolution AIOps | `SYSTEM` | `NEW → RESOLVED` | Uniquement sur `NEW` (jamais `IN_PROGRESS`) ; retour à la normale vérifié | `AUTO_RESOLVED` |
| 8. Réouverture éventuelle | `RESPONSABLE_IT` | `RESOLVED → IN_PROGRESS` | Réinitialise `resolvedAt = null` (via `PATCH /status`) | `STATUS_CHANGED` |
| 9. Clôture | `RESPONSABLE_IT` | `NEW\|IN_PROGRESS\|RESOLVED → CLOSED` | État terminal : aucun changement de statut ni affectation ultérieure (`409`/`400`) | `STATUS_CHANGED` |
| 10. Suppression *(exceptionnelle)* | `RESPONSABLE_IT` | Supprimé | Supprime interventions, détache FK `incident_history`, enregistre trace durable | `DELETED` |

---

## 7. Périmètre synthétique (réalisé vs limites)

- **Complètement développé et validé :** authentification JWT/BCrypt + RBAC 3 rôles, gestion complète des incidents, historique d'audit durable, techniciens & affectations, interventions & diagnostics, qualification ERP, dashboard statistique, 15 règles AIOps (dont MM & SD en JSON-RPC Odoo 17), supervision Prometheus/Grafana/Exporters, 3 espaces React complets, 134 tests H2 + 3 tests PostgreSQL + démos réelles Odoo 17 (`ODOO_UNAVAILABLE`, `STOCK_CRITICALLY_LOW`, `SALES_ORDER_DELAYED`).
- **Partiellement synchronisé :** le frontend `labels.js`/`SupervisionPage.jsx` référence encore les 13 règles Phase 11 (les 2 règles MM/SD s'affichent dans `AiopsRulesPage` via le groupe de secours « Autres règles détectées ») ; `ErpIncidentSummaryResponse` n'affiche pas encore `anomalyType`.
- **Non réalisé (hors périmètre PFA actuel) :** gestion CRUD des comptes utilisateurs/techniciens via UI, Alertmanager externe pour alerter en cas d'arrêt total du backend Spring Boot, persistance Redis/DB de la liste de révocation JWT et des compteurs de confirmation, migrations SQL versionnées Flyway/Liquibase, règle ERP métier pour le module `FI` (comptabilité), modèles de Machine Learning prédictifs (l'approche AIOps actuelle est algorithmique/déterministe par seuils, corrélation et persistance multi-vérifications).
