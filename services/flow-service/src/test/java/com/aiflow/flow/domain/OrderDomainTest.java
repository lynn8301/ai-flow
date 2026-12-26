package com.aiflow.flow.domain;

import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.enums.OrderStatusEnum;
import com.aiflow.flow.enums.PaymentCallbackStatusEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrderDomainTest {

    @Test
    void shouldBuildDedupKeyFromUserProductAndQuantity() {
        String key = OrderDomain.buildDedupKey("USER-001", "PROD-001", 2);
        assertEquals("order:dedup:USER-001:PROD-001:2", key);
    }

    @Test
    void shouldThrowWhenDedupKeyInputInvalid() {
        OrderBusinessException blankUserEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.buildDedupKey("   ", "PROD-001", 1));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, blankUserEx.getErrorCode());

        OrderBusinessException blankProductEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.buildDedupKey("USER-001", "", 1));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, blankProductEx.getErrorCode());

        OrderBusinessException zeroQtyEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.buildDedupKey("USER-001", "PROD-001", 0));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, zeroQtyEx.getErrorCode());

        OrderBusinessException negativeQtyEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.buildDedupKey("USER-001", "PROD-001", -3));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, negativeQtyEx.getErrorCode());
    }

    @Test
    void shouldTransitionToPaidWhenPendingAndPaymentSuccess() {
        OrderStatusEnum next = OrderDomain.resolveNextStatus(OrderStatusEnum.PENDING_PAYMENT, PaymentCallbackStatusEnum.SUCCESS);
        assertEquals(OrderStatusEnum.PAID, next);
    }

    @Test
    void shouldTransitionToPaymentFailedWhenPendingAndPaymentFailed() {
        OrderStatusEnum next = OrderDomain.resolveNextStatus(OrderStatusEnum.PENDING_PAYMENT, PaymentCallbackStatusEnum.FAILED);
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, next);
    }

    @Test
    void shouldThrowWhenOrderAlreadyPaidOrFailed() {
        OrderBusinessException paidEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.resolveNextStatus(OrderStatusEnum.PAID, PaymentCallbackStatusEnum.SUCCESS));
        assertEquals(OrderErrorCodeEnum.INVALID_ORDER_STATUS, paidEx.getErrorCode());

        OrderBusinessException failedEx = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.resolveNextStatus(OrderStatusEnum.PAYMENT_FAILED, PaymentCallbackStatusEnum.FAILED));
        assertEquals(OrderErrorCodeEnum.INVALID_ORDER_STATUS, failedEx.getErrorCode());
    }

    @Test
    void shouldThrowWhenCallbackStatusNull() {
        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> OrderDomain.resolveNextStatus(OrderStatusEnum.PENDING_PAYMENT, null));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, ex.getErrorCode());
    }
}
