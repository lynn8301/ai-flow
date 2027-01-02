package com.aiflow.flow.service;

import com.aiflow.flow.domain.OrderDomain;
import com.aiflow.flow.dto.CreateOrderRequest;
import com.aiflow.flow.dto.OrderResponse;
import com.aiflow.flow.dto.PaymentCallbackRequest;
import com.aiflow.flow.entity.OrderEntity;
import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.enums.OrderStatusEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import com.aiflow.flow.repository.InventoryRepository;
import com.aiflow.flow.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private static final DateTimeFormatter ORDER_DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    private final OrderRepository orderRepository;
    private final InventoryRepository inventoryRepository;
    private final OrderDedupLockService orderDedupLockService;
    private final TransactionOperations transactionOperations;

    public OrderResponse createOrder(CreateOrderRequest request) {
        if (ObjectUtils.isEmpty(request)) {
            log.error("Create order request is null");
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_REQUEST, "Create order request must not be null");
        }

        String dedupKey = OrderDomain.buildDedupKey(request.getUserId(), request.getProductId(), request.getQuantity());
        String userId = request.getUserId().trim();
        String productId = request.getProductId().trim();
        int quantity = request.getQuantity();

        boolean acquired = orderDedupLockService.tryAcquireLock(dedupKey);
        if (!acquired) {
            log.error("Duplicate order request blocked by Redis dedup lock: key={}", dedupKey);
            throw new OrderBusinessException(OrderErrorCodeEnum.DUPLICATE_ORDER_REQUEST,
                    "Duplicate order request detected, please try again later");
        }

        try {
            return transactionOperations.execute(status -> deductStockAndSaveOrder(userId, productId, quantity));
        } catch (OrderBusinessException ex) {
            orderDedupLockService.releaseLock(dedupKey);
            throw ex;
        } catch (Exception ex) {
            orderDedupLockService.releaseLock(dedupKey);
            log.error("Unexpected error while creating order for userId={}, productId={}, quantity={}",
                    userId, productId, quantity, ex);
            throw ex;
        }
    }

    private OrderResponse deductStockAndSaveOrder(String userId, String productId, int quantity) {
        int updatedRows = inventoryRepository.deductStock(productId, quantity);
        if (updatedRows == 0) {
            if (!inventoryRepository.existsByProductId(productId)) {
                log.error("Product inventory not found: productId={}", productId);
                throw new OrderBusinessException(OrderErrorCodeEnum.PRODUCT_NOT_FOUND,
                        "Product inventory not found: " + productId);
            }
            log.error("Insufficient stock for productId={}, requestedQuantity={}", productId, quantity);
            throw new OrderBusinessException(OrderErrorCodeEnum.INSUFFICIENT_STOCK,
                    "Insufficient stock for product: " + productId);
        }

        String orderNo = generateOrderNo();
        OrderEntity order = OrderEntity.builder()
                .orderNo(orderNo)
                .userId(userId)
                .productId(productId)
                .quantity(quantity)
                .status(OrderStatusEnum.PENDING_PAYMENT)
                .build();
        OrderEntity savedOrder = orderRepository.save(order);

        log.info("Order created successfully: orderNo={}, userId={}, productId={}, quantity={}",
                savedOrder.getOrderNo(), savedOrder.getUserId(), savedOrder.getProductId(), savedOrder.getQuantity());

        return OrderResponse.builder()
                .orderNo(savedOrder.getOrderNo())
                .userId(savedOrder.getUserId())
                .productId(savedOrder.getProductId())
                .quantity(savedOrder.getQuantity())
                .status(savedOrder.getStatus())
                .build();
    }

    @Transactional
    public OrderResponse handlePaymentCallback(String orderNo, PaymentCallbackRequest request) {
        if (!StringUtils.hasText(orderNo) || ObjectUtils.isEmpty(request) || ObjectUtils.isEmpty(request.getPaymentStatus())) {
            log.error("Invalid payment callback request: orderNo={}, request={}", orderNo, request);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_REQUEST,
                    "orderNo and paymentStatus must not be empty");
        }

        String normalizedOrderNo = orderNo.trim();
        OrderEntity order = orderRepository.findByOrderNo(normalizedOrderNo).orElseThrow(() -> {
            log.error("Order not found for payment callback: orderNo={}", normalizedOrderNo);
            return new OrderBusinessException(OrderErrorCodeEnum.ORDER_NOT_FOUND, "Order not found: " + normalizedOrderNo);
        });

        OrderStatusEnum nextStatus = OrderDomain.resolveNextStatus(order.getStatus(), request.getPaymentStatus());
        if (nextStatus == order.getStatus()) {
            log.info("Idempotent duplicate payment callback ignored: orderNo={}, status={}",
                    order.getOrderNo(), order.getStatus());
            return OrderResponse.forPaymentCallback(order.getOrderNo(), order.getStatus());
        }

        int updatedRows = orderRepository.updateStatusIfMatch(
                order.getOrderNo(),
                OrderStatusEnum.PENDING_PAYMENT.name(),
                nextStatus.name()
        );
        if (updatedRows == 0) {
            OrderEntity latestOrder = orderRepository.findByOrderNo(normalizedOrderNo).orElseThrow(() -> {
                log.error("Order not found after concurrent payment callback race: orderNo={}", normalizedOrderNo);
                return new OrderBusinessException(OrderErrorCodeEnum.ORDER_NOT_FOUND, "Order not found: " + normalizedOrderNo);
            });
            if (latestOrder.getStatus() == OrderStatusEnum.PENDING_PAYMENT) {
                log.error("Concurrent payment callback lost status update race for orderNo={}", normalizedOrderNo);
                throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_ORDER_STATUS,
                        "Concurrent payment callback conflict for order: " + normalizedOrderNo);
            }
            OrderDomain.resolveNextStatus(latestOrder.getStatus(), request.getPaymentStatus());
            log.info("Concurrent duplicate payment callback ignored without modifying stock: orderNo={}, status={}",
                    latestOrder.getOrderNo(), latestOrder.getStatus());
            return OrderResponse.forPaymentCallback(latestOrder.getOrderNo(), latestOrder.getStatus());
        }

        if (nextStatus == OrderStatusEnum.PAYMENT_FAILED) {
            inventoryRepository.restoreStock(order.getProductId(), order.getQuantity());
            log.info("Payment failed and stock restored: orderNo={}, productId={}, quantity={}",
                    order.getOrderNo(), order.getProductId(), order.getQuantity());
        } else {
            log.info("Payment succeeded and order marked PAID: orderNo={}", order.getOrderNo());
        }

        return OrderResponse.forPaymentCallback(order.getOrderNo(), nextStatus);
    }

    private String generateOrderNo() {
        String datePart = LocalDate.now().format(ORDER_DATE_FORMAT);
        String randomPart = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "ORD-" + datePart + "-" + randomPart;
    }
}
