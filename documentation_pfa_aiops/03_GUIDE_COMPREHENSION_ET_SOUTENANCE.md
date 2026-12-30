# 03 — Guide Pédagogique de Compréhension et Préparation à la Soutenance

> **Objectif :** Vous permettre de comprendre chaque brique de la plateforme avec des mots simples, d'expliquer clairement vos choix techniques à votre encadrante et au jury, et d'anticiper les questions délicates avec des réponses rigoureuses et honnêtes.

---

## 1. Les 20 notions clés expliquées simplement (avec exemples réels du projet)

### 1. AIOps (*Artificial Intelligence / Algorithmic IT Operations*)
- **Principe simple :** Automatiser l'exploitation informatique en reliant l'observation (métriques, sondes) à l'action (création, enrichissement, priorisation et résolution d'incidents) sans attendre qu'un humain regarde un écran.
- **Rôle dans le projet :** Cœur de notre plateforme : `AnomalyDetectionService` analyse 15 signaux IT et ERP toutes les 30 secondes et transforme les dérives persistantes en incidents métier contextualisés.
- **Pourquoi ce choix :** Répondre à la surcharge d'alertes manuelles et faire le pont entre l'infrastructure (CPU, RAM, BDD) et l'impact ERP (`MM`, `SD`, `FI`).
- **Fonctionnement technique :** Collecte multi-sources → comparaison aux seuils centralisés (`AnomalyDetectionProperties`) → confirmation sur `2` vérifications consécutives → création dédupliquée + enrichissement `ErpContextService` → auto-résolution si `NEW`.
- **Exemple concret :** Lorsque le produit `[DEMO-AIOPS-MM] Capteur Industriel Test` passe de 15 à 4 unités (seuil min = 10), AIOps crée automatiquement l'incident `#31` (`STOCK_CRITICALLY_LOW`, module `MM`, priorité `CRITICAL`, acteur `SYSTEM`).
- **Question encadrante :** *« Où est l'intelligence dans votre approche AIOps s'il n'y a pas de Deep Learning ? »*  
  **Réponse attendue :** *« L'AIOps ne se réduit pas au Machine Learning : le Gartner définit aussi l'automatisation algorithmique par corrélation multi-sources, réduction du bruit (anti-faux-positifs multi-contrôles), déduplication par entité, contextualisation métier ERP et auto-remédiation/auto-résolution. Notre architecture découplée permet d'ajouter ultérieurement un module prédictif ML sans modifier le cycle de vie des incidents. »*

### 2. Monitoring (Supervision)
- **Principe simple :** Observer en permanence l'état de santé d'un système (est-il allumé ? rapide ? saturé ?) comme le tableau de bord d'une voiture.
- **Rôle dans le projet :** Surveiller 4 couches : ressources système, backend Spring Boot, base PostgreSQL et ERP Odoo 17.
- **Fonctionnement technique :** Prometheus récupère des métriques toutes les 15 s ; Spring Boot interroge aussi directement Odoo `/web/health` et PostgreSQL JDBC.
- **Exemple concret :** La page `/responsable-it/supervision` (`SupervisionPage.jsx`) affiche en direct la latence Odoo en ms, l'état `UP/DOWN` de PostgreSQL et le CPU JVM.

### 3. Métriques
- **Principe simple :** Mesures numériques horodatées (ex. CPU à `18.5 %`, connexions SQL à `12`, latence HTTP à `42 ms`).
- **Rôle dans le projet :** Matière première exploitée par `PrometheusService` (20 requêtes PromQL) et `Grafana`.
- **Exemple concret :** `100 * sum(jvm_memory_used_bytes{area="heap"}) / sum(jvm_memory_max_bytes{area="heap"})` mesure le pourcentage réel de mémoire Heap JVM utilisée.

### 4. Anomalie
- **Principe simple :** Situation anormale mesurée à un instant donné (un seuil dépassé ou une sonde en échec).
- **Différence avec un incident :** Une anomalie ponctuelle (ex. 1 pic CPU isolé pendant 10 s) **ne crée pas** immédiatement d'incident ; elle doit être confirmée (`2/2` contrôles consécutifs) pour devenir un incident.
- **Exemple concret :** Lors du 1er contrôle d'une commande `S00025` en retard, le log affiche `Anomalie transitoire SALES_ORDER_DELAYED (1/2) — en attente de confirmation`.

