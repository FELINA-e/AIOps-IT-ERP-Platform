package com.aiops.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

// Tests unitaires du client JSON-RPC Odoo 17 (protocole, parsing, cache UID et résilience réseau/erreurs)
class OdooErpClientServiceTest {

    private static final String RPC_URL = "http://localhost:8070/jsonrpc";
    private static final String TEST_SECRET = "super-secret-unit-test-token-never-logged";

    private RestTemplate restTemplate;
    private MockRestServiceServer mockServer;
    private OdooErpClientService client;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        mockServer = MockRestServiceServer.createServer(restTemplate);
        client = new OdooErpClientService(
                RPC_URL,
                "aiops_test",
                "admin@aiops.local",
                TEST_SECRET,
                true,
                true,
                restTemplate,
                new ObjectMapper()
        );
    }

    @Test
    void fetchActiveOrderpointsParsesValidOdoo17JsonRpcResponseAndCachesUid() {
        // 1. Authentification JSON-RPC
        mockServer.expect(requestTo(RPC_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"service\":\"common\"")))
                .andExpect(content().string(containsString("\"method\":\"authenticate\"")))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":2}", MediaType.APPLICATION_JSON));

        // 2. search_read sur stock.warehouse.orderpoint
        mockServer.expect(requestTo(RPC_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"stock.warehouse.orderpoint\"")))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "result": [
                            {
                              "id": 4,
                              "name": "OP/00004",
                              "active": true,
                              "product_id": [20, "[E-COM10] Pedal Bin"],
                              "product_min_qty": 10.0,
                              "qty_on_hand": 3.0,
                              "qty_forecast": 5.0,
                              "warehouse_id": [2, "Chicago 1"],
                              "location_id": [28, "CHIC1/Stock"]
                            },
                            {
                              "id": 5,
                              "name": "OP/00005",
                              "active": true,
                              "product_id": [21, "Capteur Sans Ref"],
                              "product_min_qty": 8.0,
                              "qty_on_hand": 0.0,
                              "qty_forecast": 0.0,
                              "warehouse_id": [1, "YourCompany"],
                              "location_id": false
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        // 3. read sur product.product (default_code peut être false sous Odoo 17)
        mockServer.expect(requestTo(RPC_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"product.product\"")))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 3,
                          "result": [
                            {"id": 20, "name": "Pedal Bin", "default_code": "E-COM10", "detailed_type": "product", "active": true},
                            {"id": 21, "name": "Capteur Sans Ref", "default_code": false, "detailed_type": "product", "active": true}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        // 4. Deuxième appel : le UID est en cache, pas de nouvel appel common.authenticate
        mockServer.expect(requestTo(RPC_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"stock.warehouse.orderpoint\"")))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":[]}", MediaType.APPLICATION_JSON));

        List<OdooErpClientService.OrderpointSnapshot> first = client.fetchActiveOrderpoints();
        assertThat(first).hasSize(2);
        assertThat(first.get(0).orderpointId()).isEqualTo(4L);
        assertThat(first.get(0).productId()).isEqualTo(20L);
        assertThat(first.get(0).productName()).isEqualTo("Pedal Bin");
        assertThat(first.get(0).productReference()).isEqualTo("E-COM10");
        assertThat(first.get(0).productDetailedType()).isEqualTo("product");
        assertThat(first.get(0).warehouseName()).isEqualTo("Chicago 1");
        assertThat(first.get(0).locationName()).isEqualTo("CHIC1/Stock");
        assertThat(first.get(0).qtyOnHand()).isEqualTo(3.0);
        assertThat(first.get(0).minQty()).isEqualTo(10.0);

        assertThat(first.get(1).productReference()).isNull();
        assertThat(first.get(1).locationName()).isNull();

        List<OdooErpClientService.OrderpointSnapshot> second = client.fetchActiveOrderpoints();
        assertThat(second).isEmpty();
        mockServer.verify();
    }

    @Test
    void fetchConfirmedUndeliveredSalesOrdersParsesOrdersDatesAndPickings() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":2}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo(RPC_URL))
                .andExpect(content().string(containsString("\"sale.order\"")))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "result": [
                            {
                              "id": 24,
                              "name": "S00024",
                              "partner_id": [11, "Gemini Furniture"],
                              "state": "sale",
                              "date_order": "2026-12-10 08:30:00.123456",
                              "commitment_date": "2026-12-15 14:00:00",
                              "expected_date": "2026-12-14 08:30:00",
                              "delivery_status": "pending",
                              "picking_ids": [25]
                            },
                            {
                              "id": 25,
                              "name": "S00025",
                              "partner_id": false,
                              "state": "sale",
                              "date_order": "2026-12-10 09:00:00",
                              "commitment_date": false,
                              "expected_date": false,
                              "delivery_status": "partial",
                              "picking_ids": []
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo(RPC_URL))
                .andExpect(content().string(containsString("\"stock.picking\"")))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 3,
                          "result": [
                            {
                              "id": 25,
                              "name": "WH/OUT/00011",
                              "state": "confirmed",
                              "picking_type_code": "outgoing",
                              "scheduled_date": "2026-12-16 10:00:00",
                              "date_deadline": false
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        List<OdooErpClientService.SalesOrderSnapshot> orders = client.fetchConfirmedUndeliveredSalesOrders();
        assertThat(orders).hasSize(2);

        OdooErpClientService.SalesOrderSnapshot first = orders.get(0);
        assertThat(first.orderId()).isEqualTo(24L);
        assertThat(first.orderName()).isEqualTo("S00024");
        assertThat(first.partnerName()).isEqualTo("Gemini Furniture");
        assertThat(first.commitmentDateUtc()).isEqualTo(LocalDateTime.of(2026, 12, 15, 14, 0, 0));
        assertThat(first.pickings()).hasSize(1);
        assertThat(first.pickings().get(0).name()).isEqualTo("WH/OUT/00011");
        assertThat(first.pickings().get(0).scheduledDateUtc()).isEqualTo(LocalDateTime.of(2026, 12, 16, 10, 0, 0));
        assertThat(first.pickings().get(0).dateDeadlineUtc()).isNull();

        OdooErpClientService.SalesOrderSnapshot second = orders.get(1);
        assertThat(second.partnerName()).isEqualTo("Client non spécifié");
        assertThat(second.commitmentDateUtc()).isNull();
        assertThat(second.expectedDateUtc()).isNull();
        assertThat(second.pickings()).isEmpty();

        mockServer.verify();
    }

    @Test
    void authenticationFailureThrowsExceptionWithoutExposingPassword() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":false}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("authentification")
                .hasMessageNotContaining(TEST_SECRET);
    }

    @Test
    void jsonRpcErrorPayloadThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":2}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "error": {
                            "code": 200,
                            "message": "Odoo Server Error",
                            "data": {"name": "odoo.exceptions.MissingError", "message": "Model not found"}
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("Erreur JSON-RPC Odoo")
                .hasMessageNotContaining(TEST_SECRET);
    }

    @Test
    void invalidOrNonJsonResponseThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("<html>502 Bad Gateway</html>", MediaType.TEXT_HTML));

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class);
    }

    @Test
    void missingResultKeyInJsonRpcResponseThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("result");
    }

    @Test
    void http500FromOdooThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withServerError());

        assertThatThrownBy(() -> client.fetchConfirmedUndeliveredSalesOrders())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void networkTimeoutThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("délai de réponse dépassé");
    }

    @Test
    void incompleteOrderpointDataThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":2}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "result": [
                            {
                              "id": 9,
                              "name": "OP/BROKEN",
                              "active": true,
                              "product_id": [99, "Broken Product"],
                              "product_min_qty": 10.0,
                              "qty_on_hand": false
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 3,
                          "result": [
                            {"id": 99, "name": "Broken Product", "default_code": false, "detailed_type": "product", "active": true}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchActiveOrderpoints())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("Données incomplètes");
    }

    @Test
    void invalidSalesOrderDateFormatThrowsAccessException() {
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":2}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(RPC_URL))
                .andRespond(withSuccess("""
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "result": [
                            {
                              "id": 42,
                              "name": "S00042",
                              "partner_id": [11, "Client Test"],
                              "state": "sale",
                              "date_order": "2026-12-10 08:00:00",
                              "commitment_date": "NOT-A-VALID-DATE",
                              "expected_date": false,
                              "delivery_status": "pending",
                              "picking_ids": []
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchConfirmedUndeliveredSalesOrders())
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("Format de date Odoo invalide");
    }

    @Test
    void missingCredentialsThrowsImmediatelyWithoutCallingNetwork() {
        OdooErpClientService unconfigured = new OdooErpClientService(
                RPC_URL, "aiops_test", "", "", true, true, restTemplate, new ObjectMapper()
        );
        assertThat(unconfigured.isConfigured()).isFalse();
        assertThatThrownBy(unconfigured::fetchActiveOrderpoints)
                .isInstanceOf(OdooErpClientService.OdooErpAccessException.class)
                .hasMessageContaining("Configuration JSON-RPC Odoo incomplète");
    }
}
