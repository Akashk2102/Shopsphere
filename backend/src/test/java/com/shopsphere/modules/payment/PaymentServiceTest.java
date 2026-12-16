package com.shopsphere.modules.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopsphere.common.exception.BadRequestException;
import com.shopsphere.common.metrics.ShopSphereMetrics;
import com.shopsphere.modules.order.entity.Order;
import com.shopsphere.modules.order.entity.OrderStatus;
import com.shopsphere.modules.order.repository.OrderRepository;
import com.shopsphere.modules.payment.dto.ConfirmPaymentRequest;
import com.shopsphere.modules.payment.dto.PaymentIntentRequest;
import com.shopsphere.modules.payment.dto.PaymentIntentResponse;
import com.shopsphere.modules.payment.dto.PaymentResponse;
import com.shopsphere.modules.payment.entity.Payment;
import com.shopsphere.modules.payment.entity.PaymentStatus;
import com.shopsphere.modules.payment.repository.PaymentRepository;
import com.shopsphere.modules.payment.service.PaymentServiceImpl;
import com.shopsphere.modules.user.entity.User;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class PaymentServiceTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private OrderRepository orderRepository;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    @Spy
    private ShopSphereMetrics shopSphereMetrics = new ShopSphereMetrics(meterRegistry);

    @InjectMocks
    private PaymentServiceImpl paymentService;

    private User user;
    private Order order;
    private Payment payment;

    @BeforeEach
    void setUp() {
        user = User.builder().id(1L).email("buyer@shopsphere.com").build();
        order = Order.builder()
                .id(10L)
                .orderNumber("ORD-20261216-PAY001")
                .user(user)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(199.99))
                .shippingAddressSnapshot("{}")
                .build();
        payment = Payment.builder()
                .id(5L)
                .order(order)
                .paymentReference("pi_test_1234567890")
                .paymentMethod("SANDBOX_CARD")
                .paymentStatus(PaymentStatus.PENDING)
                .amount(BigDecimal.valueOf(199.99))
                .build();
    }

    @Test
    @DisplayName("Should record created payment intent counter")
    void testCreatePaymentIntent_RecordsCreatedMetric() {
        when(orderRepository.findByOrderNumberAndUserId("ORD-20261216-PAY001", 1L))
                .thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(10L)).thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentIntentResponse intent = paymentService.createPaymentIntent(
                1L, PaymentIntentRequest.builder().orderNumber("ORD-20261216-PAY001").build());

        assertNotNull(intent.getPaymentReference());
        assertEquals(1.0, meterRegistry.get(ShopSphereMetrics.PAYMENT_INTENT_METRIC)
                .tag("state", "created").counter().count());
    }

    @Test
    @DisplayName("Should record completed and failed payment intent state counters")
    void testConfirmPayment_RecordsCompletedAndFailedMetrics() {
        when(paymentRepository.findByPaymentReference("pi_test_1234567890"))
                .thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse approved = paymentService.confirmPayment(1L, ConfirmPaymentRequest.builder()
                .paymentReference("pi_test_1234567890")
                .simulatedOutcome("SUCCESS")
                .build());

        assertEquals(PaymentStatus.COMPLETED, approved.getPaymentStatus());
        assertEquals(1.0, meterRegistry.get(ShopSphereMetrics.PAYMENT_INTENT_METRIC)
                .tag("state", "completed").counter().count());

        // Simulate decline on a new pending payment
        Payment declinedPayment = Payment.builder()
                .id(6L)
                .order(order)
                .paymentReference("pi_test_declined")
                .paymentMethod("SANDBOX_CARD")
                .paymentStatus(PaymentStatus.PENDING)
                .amount(BigDecimal.valueOf(199.99))
                .build();
        when(paymentRepository.findByPaymentReference("pi_test_declined"))
                .thenReturn(Optional.of(declinedPayment));

        assertThrows(BadRequestException.class, () -> paymentService.confirmPayment(1L, ConfirmPaymentRequest.builder()
                .paymentReference("pi_test_declined")
                .simulatedOutcome("DECLINE")
                .build()));

        assertEquals(1.0, meterRegistry.get(ShopSphereMetrics.PAYMENT_INTENT_METRIC)
                .tag("state", "failed").counter().count());
    }
}
