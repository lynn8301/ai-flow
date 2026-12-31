package com.aiflow.flow.domain;

import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.enums.OrderStatusEnum;
import com.aiflow.flow.enums.PaymentCallbackStatusEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

@Slf4j
public final class OrderDomain {

    private static final String DEDUP_KEY_PREFIX = "order:dedup:";

    private OrderDomain() {
    }

    public static String buildDedupKey(String userId, String productId, Integer quantity) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(productId) || ObjectUtils.isEmpty(quantity) || quantity <= 0) {
            log.error("Invalid input for order dedup key: userId={}, productId={}, quantity={}", userId, productId, quantity);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_REQUEST,
                    "userId, productId must not be blank and quantity must be greater than 0");
        }
        return DEDUP_KEY_PREFIX + userId.trim() + ":" + productId.trim() + ":" + quantity;
    }

    public static OrderStatusEnum resolveNextStatus(OrderStatusEnum currentStatus, PaymentCallbackStatusEnum callbackStatus) {
        if (ObjectUtils.isEmpty(callbackStatus)) {
            log.error("Payment callback status is null for currentStatus={}", currentStatus);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_REQUEST, "paymentStatus must not be null");
        }
        OrderStatusEnum targetStatus = callbackStatus == PaymentCallbackStatusEnum.SUCCESS
                ? OrderStatusEnum.PAID
                : OrderStatusEnum.PAYMENT_FAILED;
        if (currentStatus == targetStatus) {
            return targetStatus;
        }
        if (currentStatus != OrderStatusEnum.PENDING_PAYMENT) {
            log.error("Conflicting payment callback received for manual reconciliation: currentStatus={}, callbackStatus={}",
                    currentStatus, callbackStatus);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_ORDER_STATUS,
                    "Conflicting payment callback for current status: " + currentStatus);
        }
        return targetStatus;
    }
}