### 5. Incident
- **Principe simple :** Dossier persistant en base de données (`incidents`) représentant un problème confirmé qui doit être suivi, affecté, qualifié, résolu et audité.
- **Fonctionnement technique :** Entité `Incident.java` portée par 4 statuts (`NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`), associée à un technicien, un contexte ERP, des interventions et un historique.
- **Exemple concret :** L'incident `#32` (`Commande client en retard : S00025`) a été persisté dans PostgreSQL `aiops_test` avec son historique `CREATED` puis `AUTO_RESOLVED`.

### 6. Scheduler (Planificateur)
- **Principe simple :** Un « réveil » intégré au backend qui relance automatiquement une tâche à intervalle régulier.
- **Rôle dans le projet :** `MonitoringScheduler.java` (`@Scheduled(fixedDelayString = "${aiops.monitoring.fixed-delay-ms:30000}")`) exécute `detectAnomalies()` toutes les 30 secondes.
- **Pourquoi `fixedDelay` et pas `fixedRate` :** `fixedDelay` attend la fin de l'exécution précédente avant de compter 30 s, évitant l'empilement de tâches si un appel réseau est lent. Désactivable en tests via `aiops.monitoring.enabled=false`.

### 7. API REST
- **Principe simple :** Ensemble d'adresses HTTP standardisées (`GET`, `POST`, `PUT`, `PATCH`, `DELETE`) échangeant du JSON entre le frontend React et le backend Spring Boot.
- **Rôle dans le projet :** 33 endpoints `/api/**` répartis dans 8 contrôleurs.
- **Exemple concret :** `PATCH /api/incidents/9/assign` affecte un technicien ; `GET /api/incidents/99999` retourne proprement `HTTP 404` JSON via `GlobalExceptionHandler`.

### 8. JWT (*JSON Web Token*)
- **Principe simple :** Un « badge d'accès numérique » signé cryptographiquement par le backend lors de la connexion, présenté par le navigateur dans l'en-tête `Authorization: Bearer <token>` à chaque requête.
- **Pourquoi ce choix :** Architecture **stateless** (pas de session serveur en mémoire), idéale pour une SPA React consommant une API REST.
- **Fonctionnement technique :** `JwtService.java` signe le jeton en `HMAC-SHA256` (`HS256`) directement avec le JDK (`javax.crypto.Mac`, sans librairie tierce). Il embarque `uid`, `sub`, `name`, `role`, `tid` (ID technicien), `jti` (ID unique révocable au logout) et `exp` (8 h par défaut). `JwtAuthenticationFilter` vérifie la signature, l'expiration, la non-révocation et relit le compte en base à chaque requête.

### 9. BCrypt
- **Principe simple :** Algorithme qui transforme un mot de passe en empreinte irréversible avec un sel aléatoire unique. Même si la base de données est lue, personne ne peut retrouver le mot de passe en clair.
- **Fonctionnement technique :** `BCryptPasswordEncoder` (coût 10) dans `SecurityConfig.java`, vérifié lors du login via `passwordEncoder.matches(rawPassword, account.getPasswordHash())`.

### 10. ORM (*Object-Relational Mapping*)
- **Principe simple :** Traducteur automatique entre les objets Java (ex. `Incident`) et les lignes des tables SQL PostgreSQL (`incidents`).
- **Pourquoi ce choix :** Évite d'écrire manuellement des centaines de requêtes SQL répétitives tout en gardant un typage Java sécurisé.

### 11. JPA (*Jakarta Persistence API*) & Spring Data JPA
- **Principe simple :** Standard Java définissant les annotations ORM (`@Entity`, `@ManyToOne`, `@Column`), implémenté par Hibernate et simplifié par Spring Data (`IncidentRepository`).
- **Exemple concret :** `IncidentRepository` hérite de `JpaSpecificationExecutor<Incident>` pour combiner dynamiquement 6 filtres backend (`status`, `priority`, `erpModule`, `technicianId`, `businessProcess`, `qualified`).

### 12. Docker & Docker Compose
- **Principe simple :** Empaqueter chaque logiciel (PostgreSQL, Odoo 17, Prometheus, Grafana…) dans une boîte isolée (« conteneur ») avec ses propres dépendances, orchestrée par un fichier YAML.
- **Rôle dans le projet :** Séparer strictement l'environnement Odoo de test (`aiops_test_odoo:8070`, `aiops_test_db:5434`) de l'environnement Odoo original (`odoo_app:8069`, `odoo_db:5432`) et démarrer la pile monitoring en une commande.

