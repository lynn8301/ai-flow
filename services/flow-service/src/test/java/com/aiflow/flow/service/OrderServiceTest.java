package com.aiflow.flow.service;

import com.aiflow.flow.dto.CreateOrderRequest;
import com.aiflow.flow.dto.OrderResponse;
import com.aiflow.flow.dto.PaymentCallbackRequest;
import com.aiflow.flow.entity.OrderEntity;
import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.enums.OrderStatusEnum;
import com.aiflow.flow.enums.PaymentCallbackStatusEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import com.aiflow.flow.repository.InventoryRepository;
import com.aiflow.flow.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderServiceTest {

    private List<String> eventLog;
    private FakeOrderStore orderStore;
    private FakeInventoryStore inventoryStore;
    private StubOrderDedupLockService dedupLockService;
    private StubTransactionOperations transactionOperations;
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        eventLog = new ArrayList<>();
        orderStore = new FakeOrderStore();
        inventoryStore = new FakeInventoryStore();
        dedupLockService = new StubOrderDedupLockService(eventLog);
        transactionOperations = new StubTransactionOperations(eventLog);
        orderService = new OrderService(
                orderStore.asRepository(),
                inventoryStore.asRepository(),
                dedupLockService,
                transactionOperations
        );
    }

    @Test
    void shouldCreateOrderSuccessfullyAndKeepDedupLock() {
        inventoryStore.setStock("PROD-001", 10);

        OrderResponse response = orderService.createOrder(CreateOrderRequest.builder()
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .build());

        assertNotNull(response.getOrderNo());
        assertEquals("USER-001", response.getUserId());
        assertEquals("PROD-001", response.getProductId());
        assertEquals(2, response.getQuantity());
        assertEquals(OrderStatusEnum.PENDING_PAYMENT, response.getStatus());
        assertEquals(8, inventoryStore.getStock("PROD-001"));
        assertEquals(1, dedupLockService.acquireCount);
        assertEquals(0, dedupLockService.releaseCount);
        assertEquals(1, transactionOperations.callCount);
        assertTrue(orderStore.ordersByNo.containsKey(response.getOrderNo()));
    }

    @Test
    void shouldAcquireRedisLockBeforeOpeningDbTransaction() {
        inventoryStore.setStock("PROD-001", 10);

        orderService.createOrder(CreateOrderRequest.builder()
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(1)
                .build());

        assertEquals(List.of("REDIS_ACQUIRE", "TX_BEGIN", "TX_COMMIT"), eventLog);
    }

    @Test
    void shouldReleaseLockWhenTransactionCommitFails() {
        inventoryStore.setStock("PROD-001", 10);
        transactionOperations.throwOnCommit = true;

        assertThrows(RuntimeException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 2)));

        assertEquals(1, dedupLockService.releaseCount);
        assertEquals(List.of("REDIS_ACQUIRE", "TX_BEGIN", "REDIS_RELEASE"), eventLog);
    }

    @Test
    void shouldRejectWhenDuplicateRequestBlockedByRedis() {
        inventoryStore.setStock("PROD-001", 10);
        dedupLockService.nextAcquireResult = false;

        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 2)));

        assertEquals(OrderErrorCodeEnum.DUPLICATE_ORDER_REQUEST, ex.getErrorCode());
        assertEquals(10, inventoryStore.getStock("PROD-001"));
        assertEquals(0, dedupLockService.releaseCount);
        assertEquals(0, transactionOperations.callCount);
        assertTrue(orderStore.ordersByNo.isEmpty());
    }

    @Test
    void shouldRejectWhenRedisUnavailable() {
        inventoryStore.setStock("PROD-001", 10);
        dedupLockService.throwUnavailableOnAcquire = true;

        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 2)));

        assertEquals(OrderErrorCodeEnum.DEDUP_SERVICE_UNAVAILABLE, ex.getErrorCode());
        assertEquals(10, inventoryStore.getStock("PROD-001"));
        assertEquals(0, transactionOperations.callCount);
        assertTrue(orderStore.ordersByNo.isEmpty());
    }

    @Test
    void shouldRejectAndReleaseLockWhenStockInsufficient() {
        inventoryStore.setStock("PROD-001", 1);

        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 2)));

        assertEquals(OrderErrorCodeEnum.INSUFFICIENT_STOCK, ex.getErrorCode());
        assertEquals(1, inventoryStore.getStock("PROD-001"));
        assertEquals(1, dedupLockService.releaseCount);
        assertTrue(orderStore.ordersByNo.isEmpty());
    }

    @Test
    void shouldRejectAndReleaseLockWhenProductNotFound() {
        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-404", 1)));

        assertEquals(OrderErrorCodeEnum.PRODUCT_NOT_FOUND, ex.getErrorCode());
        assertEquals(1, dedupLockService.releaseCount);
        assertTrue(orderStore.ordersByNo.isEmpty());
    }

    @Test
    void shouldReleaseLockAndPropagateWhenOrderSaveFails() {
        inventoryStore.setStock("PROD-001", 10);
        orderStore.throwOnSave = true;

        assertThrows(RuntimeException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 2)));

        assertEquals(1, dedupLockService.releaseCount);
    }

    @Test
    void shouldRejectWhenCreateOrderRequestInvalid() {
        OrderBusinessException nullReq = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(null));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, nullReq.getErrorCode());

        OrderBusinessException blankUser = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("  ", "PROD-001", 1)));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, blankUser.getErrorCode());

        OrderBusinessException zeroQty = assertThrows(OrderBusinessException.class,
                () -> orderService.createOrder(new CreateOrderRequest("USER-001", "PROD-001", 0)));
        assertEquals(OrderErrorCodeEnum.INVALID_REQUEST, zeroQty.getErrorCode());

        assertEquals(0, dedupLockService.acquireCount);
        assertEquals(0, transactionOperations.callCount);
    }

    @Test
    void shouldMarkOrderPaidWhenPaymentCallbackSuccess() {
        inventoryStore.setStock("PROD-001", 8);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1001")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PENDING_PAYMENT)
                .build());

        OrderResponse response = orderService.handlePaymentCallback(
                "ORD-1001",
                new PaymentCallbackRequest(PaymentCallbackStatusEnum.SUCCESS)
        );

        assertEquals("ORD-1001", response.getOrderNo());
        assertEquals(OrderStatusEnum.PAID, response.getStatus());
        assertNull(response.getUserId());
        assertEquals(OrderStatusEnum.PAID, orderStore.ordersByNo.get("ORD-1001").getStatus());
        assertEquals(0, inventoryStore.restoreCallCount);
        assertEquals(8, inventoryStore.getStock("PROD-001"));
    }

    @Test
    void shouldMarkOrderFailedAndRestoreStockWhenPaymentCallbackFailed() {
        inventoryStore.setStock("PROD-001", 8);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1002")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PENDING_PAYMENT)
                .build());

        OrderResponse response = orderService.handlePaymentCallback(
                "ORD-1002",
                new PaymentCallbackRequest(PaymentCallbackStatusEnum.FAILED)
        );

        assertEquals("ORD-1002", response.getOrderNo());
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, response.getStatus());
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, orderStore.ordersByNo.get("ORD-1002").getStatus());
        assertEquals(1, inventoryStore.restoreCallCount);
        assertEquals(10, inventoryStore.getStock("PROD-001"));
    }

    @Test
    void shouldReturnOkIdempotentlyWithoutRestoringStockWhenSameCallbackRepeated() {
        inventoryStore.setStock("PROD-001", 10);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1003")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PAYMENT_FAILED)
                .build());
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1004")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PAID)
                .build());

        OrderResponse failedDupResp = orderService.handlePaymentCallback(
                "ORD-1003", new PaymentCallbackRequest(PaymentCallbackStatusEnum.FAILED));
        assertEquals("ORD-1003", failedDupResp.getOrderNo());
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, failedDupResp.getStatus());

        OrderResponse paidDupResp = orderService.handlePaymentCallback(
                "ORD-1004", new PaymentCallbackRequest(PaymentCallbackStatusEnum.SUCCESS));
        assertEquals("ORD-1004", paidDupResp.getOrderNo());
        assertEquals(OrderStatusEnum.PAID, paidDupResp.getStatus());

        assertEquals(0, orderStore.saveCallCount);
        assertEquals(0, inventoryStore.restoreCallCount);
        assertEquals(10, inventoryStore.getStock("PROD-001"));
    }

    @Test
    void shouldRejectWhenPaymentCallbackContradictsExistingStatus() {
        inventoryStore.setStock("PROD-001", 10);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1003")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PAYMENT_FAILED)
                .build());
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1004")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PAID)
                .build());

        OrderBusinessException paidThenFailedEx = assertThrows(OrderBusinessException.class,
                () -> orderService.handlePaymentCallback("ORD-1004", new PaymentCallbackRequest(PaymentCallbackStatusEnum.FAILED)));
        assertEquals(OrderErrorCodeEnum.INVALID_ORDER_STATUS, paidThenFailedEx.getErrorCode());

        OrderBusinessException failedThenSuccessEx = assertThrows(OrderBusinessException.class,
                () -> orderService.handlePaymentCallback("ORD-1003", new PaymentCallbackRequest(PaymentCallbackStatusEnum.SUCCESS)));
        assertEquals(OrderErrorCodeEnum.INVALID_ORDER_STATUS, failedThenSuccessEx.getErrorCode());

        assertEquals(OrderStatusEnum.PAID, orderStore.ordersByNo.get("ORD-1004").getStatus());
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, orderStore.ordersByNo.get("ORD-1003").getStatus());
        assertEquals(0, orderStore.saveCallCount);
        assertEquals(0, inventoryStore.restoreCallCount);
        assertEquals(10, inventoryStore.getStock("PROD-001"));
    }

    @Test
    void shouldRejectWhenCallbackOrderNotFound() {
        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.handlePaymentCallback("ORD-404", new PaymentCallbackRequest(PaymentCallbackStatusEnum.SUCCESS)));
        assertEquals(OrderErrorCodeEnum.ORDER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void shouldNotRestoreStockTwiceWhenConcurrentFailedCallbackLosesRace() {
        inventoryStore.setStock("PROD-001", 10);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1005")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PENDING_PAYMENT)
                .build());
        orderStore.concurrentStatusOnUpdate = OrderStatusEnum.PAYMENT_FAILED;

        OrderResponse response = orderService.handlePaymentCallback(
                "ORD-1005", new PaymentCallbackRequest(PaymentCallbackStatusEnum.FAILED));

        assertEquals("ORD-1005", response.getOrderNo());
        assertEquals(OrderStatusEnum.PAYMENT_FAILED, response.getStatus());
        assertEquals(0, inventoryStore.restoreCallCount);
        assertEquals(10, inventoryStore.getStock("PROD-001"));
    }

    @Test
    void shouldThrowConflictWhenConcurrentFailedCallbackLosesToPaid() {
        inventoryStore.setStock("PROD-001", 8);
        orderStore.saveEntity(OrderEntity.builder()
                .orderNo("ORD-1006")
                .userId("USER-001")
                .productId("PROD-001")
                .quantity(2)
                .status(OrderStatusEnum.PENDING_PAYMENT)
                .build());
        orderStore.concurrentStatusOnUpdate = OrderStatusEnum.PAID;

        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> orderService.handlePaymentCallback("ORD-1006", new PaymentCallbackRequest(PaymentCallbackStatusEnum.FAILED)));

        assertEquals(OrderErrorCodeEnum.INVALID_ORDER_STATUS, ex.getErrorCode());
        assertEquals(0, inventoryStore.restoreCallCount);
        assertEquals(8, inventoryStore.getStock("PROD-001"));
    }

    private static class StubTransactionOperations implements TransactionOperations {

        private final List<String> eventLog;
        int callCount = 0;
        boolean throwOnCommit = false;

        StubTransactionOperations(List<String> eventLog) {
            this.eventLog = eventLog;
        }

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            callCount++;
            eventLog.add("TX_BEGIN");
            T result = action.doInTransaction(new SimpleTransactionStatus());
            if (throwOnCommit) {
                throw new RuntimeException("Simulated DB commit failure");
            }
            eventLog.add("TX_COMMIT");
            return result;
        }
    }

    private static class StubOrderDedupLockService extends OrderDedupLockService {

        private final List<String> eventLog;
        boolean nextAcquireResult = true;
        boolean throwUnavailableOnAcquire = false;
        int acquireCount = 0;
        int releaseCount = 0;

        StubOrderDedupLockService(List<String> eventLog) {
            super(null);
            this.eventLog = eventLog;
        }

        @Override
        public boolean tryAcquireLock(String dedupKey) {
            acquireCount++;
            eventLog.add("REDIS_ACQUIRE");
            if (throwUnavailableOnAcquire) {
                throw new OrderBusinessException(OrderErrorCodeEnum.DEDUP_SERVICE_UNAVAILABLE);
            }
            return nextAcquireResult;
        }

        @Override
        public void releaseLock(String dedupKey) {
            releaseCount++;
            eventLog.add("REDIS_RELEASE");
        }
    }

    private static class FakeOrderStore {

        final Map<String, OrderEntity> ordersByNo = new HashMap<>();
        boolean throwOnSave = false;
        int saveCallCount = 0;
        OrderStatusEnum concurrentStatusOnUpdate = null;

        void saveEntity(OrderEntity entity) {
            ordersByNo.put(entity.getOrderNo(), entity);
        }

        OrderRepository asRepository() {
            return (OrderRepository) Proxy.newProxyInstance(
                    OrderRepository.class.getClassLoader(),
                    new Class<?>[]{OrderRepository.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "save" -> {
                            saveCallCount++;
                            if (throwOnSave) {
                                throw new RuntimeException("Simulated DB save error");
                            }
                            OrderEntity entity = (OrderEntity) args[0];
                            ordersByNo.put(entity.getOrderNo(), entity);
                            yield entity;
                        }
                        case "findByOrderNo" -> Optional.ofNullable(ordersByNo.get((String) args[0]));
                        case "updateStatusIfMatch" -> {
                            String orderNo = (String) args[0];
                            String expectedStatus = (String) args[1];
                            String nextStatus = (String) args[2];
                            OrderEntity existing = ordersByNo.get(orderNo);
                            if (existing == null) {
                                yield 0;
                            }
                            if (concurrentStatusOnUpdate != null) {
                                existing.updateStatus(concurrentStatusOnUpdate);
                                concurrentStatusOnUpdate = null;
                                yield 0;
                            }
                            if (!existing.getStatus().name().equals(expectedStatus)) {
                                yield 0;
                            }
                            existing.updateStatus(OrderStatusEnum.valueOf(nextStatus));
                            yield 1;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                    }
            );
        }
    }

    private static class FakeInventoryStore {

        final Map<String, Integer> stockByProduct = new HashMap<>();
        int restoreCallCount = 0;

        void setStock(String productId, int stock) {
            stockByProduct.put(productId, stock);
        }

        int getStock(String productId) {
            return stockByProduct.getOrDefault(productId, 0);
        }

        InventoryRepository asRepository() {
            return (InventoryRepository) Proxy.newProxyInstance(
                    InventoryRepository.class.getClassLoader(),
                    new Class<?>[]{InventoryRepository.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "existsByProductId" -> stockByProduct.containsKey((String) args[0]);
                        case "deductStock" -> {
                            String productId = (String) args[0];
                            int quantity = (Integer) args[1];
                            Integer current = stockByProduct.get(productId);
                            if (current == null || current < quantity) {
                                yield 0;
                            }
                            stockByProduct.put(productId, current - quantity);
                            yield 1;
                        }
                        case "restoreStock" -> {
                            restoreCallCount++;
                            String productId = (String) args[0];
                            int quantity = (Integer) args[1];
                            if (!stockByProduct.containsKey(productId)) {
                                yield 0;
                            }
                            stockByProduct.put(productId, stockByProduct.get(productId) + quantity);
                            yield 1;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                    }
            );
        }
    }
}
