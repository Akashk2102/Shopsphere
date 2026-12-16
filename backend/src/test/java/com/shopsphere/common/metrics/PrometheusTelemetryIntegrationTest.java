package com.shopsphere.common.metrics;

import com.shopsphere.common.exception.InsufficientStockException;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class PrometheusTelemetryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ShopSphereMetrics shopSphereMetrics;

    @Autowired
    private MeterRegistry meterRegistry;

    @TestConfiguration
    static class LockConflictProbeConfig {
        @Bean
        LockConflictProbeController lockConflictProbeController() {
            return new LockConflictProbeController();
        }
    }

    @RestController
    static class LockConflictProbeController {
        @GetMapping("/test-probe/optimistic-lock")
        public void triggerOptimisticLock() {
            throw new ObjectOptimisticLockingFailureException("Product", 1L);
        }

        @GetMapping("/test-probe/pessimistic-lock")
        public void triggerPessimisticLock() {
            throw new CannotAcquireLockException("Simulated SELECT FOR UPDATE lock timeout");
        }

        @GetMapping("/test-probe/insufficient-stock")
        public void triggerInsufficientStock() {
            throw new InsufficientStockException("Test Product", 5, 1);
        }
    }

    @Test
    @DisplayName("Should expose /actuator/health and /actuator/prometheus publicly")
    void actuatorHealthAndPrometheusEndpointsArePubliclyAccessible() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("shopsphere_orders_checkout_total")))
                .andExpect(content().string(containsString("shopsphere_payments_intent_total")))
                .andExpect(content().string(containsString("shopsphere_inventory_lock_conflicts_total")));
    }

    @Test
    @DisplayName("Should record business metrics and expose updated counts via /actuator/prometheus")
    void businessMetricsAppearInPrometheusScrape() throws Exception {
        double beforeCheckout = meterRegistry.get(ShopSphereMetrics.ORDER_CHECKOUT_METRIC)
                .tag("outcome", "success").counter().count();
        double beforePayment = meterRegistry.get(ShopSphereMetrics.PAYMENT_INTENT_METRIC)
                .tag("state", "completed").counter().count();

        shopSphereMetrics.recordCheckout("success");
        shopSphereMetrics.recordPaymentIntentState("completed");

        double afterCheckout = meterRegistry.get(ShopSphereMetrics.ORDER_CHECKOUT_METRIC)
                .tag("outcome", "success").counter().count();
        double afterPayment = meterRegistry.get(ShopSphereMetrics.PAYMENT_INTENT_METRIC)
                .tag("state", "completed").counter().count();

        assertTrue(afterCheckout >= beforeCheckout + 1.0);
        assertTrue(afterPayment >= beforePayment + 1.0);

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("shopsphere_orders_checkout_total{application=\"shopsphere-backend\",outcome=\"success\"}")))
                .andExpect(content().string(containsString("shopsphere_payments_intent_total{application=\"shopsphere-backend\",state=\"completed\"}")));
    }

    @Test
    @DisplayName("Should record inventory lock conflict counters via GlobalExceptionHandler and expose in Prometheus")
    void inventoryLockConflictsRecordMetricsAndReturnConflict() throws Exception {
        double beforeOptimistic = meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "optimistic_lock").counter().count();
        double beforePessimistic = meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "pessimistic_lock").counter().count();
        double beforeInsufficient = meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "insufficient_stock").counter().count();

        mockMvc.perform(get("/test-probe/optimistic-lock").with(user("tester").roles("CUSTOMER")))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/test-probe/pessimistic-lock").with(user("tester").roles("CUSTOMER")))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/test-probe/insufficient-stock").with(user("tester").roles("CUSTOMER")))
                .andExpect(status().isConflict());

        assertTrue(meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "optimistic_lock").counter().count() >= beforeOptimistic + 1.0);
        assertTrue(meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "pessimistic_lock").counter().count() >= beforePessimistic + 1.0);
        assertTrue(meterRegistry.get(ShopSphereMetrics.INVENTORY_LOCK_CONFLICT_METRIC)
                .tag("type", "insufficient_stock").counter().count() >= beforeInsufficient + 1.0);

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("shopsphere_inventory_lock_conflicts_total{application=\"shopsphere-backend\",type=\"pessimistic_lock\"}")))
                .andExpect(content().string(containsString("shopsphere_inventory_lock_conflicts_total{application=\"shopsphere-backend\",type=\"optimistic_lock\"}")));
    }
}
