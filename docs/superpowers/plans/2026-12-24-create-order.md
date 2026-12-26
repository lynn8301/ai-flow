# Create Order Feature Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `services/flow-service` 實作建立訂單（含 Redis 業務指紋原子防重鎖、庫存原生 SQL 原子扣減）與支付 Callback（狀態轉換、失敗回補庫存、重複回調防護）功能及核心商業邏輯單元測試。

**Architecture:** 採標準 Spring Boot 分層設計（`controller` → `service` → `domain` / `repository` / `entity` / `enums`）。防重複送出以 `OrderDedupLockService` 封裝 Redis `SET NX EX`（Key：`order:dedup:{userId}:{productId}:{quantity}`，預設 TTL 5 秒，異常 Fail-Closed）；庫存扣減與回補由 `InventoryRepository` 原生 SQL 原子更新；訂單狀態轉換與 Key 組合規則集中於 `OrderDomain`。

**Tech Stack:** Java 21, Spring Boot 3.4.3, Spring Web, Spring Data JPA, Spring Data Redis (`StringRedisTemplate`), JUnit 5, Maven Multi-Module

**Spec:** `docs/superpowers/specs/2026-12-23-create-order-design.md`

## Global Constraints

- 僅限變更 `services/flow-service` 與 `deploy/{dev,stg,prod}`，不修改 `adapter` 模組，不在 `adapter` 內建立 `Properties`。
- 套件相依僅允許在 `services/flow-service/pom.xml` 新增已核准的 `org.springframework.boot:spring-boot-starter-data-redis`，不可新增其他未核准套件。
- 所有 Method 一律採小駝峰式命名（`lowerCamelCase`）。
- 空值、字串、集合與前置條件檢查優先使用 `org.springframework.util`（`StringUtils`、`ObjectUtils`、`Assert`）。
- 日誌僅使用 `log.info(...)` 與 `log.error(...)`，嚴禁使用 `log.warn(...)`。
- 嚴禁使用 `RestTemplate`。
- API 契約嚴格鎖定為 Spec 第 5 節：`POST /api/v1/orders`（201）與 `POST /api/v1/orders/{orderNo}/payment-callback`（200），錯誤格式 `{"code": "...", "message": "..."}`。
- 單元測試聚焦於 `domain/` 與 `service/` 核心商業邏輯與邊界條件；使用純 Java Stub／Fake 實作避免 JDK 21 Mockito self-attach 問題，且不寫無邏輯的 Getter/Setter 測試。

## Review Focus

- **非法 Enum／格式錯誤的 JSON**：`paymentStatus` 傳入非 `SUCCESS`/`FAILED` 值時，`OrderExceptionHandler` 須攔截 `HttpMessageNotReadableException`，以 `log.error` 記錄並回傳 `400 INVALID_REQUEST`。
- **扣庫存成功後 `orderRepository.save` 拋出 DB 例外**：`OrderService.createOrder` 須釋放 Redis 防重鎖並重拋例外，讓 `@Transactional` 回滾庫存扣減。
- **釋放 Redis 鎖時發生例外**：`OrderDedupLockService.releaseLock` 遇到 Redis 異常時僅 `log.error` 記錄，不可覆蓋原本的業務例外（如 `INSUFFICIENT_STOCK`）。
- **`quantity <= 0` 與純空白字串（`"   "`）**：必須在呼叫 Redis 與 DB 前攔截並回傳 `400 INVALID_REQUEST`。
- **重複支付失敗 Callback**：訂單已為 `PAYMENT_FAILED` 或 `PAID` 時收到再次 Callback，必須拋出 `409 INVALID_ORDER_STATUS` 且驗證 `restoreStock` 呼叫次數為 `0`。

---

### Task 1: 新增 Redis 相依套件與各環境設定

**Files:**
- Modify: `services/flow-service/pom.xml`
- Modify: `deploy/dev/application-dev.yml`
- Modify: `deploy/stg/application-stg.yml`
- Modify: `deploy/prod/application-prod.yml`

**Interfaces:**
- Consumes: `spring-boot-starter-parent` 3.4.3（由根 `pom.xml` 控管版本）
- Produces: `org.springframework.data.redis.core.StringRedisTemplate` 可注入環境；設定鍵 `spring.data.redis.host`、`spring.data.redis.port`、`order.dedup.ttl-seconds`（預設 `5`）

- [ ] **Step 1: 更新 `services/flow-service/pom.xml`**
  加入 `org.springframework.boot:spring-boot-starter-data-redis`（無需寫 `<version>`，由父 POM 管理）。

- [ ] **Step 2: 更新 `deploy/{dev,stg,prod}/application-*.yml`**
  在三個環境設定檔各自補上 `spring.data.redis`（`host`、`port`）與 `order.dedup.ttl-seconds: 5`。

