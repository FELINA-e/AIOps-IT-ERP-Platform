package com.aiops.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

// Client JSON-RPC dédié pour interroger les modèles métier ERP Odoo 17 (environnement de test uniquement).
// Réutilise RestTemplate et Jackson existants sans aucune dépendance supplémentaire et ne journalise jamais de secret.
@Service
public class OdooErpClientService {

    private static final Logger logger = LoggerFactory.getLogger(OdooErpClientService.class);

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    // Odoo 17 sérialise les datetimes UTC au format "yyyy-MM-dd HH:mm:ss" (parfois avec microsecondes)
    private static final DateTimeFormatter ODOO_DATETIME_FORMATTER = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd HH:mm:ss")
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true)
            .optionalEnd()
            .toFormatter();

    private final String rpcUrl;
    private final String database;
    private final String username;
    private final String password;
    private final boolean mmEnabled;
    private final boolean sdEnabled;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    private final AtomicReference<Integer> cachedUid = new AtomicReference<>();
    private final AtomicInteger requestSequence = new AtomicInteger(1);

    public record OrderpointSnapshot(
            long orderpointId,
            String orderpointName,
            long productId,
            String productName,
            String productReference,
            boolean productActive,
            String productDetailedType,
            Long warehouseId,
            String warehouseName,
            String locationName,
            double qtyOnHand,
            double qtyForecast,
            double minQty,
            boolean active
    ) {
    }

    public record PickingSnapshot(
            long pickingId,
            String name,
            String state,
            String pickingTypeCode,
            LocalDateTime scheduledDateUtc,
            LocalDateTime dateDeadlineUtc
    ) {
    }

    public record SalesOrderSnapshot(
            long orderId,
            String orderName,
            Long partnerId,
            String partnerName,
            String state,
            LocalDateTime dateOrderUtc,
            LocalDateTime commitmentDateUtc,
            LocalDateTime expectedDateUtc,
            String deliveryStatus,
            List<PickingSnapshot> pickings
    ) {
    }

    public static class OdooErpAccessException extends RuntimeException {
        public OdooErpAccessException(String message) {
            super(message);
        }

        public OdooErpAccessException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @Autowired
    public OdooErpClientService(
            @Value("${aiops.odoo.rpc-url:http://localhost:8070/jsonrpc}") String rpcUrl,
            @Value("${aiops.odoo.database:aiops_test}") String database,
            @Value("${aiops.odoo.username:}") String username,
            @Value("${aiops.odoo.password:}") String password,
            @Value("${aiops.odoo.erp.mm.enabled:true}") boolean mmEnabled,
            @Value("${aiops.odoo.erp.sd.enabled:true}") boolean sdEnabled,
            ObjectMapper objectMapper) {

        this(rpcUrl, database, username, password, mmEnabled, sdEnabled, createDefaultRestTemplate(), objectMapper);
    }

    // Constructeur package-private permettant d'injecter un RestTemplate instrumenté dans les tests unitaires
    OdooErpClientService(
            String rpcUrl,
            String database,
            String username,
            String password,
            boolean mmEnabled,
            boolean sdEnabled,
            RestTemplate restTemplate,
            ObjectMapper objectMapper) {

        this.rpcUrl = rpcUrl != null ? rpcUrl.trim() : "";
        this.database = database != null ? database.trim() : "";
        this.username = username != null ? username.trim() : "";
        this.password = password != null ? password : "";
        this.mmEnabled = mmEnabled;
        this.sdEnabled = sdEnabled;
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    private static RestTemplate createDefaultRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        return new RestTemplate(factory);
    }

    public boolean isMmEnabled() {
        return mmEnabled;
    }

    public boolean isSdEnabled() {
        return sdEnabled;
    }

    public boolean isConfigured() {
        return !rpcUrl.isBlank() && !database.isBlank() && !username.isBlank() && !password.isBlank();
    }

    public String getRpcUrl() {
        return rpcUrl;
    }

    public String getDatabase() {
        return database;
    }

    public void clearCachedSession() {
        cachedUid.set(null);
    }

    // ---------- MM : Règles de réapprovisionnement (stock.warehouse.orderpoint + product.product) ----------

    public List<OrderpointSnapshot> fetchActiveOrderpoints() {
        ensureConfigured();

        List<Object> domain = List.of(
                List.of("active", "=", true),
                List.of("product_min_qty", ">", 0)
        );
        Map<String, Object> kwargs = Map.of(
                "fields", List.of(
                        "id", "name", "active", "product_id", "product_min_qty",
                        "qty_on_hand", "qty_forecast", "warehouse_id", "location_id"
                )
        );

        Object rawResult = executeKw("stock.warehouse.orderpoint", "search_read", List.of(domain), kwargs);
        List<Map<String, Object>> orderpointRows = requireRecordList(rawResult, "stock.warehouse.orderpoint");

        if (orderpointRows.isEmpty()) {
            return List.of();
        }

        Set<Long> productIds = new LinkedHashSet<>();
        for (Map<String, Object> row : orderpointRows) {
            Many2OneRef productRef = parseMany2One(row.get("product_id"));
            if (productRef == null || productRef.id() <= 0) {
                throw new OdooErpAccessException(
                        "Données incomplètes sur stock.warehouse.orderpoint : product_id manquant ou invalide");
            }
            productIds.add(productRef.id());
        }

        Map<Long, Map<String, Object>> productsById = fetchProductsById(new ArrayList<>(productIds));

        List<OrderpointSnapshot> snapshots = new ArrayList<>(orderpointRows.size());
        for (Map<String, Object> row : orderpointRows) {
            Long orderpointId = parseLong(row.get("id"));
            Double minQty = parseDouble(row.get("product_min_qty"));
            Double qtyOnHand = parseDouble(row.get("qty_on_hand"));
            Double qtyForecast = parseDouble(row.get("qty_forecast"));
            Boolean active = parseBoolean(row.get("active"));
            Many2OneRef productRef = parseMany2One(row.get("product_id"));
            Many2OneRef warehouseRef = parseMany2One(row.get("warehouse_id"));
            Many2OneRef locationRef = parseMany2One(row.get("location_id"));

            if (orderpointId == null || orderpointId <= 0
                    || minQty == null || !Double.isFinite(minQty)
                    || qtyOnHand == null || !Double.isFinite(qtyOnHand)
                    || active == null
                    || productRef == null) {
                throw new OdooErpAccessException(
                        "Données incomplètes sur une règle de réapprovisionnement Odoo (stock.warehouse.orderpoint)");
            }

            Map<String, Object> productRow = productsById.get(productRef.id());
            if (productRow == null) {
                throw new OdooErpAccessException(
                        "Produit Odoo introuvable dans product.product pour l'identifiant : " + productRef.id());
            }

            String productName = parseOptionalString(productRow.get("name"));
            if (productName == null) {
                productName = productRef.name();
            }
            String productReference = parseOptionalString(productRow.get("default_code"));
            String detailedType = parseOptionalString(productRow.get("detailed_type"));
            Boolean productActive = parseBoolean(productRow.get("active"));

            if (productName == null || detailedType == null || productActive == null) {
                throw new OdooErpAccessException(
                        "Données produit incomplètes dans product.product pour l'identifiant : " + productRef.id());
            }

            String orderpointName = parseOptionalString(row.get("name"));
            if (orderpointName == null) {
                orderpointName = "OP#" + orderpointId;
            }

            snapshots.add(new OrderpointSnapshot(
                    orderpointId,
                    orderpointName,
                    productRef.id(),
                    productName,
                    productReference,
                    productActive,
                    detailedType,
                    warehouseRef != null ? warehouseRef.id() : null,
                    warehouseRef != null ? warehouseRef.name() : "Entrepôt non spécifié",
                    locationRef != null ? locationRef.name() : null,
                    qtyOnHand,
                    qtyForecast != null && Double.isFinite(qtyForecast) ? qtyForecast : qtyOnHand,
                    minQty,
                    active
            ));
        }

        return snapshots;
    }

    private Map<Long, Map<String, Object>> fetchProductsById(List<Long> productIds) {
        if (productIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> kwargs = Map.of(
                "fields", List.of("id", "name", "default_code", "detailed_type", "active")
        );
        Object rawResult = executeKw("product.product", "read", List.of(productIds), kwargs);
        List<Map<String, Object>> rows = requireRecordList(rawResult, "product.product");

        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Long id = parseLong(row.get("id"));
            if (id != null && id > 0) {
                byId.put(id, row);
            }
        }
        return byId;
    }

    // ---------- SD : Commandes clients confirmées et non totalement livrées (sale.order + stock.picking) ----------

    public List<SalesOrderSnapshot> fetchConfirmedUndeliveredSalesOrders() {
        ensureConfigured();

        List<Object> domain = List.of(
                List.of("state", "=", "sale"),
                List.of("delivery_status", "in", List.of("pending", "started", "partial"))
        );
        Map<String, Object> kwargs = Map.of(
                "fields", List.of(
                        "id", "name", "partner_id", "state", "date_order",
                        "commitment_date", "expected_date", "delivery_status", "picking_ids"
                )
        );

        Object rawResult = executeKw("sale.order", "search_read", List.of(domain), kwargs);
        List<Map<String, Object>> orderRows = requireRecordList(rawResult, "sale.order");

        if (orderRows.isEmpty()) {
            return List.of();
        }

        Set<Long> allPickingIds = new LinkedHashSet<>();
        for (Map<String, Object> row : orderRows) {
            allPickingIds.addAll(parseLongList(row.get("picking_ids")));
        }

        Map<Long, PickingSnapshot> pickingsById = fetchPickingsById(new ArrayList<>(allPickingIds));

        List<SalesOrderSnapshot> snapshots = new ArrayList<>(orderRows.size());
        for (Map<String, Object> row : orderRows) {
            Long orderId = parseLong(row.get("id"));
            String orderName = parseOptionalString(row.get("name"));
            String state = parseOptionalString(row.get("state"));
            String deliveryStatus = parseOptionalString(row.get("delivery_status"));

            if (orderId == null || orderId <= 0 || orderName == null || state == null) {
                throw new OdooErpAccessException(
                        "Données incomplètes sur une commande client Odoo (sale.order)");
            }

            Many2OneRef partnerRef = parseMany2One(row.get("partner_id"));
            LocalDateTime dateOrderUtc = parseOptionalOdooDateTime(row.get("date_order"), "date_order");
            LocalDateTime commitmentDateUtc = parseOptionalOdooDateTime(row.get("commitment_date"), "commitment_date");
            LocalDateTime expectedDateUtc = parseOptionalOdooDateTime(row.get("expected_date"), "expected_date");

            List<Long> orderPickingIds = parseLongList(row.get("picking_ids"));
            List<PickingSnapshot> orderPickings = new ArrayList<>(orderPickingIds.size());
            for (Long pickingId : orderPickingIds) {
                PickingSnapshot pk = pickingsById.get(pickingId);
                if (pk != null) {
                    orderPickings.add(pk);
                }
            }

            snapshots.add(new SalesOrderSnapshot(
                    orderId,
                    orderName,
                    partnerRef != null ? partnerRef.id() : null,
                    partnerRef != null ? partnerRef.name() : "Client non spécifié",
                    state,
                    dateOrderUtc,
                    commitmentDateUtc,
                    expectedDateUtc,
                    deliveryStatus,
                    orderPickings
            ));
        }

        return snapshots;
    }

    private Map<Long, PickingSnapshot> fetchPickingsById(List<Long> pickingIds) {
        if (pickingIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> kwargs = Map.of(
                "fields", List.of("id", "name", "state", "picking_type_code", "scheduled_date", "date_deadline")
        );
        Object rawResult = executeKw("stock.picking", "read", List.of(pickingIds), kwargs);
        List<Map<String, Object>> rows = requireRecordList(rawResult, "stock.picking");

        Map<Long, PickingSnapshot> byId = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Long id = parseLong(row.get("id"));
            String name = parseOptionalString(row.get("name"));
            String state = parseOptionalString(row.get("state"));
            if (id == null || id <= 0 || state == null) {
                throw new OdooErpAccessException("Données incomplètes sur un transfert stock.picking Odoo");
            }
            byId.put(id, new PickingSnapshot(
                    id,
                    name != null ? name : "PICK#" + id,
                    state,
                    parseOptionalString(row.get("picking_type_code")),
                    parseOptionalOdooDateTime(row.get("scheduled_date"), "scheduled_date"),
                    parseOptionalOdooDateTime(row.get("date_deadline"), "date_deadline")
            ));
        }
        return byId;
    }

    // ---------- Couche protocole JSON-RPC 2.0 Odoo 17 ----------

    private void ensureConfigured() {
        if (!isConfigured()) {
            throw new OdooErpAccessException(
                    "Configuration JSON-RPC Odoo incomplète (vérifier AIOPS_ODOO_USERNAME / AIOPS_ODOO_PASSWORD)");
        }
    }

    int authenticate() {
        ensureConfigured();
        List<Object> args = List.of(database, username, password, Collections.emptyMap());
        Object result = sendJsonRpc("common", "authenticate", args);
        Long uid = parseLong(result);
        if (uid == null || uid <= 0) {
            cachedUid.set(null);
            throw new OdooErpAccessException(
                    "Échec d'authentification Odoo JSON-RPC pour l'utilisateur '" + username
                            + "' sur la base '" + database + "'");
        }
        int resolvedUid = uid.intValue();
        cachedUid.set(resolvedUid);
        return resolvedUid;
    }

    private int getOrAuthenticateUid() {
        Integer existing = cachedUid.get();
        if (existing != null && existing > 0) {
            return existing;
        }
        return authenticate();
    }

    private Object executeKw(
            String model,
            String method,
            List<Object> positionalArgs,
            Map<String, Object> keywordArgs) {

        int uid = getOrAuthenticateUid();
        try {
            return doExecuteKw(uid, model, method, positionalArgs, keywordArgs);
        } catch (OdooErpAccessException ex) {
            if (isAuthenticationError(ex.getMessage())) {
                logger.info("Session JSON-RPC Odoo expirée ou rejetée, nouvelle tentative d'authentification...");
                cachedUid.set(null);
                int refreshedUid = authenticate();
                return doExecuteKw(refreshedUid, model, method, positionalArgs, keywordArgs);
            }
            throw ex;
        }
    }

    private Object doExecuteKw(
            int uid,
            String model,
            String method,
            List<Object> positionalArgs,
            Map<String, Object> keywordArgs) {

        List<Object> args = List.of(database, uid, password, model, method, positionalArgs, keywordArgs);
        return sendJsonRpc("object", "execute_kw", args);
    }

    private Object sendJsonRpc(String service, String method, List<Object> args) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("service", service);
        params.put("method", method);
        params.put("args", args);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("method", "call");
        payload.put("params", params);
        payload.put("id", requestSequence.getAndIncrement());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        try {
            String jsonBody = objectMapper.writeValueAsString(payload);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    rpcUrl,
                    new HttpEntity<>(jsonBody, headers),
                    String.class
            );

            String responseBody = response.getBody();
            if (responseBody == null || responseBody.isBlank()) {
                throw new OdooErpAccessException("Réponse JSON-RPC Odoo vide (" + service + "." + method + ")");
            }

            Map<String, Object> parsed = objectMapper.readValue(responseBody, new TypeReference<>() {});
            if (parsed == null) {
                throw new OdooErpAccessException("Réponse JSON-RPC Odoo nulle (" + service + "." + method + ")");
            }

            if (parsed.containsKey("error") && parsed.get("error") != null) {
                String rpcErrorDetail = extractRpcErrorMessage(parsed.get("error"));
                throw new OdooErpAccessException(
                        "Erreur JSON-RPC Odoo (" + service + "." + method + ") : " + rpcErrorDetail);
            }

            if (!parsed.containsKey("result")) {
                throw new OdooErpAccessException(
                        "Réponse JSON-RPC Odoo invalide : champ 'result' absent (" + service + "." + method + ")");
            }

            return parsed.get("result");

        } catch (OdooErpAccessException ex) {
            throw ex;
        } catch (HttpStatusCodeException ex) {
            throw new OdooErpAccessException(
                    "Erreur HTTP Odoo JSON-RPC (" + service + "." + method + ") : HTTP "
                            + ex.getStatusCode().value(),
                    ex
            );
        } catch (ResourceAccessException ex) {
            throw new OdooErpAccessException(
                    "Odoo JSON-RPC inaccessible ou délai de réponse dépassé (" + rpcUrl + ")",
                    ex
            );
        } catch (Exception ex) {
            throw new OdooErpAccessException(
                    "Réponse JSON-RPC Odoo illisible ou invalide (" + service + "." + method + ")",
                    ex
            );
        }
    }

    private String extractRpcErrorMessage(Object errorObj) {
        if (errorObj instanceof Map<?, ?> errMap) {
            Object dataObj = errMap.get("data");
            if (dataObj instanceof Map<?, ?> dataMap) {
                Object name = dataMap.get("name");
                Object msg = dataMap.get("message");
                if (name != null || msg != null) {
                    return (name != null ? name + " - " : "") + (msg != null ? msg : "");
                }
            }
            Object message = errMap.get("message");
            if (message != null) {
                return message.toString();
            }
        }
        return errorObj.toString();
    }

    private boolean isAuthenticationError(String message) {
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase();
        return lower.contains("accessdenied") || lower.contains("access denied");
    }

    // ---------- Parseurs défensifs des types JSON-RPC Odoo ----------

    private record Many2OneRef(long id, String name) {
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> requireRecordList(Object rawResult, String modelName) {
        if (!(rawResult instanceof List<?> list)) {
            throw new OdooErpAccessException(
                    "Réponse Odoo invalide pour " + modelName + " : liste d'enregistrements attendue");
        }
        List<Map<String, Object>> records = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new OdooErpAccessException(
                        "Enregistrement Odoo invalide dans " + modelName + " : objet attendu");
            }
            records.add((Map<String, Object>) map);
        }
        return records;
    }

    private Many2OneRef parseMany2One(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) {
            return null;
        }
        if (value instanceof List<?> pair && !pair.isEmpty()) {
            Long id = parseLong(pair.get(0));
            if (id == null || id <= 0) {
                return null;
            }
            String name = pair.size() > 1 && pair.get(1) != null ? pair.get(1).toString().trim() : "";
            return new Many2OneRef(id, name);
        }
        return null;
    }

    private Long parseLong(Object value) {
        if (value == null || value instanceof Boolean) {
            return null;
        }
        if (value instanceof Number num) {
            return num.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Double parseDouble(Object value) {
        if (value == null || value instanceof Boolean) {
            return null;
        }
        if (value instanceof Number num) {
            return num.doubleValue();
        }
        try {
            return Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Boolean parseBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return null;
    }

    private String parseOptionalString(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private List<Long> parseLongList(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new OdooErpAccessException("Champ relationnel Odoo invalide : liste d'identifiants attendue");
        }
        List<Long> ids = new ArrayList<>(list.size());
        for (Object item : list) {
            Long id = parseLong(item);
            if (id != null && id > 0) {
                ids.add(id);
            }
        }
        return ids;
    }

    private LocalDateTime parseOptionalOdooDateTime(Object value, String fieldName) {
        if (value == null || Boolean.FALSE.equals(value)) {
            return null;
        }
        String raw = value.toString().trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw, ODOO_DATETIME_FORMATTER);
        } catch (DateTimeParseException first) {
            try {
                return LocalDateTime.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            } catch (DateTimeParseException second) {
                throw new OdooErpAccessException(
                        "Format de date Odoo invalide pour le champ '" + fieldName + "' : " + raw,
                        second
                );
            }
        }
    }
}