### 13. Prometheus
- **Principe simple :** Collecteur et base de données de séries temporelles qui va chercher (« scraper ») toutes les 15 secondes les métriques exposées par les services.
- **Rôle dans le projet :** Centralise les métriques d'Actuator, cAdvisor, Blackbox Exporter et PostgreSQL Exporter ; interrogé en PromQL par `PrometheusService.java` et par Grafana.

### 14. Grafana
- **Principe simple :** Outil de visualisation graphique connecté à Prometheus pour afficher des courbes et voyants en temps réel.
- **Précision cruciale pour le jury :** Grafana sert **exclusivement à la visualisation** (`aiops-global-overview.json`, 10 panneaux). Il ne crée **pas** les incidents : c'est le backend Spring Boot qui exécute la détection et la persistance.

### 15. ERP (*Enterprise Resource Planning* — Odoo 17)
- **Principe simple :** Progiciel centralisant la gestion d'une entreprise : stocks, achats, ventes, facturation, comptabilité.
- **Rôle dans le projet :** Odoo 17 est le système métier supervisé à deux niveaux : **technique** (`/web/health`, disponibilité/latence) et **fonctionnel** (stocks MM et livraisons SD via JSON-RPC).

### 16. Module MM (*Materials Management* — Achats & Stocks)
- **Principe simple :** Gestion des articles stockables, entrepôts, quantités en stock et réapprovisionnements fournisseurs.
- **Rôle dans le projet :** Règle `STOCK_CRITICALLY_LOW` basée **exclusivement** sur les règles de réapprovisionnement Odoo (`stock.warehouse.orderpoint`) où `qty_on_hand < product_min_qty` (`affectedService = "Odoo Purchase"`, `erpModule = "MM"`).

### 17. Module SD (*Sales & Distribution* — Ventes & Livraisons)
- **Principe simple :** Cycle commercial : devis → commande client confirmée → préparation et expédition du bon de livraison (`stock.picking`).
- **Rôle dans le projet :** Règle `SALES_ORDER_DELAYED` surveillant les commandes confirmées (`state = 'sale'`) non totalement livrées (`delivery_status` ∈ `pending`, `started`, `partial`) dont la date promise (`commitment_date`) ou planifiée (`scheduled_date`) est dépassée (`affectedService = "Odoo Sales"`, `erpModule = "SD"`).

### 18. JSON-RPC 2.0
- **Principe simple :** Protocole léger d'appel de méthodes à distance en JSON sur HTTP (`POST /jsonrpc`), nativement supporté par Odoo 17 sans module additionnel à installer.
- **Rôle dans le projet :** `OdooErpClientService.java` appelle `common.authenticate` puis `object.execute_kw` sur `stock.warehouse.orderpoint`, `product.product`, `sale.order` et `stock.picking` avec le `RestTemplate` Spring existant.

### 19. Déduplication
- **Principe simple :** Empêcher la création de 100 tickets identiques si une panne dure 50 minutes (100 cycles du scheduler).
- **Fonctionnement technique :** Deux niveaux :
  1. Règles d'infrastructure : déduplication par couple `(affectedService, anomalyType)` parmi les statuts actifs (`NEW`, `IN_PROGRESS`).
  2. Règles métier ERP MM/SD : déduplication fine par entité grâce à la colonne `@JsonIgnore anomaly_key` (ex. `STOCK_CRITICALLY_LOW:PRODUCT:41:ORDERPOINT:5` ou `SALES_ORDER_DELAYED:ORDER:25`), permettant à deux produits ou deux commandes d'avoir chacun leur incident indépendant tout en bloquant tout doublon pour le même produit/commande.

### 20. Résolution automatique contrôlée
- **Principe simple :** Fermer techniquement (`RESOLVED`) un incident automatiquement lorsque le problème disparaît, sans jamais déranger un technicien qui travaille déjà dessus.
- **Règle d'or vérifiée :** Seuls les incidents au statut **`NEW`** sont auto-résolus (`AUTO_RESOLVED`, acteur `SYSTEM`). Un incident **`IN_PROGRESS`** reste intact avec ses diagnostics et interventions. De plus, en cas de panne Odoo ou d'erreur JSON-RPC, aucune auto-résolution MM/SD n'est déclenchée.