- [ ] **Step 3: 驗證套件解析與編譯**
  Run: `mvn test-compile -pl services/flow-service`
  Expected: `BUILD SUCCESS`（首次下載 `spring-boot-starter-data-redis` 後編譯通過）

- [ ] **Step 4: Commit**
  ```bash
  git add services/flow-service/pom.xml deploy/dev/application-dev.yml deploy/stg/application-stg.yml deploy/prod/application-prod.yml
  git commit -m "chore(flow-service): add spring-boot-starter-data-redis and deploy redis config"
  ```

---

### Task 2: 訂單列舉、業務例外與領域規則（TDD）

**Files:**
- Create: `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderStatusEnum.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/enums/PaymentCallbackStatusEnum.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderErrorCodeEnum.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/domain/OrderBusinessException.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/domain/OrderDomain.java`
- Test: `services/flow-service/src/test/java/com/aiflow/flow/domain/OrderDomainTest.java`

**Interfaces:**
- Consumes: `org.springframework.http.HttpStatus`, `org.springframework.util.StringUtils`, `org.springframework.util.ObjectUtils`
- Produces:
  - `OrderStatusEnum`: `PENDING_PAYMENT`, `PAID`, `PAYMENT_FAILED`
  - `PaymentCallbackStatusEnum`: `SUCCESS`, `FAILED`
  - `OrderErrorCodeEnum`: `INVALID_REQUEST(400)`, `PRODUCT_NOT_FOUND(404)`, `ORDER_NOT_FOUND(404)`, `DUPLICATE_ORDER_REQUEST(409)`, `INSUFFICIENT_STOCK(409)`, `INVALID_ORDER_STATUS(409)`, `DEDUP_SERVICE_UNAVAILABLE(503)`，含 `getHttpStatus()` 與 `getDefaultMessage()`
  - `OrderBusinessException(OrderErrorCodeEnum errorCode, String message)` 及 `getErrorCode()`
  - `OrderDomain.buildDedupKey(String userId, String productId, Integer quantity) -> String`
  - `OrderDomain.resolveNextStatus(OrderStatusEnum currentStatus, PaymentCallbackStatusEnum callbackStatus) -> OrderStatusEnum`

- [ ] **Step 1: 先撰寫失敗測試 `OrderDomainTest.java`**
  涵蓋以下測試方法：
  - `shouldBuildDedupKeyFromUserProductAndQuantity`: 斷言 `buildDedupKey("USER-001", "PROD-001", 2)` 回傳 `"order:dedup:USER-001:PROD-001:2"`。
  - `shouldThrowWhenDedupKeyInputInvalid`: 斷言空白 `userId`、空白 `productId` 或 `quantity <= 0` 拋出 `OrderBusinessException` 且 `errorCode == INVALID_REQUEST`。
  - `shouldTransitionToPaidWhenPendingAndPaymentSuccess`: 斷言 `resolveNextStatus(PENDING_PAYMENT, SUCCESS) == PAID`。
  - `shouldTransitionToPaymentFailedWhenPendingAndPaymentFailed`: 斷言 `resolveNextStatus(PENDING_PAYMENT, FAILED) == PAYMENT_FAILED`。
  - `shouldThrowWhenOrderAlreadyPaidOrFailed`: 斷言 `PAID` 或 `PAYMENT_FAILED` 呼叫 `resolveNextStatus` 皆拋出 `OrderBusinessException` 且 `errorCode == INVALID_ORDER_STATUS`。
  - `shouldThrowWhenCallbackStatusNull`: 斷言 `callbackStatus == null` 拋出 `OrderBusinessException` 且 `errorCode == INVALID_REQUEST`。

- [ ] **Step 2: 執行測試確認失敗（Red）**
  Run: `mvn -o test -pl services/flow-service -Dtest=OrderDomainTest`
  Expected: FAIL（類別尚未建立）

- [ ] **Step 3: 實作 Enums、`OrderBusinessException` 與 `OrderDomain`**
  - 使用 `StringUtils.hasText` 與 `ObjectUtils.isEmpty` 做參數檢查。
  - 異常路徑一律透過 SLF4J `log.error(...)` 記錄後拋出 `OrderBusinessException`。

- [ ] **Step 4: 執行測試確認通過（Green）**
  Run: `mvn -o test -pl services/flow-service -Dtest=OrderDomainTest`
  Expected: `Tests run: 6, Failures: 0, Errors: 0`

