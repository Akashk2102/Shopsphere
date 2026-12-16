package com.shopsphere.common.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Centralized Micrometer / Prometheus business telemetry for ShopSphere.
 * Records counters for order checkout outcomes, payment intent states, and inventory lock conflicts.
 */
@Component
public class ShopSphereMetrics {

    public static final String ORDER_CHECKOUT_METRIC = "shopsphere.orders.checkout";
    public static final String PAYMENT_INTENT_METRIC = "shopsphere.payments.intent";
    public static final String INVENTORY_LOCK_CONFLICT_METRIC = "shopsphere.inventory.lock.conflicts";

    private final MeterRegistry meterRegistry;

    public ShopSphereMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        // Pre-register baseline counters so Prometheus exposes all metric families immediately at startup
        registerCounter(ORDER_CHECKOUT_METRIC, "Total order checkout attempts by outcome", "outcome", "success");
        registerCounter(ORDER_CHECKOUT_METRIC, "Total order checkout attempts by outcome", "outcome", "insufficient_stock");
        registerCounter(PAYMENT_INTENT_METRIC, "Total payment intent state transitions", "state", "created");
        registerCounter(PAYMENT_INTENT_METRIC, "Total payment intent state transitions", "state", "completed");
        registerCounter(PAYMENT_INTENT_METRIC, "Total payment intent state transitions", "state", "failed");
        registerCounter(INVENTORY_LOCK_CONFLICT_METRIC, "Total inventory lock and concurrency conflicts", "type", "optimistic_lock");
        registerCounter(INVENTORY_LOCK_CONFLICT_METRIC, "Total inventory lock and concurrency conflicts", "type", "pessimistic_lock");
        registerCounter(INVENTORY_LOCK_CONFLICT_METRIC, "Total inventory lock and concurrency conflicts", "type", "insufficient_stock");
    }

    public void recordCheckout(String outcome) {
        registerCounter(ORDER_CHECKOUT_METRIC, "Total order checkout attempts by outcome", "outcome", outcome)
                .increment();
    }

    public void recordPaymentIntentState(String state) {
        registerCounter(PAYMENT_INTENT_METRIC, "Total payment intent state transitions", "state", state)
                .increment();
    }

    public void recordInventoryLockConflict(String type) {
        registerCounter(INVENTORY_LOCK_CONFLICT_METRIC, "Total inventory lock and concurrency conflicts", "type", type)
                .increment();
    }

    private Counter registerCounter(String name, String description, String tagKey, String tagValue) {
        return Counter.builder(name)
                .description(description)
                .tag(tagKey, tagValue)
                .register(meterRegistry);
    }
}