---

## 2. Scénario concret de bout en bout (idéal pour la soutenance)

**Cas réel validé le 19–20/12/2026 sur `aiops_test` :**
1. **État initial sain (automatique) :** Dans Odoo 17 (`aiops_test`), le produit stockable `[DEMO-AIOPS-MM] Capteur Industriel Test` (`id=41`) a une règle de réapprovisionnement `OP/00005` (`min = 10`) et un stock physique `qty_on_hand = 15`. Le scheduler passe : aucun incident n'est créé.
2. **Dérive stock (action dans Odoo) :** Le stock descend à `4` unités (`4 < 10`).
3. **Confirmation anti-faux-positifs (automatique) :** 1er passage du scheduler → streak `1/2` (aucun incident). 2e passage → streak `2/2` → anomalie confirmée.
4. **Création, enrichissement et priorisation (automatique) :** `IncidentService` crée l'incident `#31` (`STOCK_CRITICALLY_LOW`, `severity = HIGH`, `affectedService = "Odoo Purchase"`, `status = NEW`). `ErpContextService` enrichit `erpModule = MM` et `businessProcess = "Gestion des achats"`. `calculatePriority()` calcule `priority = CRITICAL` (car `HIGH + MM`). `IncidentHistoryService` trace `CREATED` par `SYSTEM`.
5. **Escalade sans doublon (automatique) :** Le stock tombe à `0`. Au cycle suivant, `#31` passe en `severity = CRITICAL` sans créer de 2e incident.
6. **Traitement humain (si un technicien intervient) :** Le Responsable IT se connecte sur `/responsable-it`, affecte l'incident à Youssef Benali (`PATCH /assign`) ; le Consultant ERP qualifie la criticité métier (`POST /erp-qualification`) ; le Technicien IT le prend en charge (`NEW → IN_PROGRESS`), saisit son diagnostic (`POST /interventions`) et résout (`PATCH /resolve`). Pendant tout l'état `IN_PROGRESS`, AIOps ne résoudra jamais l'incident automatiquement.
7. **Ou retour à la normale avant prise en charge (automatique) :** Si l'incident est resté `NEW` et que le stock remonte à `15`, le cycle suivant d'AIOps passe automatiquement `#31` à `RESOLVED` avec trace `AUTO_RESOLVED` par `SYSTEM`.

---

## 3. Questions probables de l'encadrante / du jury et réponses attendues

1. **Pourquoi avoir séparé Sévérité technique, Priorité opérationnelle et Criticité métier ?**  
   *Réponse :* Un incident techniquement `HIGH` n'a pas le même impact selon qu'il touche un service de test ou le module `MM`/`SD`/`FI` de l'ERP. La sévérité mesure la gravité technique (constatée par AIOps ou l'IT), la priorité gouverne l'urgence de traitement (escaladée automatiquement en `CRITICAL` pour `HIGH + MM/SD/FI`, ajustable par le Responsable IT), et la criticité métier reflète l'évaluation fonctionnelle du Consultant ERP sans altérer le constat technique initial.

2. **Comment prouvez-vous qu'un Technicien IT ne peut pas modifier l'incident d'un collègue en piratant la requête HTTP ?**  
   *Réponse :* Le contrôle ne se limite pas à React (`RoleGuard`). Côté backend, `SecurityConfig` restreint chaque route par rôle, et `IncidentController` (`enforceTechnicianReadAccess`, `resolveAuthorizedTechnicianId`) vérifie l'identité du technicien directement à partir du `technicianId` issu de la base via le JWT. Toute tentative d'usurpation retourne un `HTTP 403 Forbidden`, vérifié par `AuthAndSecurityIntegrationTest`.

3. **Que se passe-t-il si PostgreSQL tombe alors que les incidents AIOps sont stockés dans la même base `aiops_test` ?**  
   *Réponse :* C'est une limite architecturale connue et assumée de notre environnement académique. `PostgresHealthService` détecte la coupure JDBC (`persistenceAvailable = false`), `AnomalyDetectionService` journalise l'incident en mémoire (`pendingPostgresOutageSince`) sans prétendre l'avoir persisté pendant la panne, et dès le rétablissement de la base, crée automatiquement un incident rétrospectif daté du début de la coupure. En production, on séparerait la base AIOps de la base ERP.