- [ ] **Step 5: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/enums/ services/flow-service/src/main/java/com/aiflow/flow/domain/ services/flow-service/src/test/java/com/aiflow/flow/domain/OrderDomainTest.java
  git commit -m "feat(flow-service): add order enums, business exception, and domain rules"
  ```

---

### Task 3: 資料模型與 Repository（`entity/`、`repository/`）

**Files:**
- Create: `services/flow-service/src/main/java/com/aiflow/flow/entity/OrderEntity.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/entity/InventoryEntity.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/repository/OrderRepository.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/repository/InventoryRepository.java`

**Interfaces:**
- Consumes: `OrderStatusEnum`（Task 2）
- Produces:
  - `OrderEntity` (`@Table(name = "orders")`): `id`, `orderNo` (`order_no`, unique), `userId` (`user_id`), `productId` (`product_id`), `quantity`, `status` (`@Enumerated(EnumType.STRING)`), `createdAt`, `updatedAt`
  - `InventoryEntity` (`@Table(name = "inventory")`): `id`, `productId` (`product_id`, unique), `availableStock` (`available_stock`), `updatedAt`
  - `OrderRepository extends JpaRepository<OrderEntity, Long>`: `Optional<OrderEntity> findByOrderNo(String orderNo)`
  - `InventoryRepository extends JpaRepository<InventoryEntity, Long>`:
    - `boolean existsByProductId(String productId)`
    - `@Modifying @Query(value = "UPDATE inventory SET available_stock = available_stock - :quantity, updated_at = CURRENT_TIMESTAMP WHERE product_id = :productId AND available_stock >= :quantity", nativeQuery = true) int deductStock(@Param("productId") String productId, @Param("quantity") int quantity)`
    - `@Modifying @Query(value = "UPDATE inventory SET available_stock = available_stock + :quantity, updated_at = CURRENT_TIMESTAMP WHERE product_id = :productId", nativeQuery = true) int restoreStock(@Param("productId") String productId, @Param("quantity") int quantity)`

- [ ] **Step 1: 建立 `OrderEntity` 與 `InventoryEntity`**
  欄位名稱、型別與 `unique` / `nullable` 約束完全對齊 Spec 第 6.1 節；於 `@PrePersist` / `@PreUpdate` 維護 `createdAt` 與 `updatedAt`。

- [ ] **Step 2: 建立 `OrderRepository` 與 `InventoryRepository`**
  依 Spec 第 6.2 節定義純 JPA 方法與原生 SQL 原子更新方法。

- [ ] **Step 3: 驗證編譯**
  Run: `mvn -o test-compile -pl services/flow-service`
  Expected: `BUILD SUCCESS`

- [ ] **Step 4: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/entity/ services/flow-service/src/main/java/com/aiflow/flow/repository/
  git commit -m "feat(flow-service): add order/inventory entities and repositories"
  ```

---

### Task 4: DTO、Redis 防重鎖與核心商業邏輯（TDD）

**Files:**
- Create: `services/flow-service/src/main/java/com/aiflow/flow/dto/CreateOrderRequest.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/dto/OrderResponse.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/dto/PaymentCallbackRequest.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/dto/ErrorResponse.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/service/OrderDedupLockService.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/service/OrderService.java`
- Test: `services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java`

**Interfaces:**
- Consumes: Task 2（`OrderDomain`, `OrderBusinessException`, Enums）、Task 3（`OrderRepository`, `InventoryRepository`, Entities）、`StringRedisTemplate`、`@Value("${order.dedup.ttl-seconds:5}")`
- Produces:
  - `CreateOrderRequest(String userId, String productId, Integer quantity)`
  - `OrderResponse(String orderNo, String userId, String productId, Integer quantity, OrderStatusEnum status)`（Callback 回應可只回 `orderNo`、`status` 或以 `@JsonInclude(Include.NON_NULL)` 對應 Spec 第 5.2 節）
  - `PaymentCallbackRequest(PaymentCallbackStatusEnum paymentStatus)`
  - `ErrorResponse(String code, String message)`
  - `OrderDedupLockService`: `boolean tryAcquireLock(String dedupKey)`（異常時 `log.error` 並拋 `DEDUP_SERVICE_UNAVAILABLE`）、`void releaseLock(String dedupKey)`（異常時僅 `log.error` 不拋出）
  - `OrderService`:
    - `OrderResponse createOrder(CreateOrderRequest request)`（`@Transactional`）
    - `OrderResponse handlePaymentCallback(String orderNo, PaymentCallbackRequest request)`（`@Transactional`）

- [ ] **Step 1: 建立 DTO 類別**
  使用 Java `record` 或標準 POJO，欄位名稱完全對應 Spec 第 5 節 JSON 契約；`OrderResponse` 加上 `@JsonInclude(JsonInclude.Include.NON_NULL)` 使 Callback 回應精準只輸出 `orderNo` 與 `status`。

- [ ] **Step 2: 先撰寫失敗測試 `OrderServiceTest.java`**
  以乾淨的 Fake／Stub（不依賴 Mockito inline agent）測試以下 11 個核心商業邏輯與 Review Focus 案例：
  1. `shouldCreateOrderSuccessfullyAndKeepDedupLock`
  2. `shouldRejectWhenDuplicateRequestBlockedByRedis`
  3. `shouldRejectWhenRedisUnavailable`
  4. `shouldRejectAndReleaseLockWhenStockInsufficient`
  5. `shouldRejectAndReleaseLockWhenProductNotFound`
  6. `shouldReleaseLockAndPropagateWhenOrderSaveFails`
  7. `shouldRejectWhenCreateOrderRequestInvalid`（涵蓋 `null`、空白 `userId`/`productId`、`quantity = 0`、`-1`）
  8. `shouldMarkOrderPaidWhenPaymentCallbackSuccess`
  9. `shouldMarkOrderFailedAndRestoreStockWhenPaymentCallbackFailed`
  10. `shouldRejectDuplicatePaymentCallbackWithoutRestoringStock`（涵蓋已 `PAID` 與已 `PAYMENT_FAILED`，斷言 `restoreStock` 次數為 `0`）
  11. `shouldRejectWhenCallbackOrderNotFound`

- [ ] **Step 3: 執行測試確認失敗（Red）**
  Run: `mvn -o test -pl services/flow-service -Dtest=OrderServiceTest`
  Expected: FAIL（`OrderService` / `OrderDedupLockService` 尚未建立）

- [ ] **Step 4: 實作 `OrderDedupLockService` 與 `OrderService`**
  - `OrderDedupLockService`：使用 `StringRedisTemplate.opsForValue().setIfAbsent(dedupKey, "1", Duration.ofSeconds(ttlSeconds))`；`tryAcquireLock` 遇到任何例外以 `log.error` 記錄並拋出 `OrderBusinessException(DEDUP_SERVICE_UNAVAILABLE)`；`releaseLock` 遇到例外僅 `log.error` 記錄不覆蓋原例外。
  - `OrderService`：依 Spec 第 4.2、4.3 節完整實作，驗證一律使用 `org.springframework.util`，日誌僅用 `log.info` 與 `log.error`。

- [ ] **Step 5: 執行測試確認通過（Green）**
  Run: `mvn -o test -pl services/flow-service -Dtest=OrderDomainTest,OrderServiceTest`
  Expected: 全部測試通過（`Failures: 0, Errors: 0`）

- [ ] **Step 6: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/dto/ services/flow-service/src/main/java/com/aiflow/flow/service/ services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java
  git commit -m "feat(flow-service): implement redis dedup lock and order service logic"
  ```

---

### Task 5: Controller、例外處理與全專案最終驗收

**Files:**
- Create: `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderController.java`
- Create: `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderExceptionHandler.java`

**Interfaces:**
- Consumes: `OrderService`（Task 4）、`OrderBusinessException`（Task 2）、DTOs（Task 4）
- Produces:
  - `POST /api/v1/orders` → HTTP `201 Created` + `OrderResponse`
  - `POST /api/v1/orders/{orderNo}/payment-callback` → HTTP `200 OK` + `OrderResponse`
  - `OrderExceptionHandler` (`@RestControllerAdvice`):
    - `OrderBusinessException` → 依 `errorCode.getHttpStatus()` 回傳 `ErrorResponse(code, message)`，並 `log.error`
    - `HttpMessageNotReadableException`（含非法 Enum 值）→ 回傳 `400 Bad Request` + `ErrorResponse("INVALID_REQUEST", ...)`，並 `log.error`
    - 其他未預期 `Exception` → 回傳 `500 Internal Server Error` + `ErrorResponse("INTERNAL_ERROR", ...)`，並 `log.error`

- [ ] **Step 1: 實作 `OrderController` 與 `OrderExceptionHandler`**
  嚴格對齊 Spec 第 5 節路徑、HTTP Method、HTTP Status 與回應格式；不寫任何商業邏輯在 Controller 層。

- [ ] **Step 2: 執行全專案測試與合規掃描**
  Run: `mvn -o test`
  Expected: `ai-flow`、`adapter`（6 tests）、`flow-service`（`OrderDomainTest` + `OrderServiceTest`）全數 `BUILD SUCCESS`、`Failures: 0, Errors: 0`。
  並檢查 `services/flow-service` 無任何 `RestTemplate`、`log.warn` 或未核准套件。

- [ ] **Step 3: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/controller/
  git commit -m "feat(flow-service): add order controller and exception handler"
  ```