4. **Que se passe-t-il si le backend Spring Boot lui-même s'arrête complètement ?**  
   *Réponse :* Si la JVM Spring Boot est arrêtée, `MonitoringScheduler` s'arrête aussi : le backend ne peut évidemment pas s'auto-enregistrer un incident en base. En revanche, Prometheus détecte immédiatement `up{job="aiops-backend"} == 0` et Grafana l'affiche en rouge (`DOWN`). Pour créer un ticket pendant un arrêt total du backend, il faudrait ajouter Alertmanager + un service externe dédié (perspective documentée dans notre rapport).

5. **Pourquoi ne pas utiliser `qty_forecast` dans Odoo pour la règle MM, ou un seuil minimal par défaut ?**  
   *Réponse :* Deux raisons métier. D'abord, aucun seuil arbitraire dans Spring Boot ne doit contredire le paramétrage de l'ERP : seules les règles de réapprovisionnement actives Odoo (`stock.warehouse.orderpoint` avec `product_min_qty > 0`) font foi. Ensuite, `qty_on_hand` reflète la disponibilité physique réelle dans l'emplacement de la règle ; `qty_forecast` inclut des commandes fournisseurs non encore réceptionnées qui pourraient masquer une rupture réelle en entrepôt.

6. **Pourquoi avez-vous ignoré `stock.picking.date_deadline` lors de la détection des retards SD ?**  
   *Réponse :* Lors de nos tests réels sur Odoo 17 (`aiops_test`), nous avons constaté que lorsqu'une commande confirmée n'a pas de `commitment_date`, Odoo recopie `date_order` dans `date_deadline` même si le transfert est planifié plusieurs jours plus tard (`scheduled_date`). En privilégiant `commitment_date` puis `stock.picking.scheduled_date`, nous avons éliminé les faux positifs sur les commandes planifiées dans le futur (`S00021`–`S00023`).

7. **Pourquoi utiliser H2 pour la majorité des tests si la production utilise PostgreSQL ?**  
   *Réponse :* H2 en mode PostgreSQL (`MODE=PostgreSQL`) permet d'exécuter 134 tests isolés en quelques minutes sans jamais risquer d'altérer les données de `aiops_test`. Pour garantir l'absence d'écart de dialecte SQL/JPA, nous avons complété cette suite par `PostgresIntegrationTest` exécuté sur une base PostgreSQL 16 dédiée (`aiops_it_test`) + des validations en conditions réelles sur `aiops_test`.

8. **Comment évitez-vous qu'une panne d'Odoo ou une erreur réseau ne ferme par erreur les incidents MM/SD ouverts ?**  
   *Réponse :* Si `OdooHealthService` détecte Odoo `DOWN`, l'évaluation MM/SD n'est même pas appelée. Si Odoo est joignable mais qu'un appel JSON-RPC échoue (auth, timeout, réponse corrompue), `OdooErpAccessException` interrompt uniquement le module concerné (MM n'impacte pas SD et réciproquement) avant la phase d'auto-résolution : aucun incident n'est créé ni résolu à tort.

9. **Pourquoi ne pas avoir ajouté de statut `ASSIGNED` ?**  
   *Réponse :* Choix de conception validé dès la Phase 9 (décision D3) pour garder un cycle simple à 4 statuts (`NEW`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`) compatible avec le frontend React existant. L'affectation est portée par `assignedTechnician` + `assignedAt` et tracée via `ASSIGNED`/`REASSIGNED` dans l'historique ; le passage à `IN_PROGRESS` correspond explicitement à la prise en charge effective par le technicien.

10. **Quelles améliorations prioritaires apporteriez-vous si le projet passait en production ?**  
    *Réponse :* 1) Séparer la base PostgreSQL AIOps de la base Odoo ; 2) Mettre à jour `labels.js`/`SupervisionPage.jsx` dans React pour les métadonnées dédiées des règles MM/SD ; 3) Introduire Flyway pour versionner les migrations SQL ; 4) Déployer Prometheus Alertmanager pour couvrir l'arrêt total du backend ; 5) Externaliser la révocation JWT et les compteurs de streaks dans Redis/PostgreSQL ; 6) Dériver systématiquement `performedBy` du JWT sur tous les endpoints (Responsable IT et Consultant ERP inclus).
