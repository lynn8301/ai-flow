# Order Callback Security & Transaction Boundary Hardening Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 為 `services/flow-service` 補齊支付 Callback 的 HMAC-SHA256 簽章與 Timestamp 防重放驗證，並將 `OrderService.createOrder` 的 Redis 防重鎖與 DB 交易邊界分離，同時強化 `InventoryRepository` 的 `@Modifying` 快取同步。

**Architecture:** 新增 `PaymentCallbackVerifier`（使用 JDK 21 內建 `javax.crypto.Mac` + `MessageDigest.isEqual` + `HexFormat` + 可注入 `Clock`）於 `OrderController` 驗證原始 `rawBody`、`X-Timestamp` 與 `X-Signature`，驗簽通過後再以 Jackson 3 `ObjectMapper` 反序列化。`OrderService.createOrder` 改注入 Spring 內建 `TransactionOperations`（`TransactionTemplate`），在 DB 交易外搶鎖並於外層 `catch` 統一釋放鎖，DB 交易僅包覆 `deductStock` 與 `orderRepository.save`。

**Tech Stack:** Java 21, Spring Boot 4.2.1, Spring Web, Spring Data JPA, Spring Data Redis, Jackson 3 (`tools.jackson.databind.ObjectMapper`), Lombok, JUnit 6, Maven Multi-Module

**Spec:** `docs/superpowers/specs/2026-12-29-order-security-transaction-design.md`

## Global Constraints

- **零新增外部套件**：不得修改任何 `pom.xml`。
- **不修改 `adapter` 模組**，且不在 `adapter` 內建立 `Properties`。
- **Lombok 慣例**：Bean 使用 `@RequiredArgsConstructor` + `@Slf4j`；含欄位 Enum 使用 `@Getter` + `@RequiredArgsConstructor`；DTO 使用 `@Data` + `@Builder`；Entity 使用 `@Getter` + `@Builder` + `@NoArgsConstructor(PROTECTED)` + `@AllArgsConstructor(PRIVATE)`。
- **驗證與日誌**：空值與字串檢查使用 `org.springframework.util`（`StringUtils`、`ObjectUtils`）；日誌僅用 `log.info` 與 `log.error`（禁用 `log.warn` 與手寫 `LoggerFactory`）；**絕不可於 Log 印出 `secret` 或完整簽章明文**。
- **常數時間簽章比對**：必須使用 `MessageDigest.isEqual`，禁用 `String.equals`。
- **測試規範**：聚焦 `service/` 與 `domain/` 核心邏輯；採純 Java Stub / `Proxy`（避免 JDK 21 Mockito self-attach 警告），不寫低價值 Getter/Setter 測試。
- **API 契約**：`POST /api/v1/orders` 不變；`POST /api/v1/orders/{orderNo}/payment-callback` 需帶 `X-Timestamp`、`X-Signature`，驗簽失敗回 `401 INVALID_CALLBACK_SIGNATURE`。

## Review Focus

- **密鑰空白（Fail-Closed）**：`stg`/`prod` 未注入 `PAYMENT_CALLBACK_SECRET` 時，`PaymentCallbackVerifier` 必須直接拒絕並回 `401 INVALID_CALLBACK_SIGNATURE`，不可用空字串算出有效 HMAC。
- **大寫 Hex 簽章相容或嚴格處理**：比對前將 incoming `X-Signature` `trim().toLowerCase(Locale.ROOT)` 後與預期小寫 Hex bytes 做 `MessageDigest.isEqual`，避免合法大寫 Hex 被誤判，同時維持常數時間比對。
- **驗簽通過但 JSON 格式／Enum 值非法**：`OrderController` 手動呼叫 Jackson 3 `objectMapper.readValue(...)` 會拋出 `tools.jackson.core.JacksonException`（而非僅 `HttpMessageNotReadableException`），`OrderExceptionHandler` 須同步攔截並回 `400 INVALID_REQUEST`。
- **DB Commit 階段拋出例外**：`transactionOperations.execute(...)` 內 `deductStock` 與 `save` 成功但 Commit 拋出 `RuntimeException` 時，外層 `catch` 仍須釋放 Redis 防重鎖並重拋例外。
- **Redis 搶鎖必須早於 DB 交易開啟**：`OrderServiceTest` 須顯式驗證呼叫順序為 `tryAcquireLock` → `transactionOperations.execute`，且參數無效或搶鎖失敗時 `transactionOperations.execute` 呼叫次數為 `0`。

---

### Task 1: 環境設定與錯誤碼擴充（`deploy/`、`OrderErrorCodeEnum`）

**Files:**
- Modify: `deploy/dev/application-dev.yml`
- Modify: `deploy/stg/application-stg.yml`
- Modify: `deploy/prod/application-prod.yml`
- Modify: `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderErrorCodeEnum.java`

**Interfaces:**
- Consumes: `org.springframework.http.HttpStatus`
- Produces:
  - `OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE(HttpStatus.UNAUTHORIZED, "Invalid payment callback signature")`
  - 設定鍵 `payment.callback.secret`、`payment.callback.allowed-skew-seconds`（預設 `300`）

- [ ] **Step 1: 更新 `deploy/{dev,stg,prod}/application-*.yml`**
  `dev` 加上 `payment.callback.secret: ${PAYMENT_CALLBACK_SECRET:dev-callback-secret-change-me}` 與 `allowed-skew-seconds: 300`；`stg` 與 `prod` 加上 `payment.callback.secret: ${PAYMENT_CALLBACK_SECRET:}`（無明文預設）與 `allowed-skew-seconds: 300`。

- [ ] **Step 2: 更新 `OrderErrorCodeEnum.java`**
  新增 `INVALID_CALLBACK_SIGNATURE(HttpStatus.UNAUTHORIZED, "Invalid payment callback signature")`。

- [ ] **Step 3: 驗證編譯**
  Run: `mvn -o test-compile -pl services/flow-service -am`
  Expected: `BUILD SUCCESS`

- [ ] **Step 4: Commit**
  ```bash
  git add deploy/ services/flow-service/src/main/java/com/aiflow/flow/enums/OrderErrorCodeEnum.java
  git commit -m "feat(flow-service): add callback signature config and 401 error code"
  ```

---

### Task 2: 支付 Callback HMAC-SHA256 驗簽與 Timestamp 防重放（TDD）

**Files:**
- Create: `services/flow-service/src/main/java/com/aiflow/flow/service/PaymentCallbackVerifier.java`
- Test: `services/flow-service/src/test/java/com/aiflow/flow/service/PaymentCallbackVerifierTest.java`

**Interfaces:**
- Consumes: `OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE`（Task 1）、`OrderBusinessException`、`@Value("${payment.callback.secret:}")`、`@Value("${payment.callback.allowed-skew-seconds:300}")`、`java.time.Clock`
- Produces:
  - `PaymentCallbackVerifier`:
    - `public void verify(String orderNo, String timestampHeader, String signatureHeader, String rawBody)`
    - `public String computeSignature(String timestamp, String orderNo, String rawBody)`（供測試與驗證統一使用，算法 `HMAC-SHA256(secret, timestamp + "." + orderNo + "." + rawBody)` 小寫 Hex）

- [ ] **Step 1: 先撰寫失敗測試 `PaymentCallbackVerifierTest.java`**
  使用固定 `Clock.fixed(Instant.ofEpochSecond(1_766_990_000L), ZoneOffset.UTC)` 測試 6 個案例：
  1. `shouldPassWhenSignatureAndTimestampValid`（含大寫 Hex 簽章亦能通過）
  2. `shouldRejectWhenSignatureInvalid`（竄改簽章或竄改 `rawBody` / `orderNo` 皆拋 `INVALID_CALLBACK_SIGNATURE`）
  3. `shouldRejectWhenHeadersMissingOrBlank`（`X-Timestamp`、`X-Signature` 或 `rawBody` 為 `null` / 空白）
  4. `shouldRejectWhenTimestampExpiredOrTooFarInFuture`（`-301s`、`+301s`、非數字字串 `"abc"`）
  5. `shouldRejectWhenSecretNotConfigured`（`secret` 為 `""` 或 `"   "` → Fail-Closed 拋 `INVALID_CALLBACK_SIGNATURE`）
  6. `shouldPassAtExactAllowedSkewBoundary`（剛好 `±300s` 邊界值合法通過）

- [ ] **Step 2: 執行測試確認失敗（Red）**
  Run: `mvn -o test -pl services/flow-service -am -Dtest=PaymentCallbackVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
  Expected: FAIL（`PaymentCallbackVerifier` 尚未建立）

- [ ] **Step 3: 實作 `PaymentCallbackVerifier.java`**
  - 標記 `@Slf4j`、`@Service`，提供 `@Autowired` 預設 `Clock.systemUTC()` 建構子與 package-private 含 `Clock` 測試建構子。
  - 使用 `StringUtils.hasText`、`javax.crypto.Mac`（`HmacSHA256`）、`HexFormat.of()`、`MessageDigest.isEqual(...)`。
  - 所有失敗分支僅以 `log.error` 記錄 `orderNo` 與原因（絕不印出 `secret` 與完整簽章），拋出 `OrderBusinessException(INVALID_CALLBACK_SIGNATURE)`。

- [ ] **Step 4: 執行測試確認通過（Green）**
  Run: `mvn -o test -pl services/flow-service -am -Dtest=PaymentCallbackVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
  Expected: `Tests run: 6, Failures: 0, Errors: 0`

- [ ] **Step 5: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/service/PaymentCallbackVerifier.java services/flow-service/src/test/java/com/aiflow/flow/service/PaymentCallbackVerifierTest.java
  git commit -m "feat(flow-service): implement HMAC-SHA256 payment callback verifier"
  ```

---

### Task 3: 分離 Redis 防重鎖與 DB 交易邊界及強化 `@Modifying`（TDD）

**Files:**
- Modify: `services/flow-service/src/main/java/com/aiflow/flow/repository/InventoryRepository.java`
- Modify: `services/flow-service/src/main/java/com/aiflow/flow/service/OrderService.java`
- Test: `services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java`

**Interfaces:**
- Consumes: `org.springframework.transaction.support.TransactionOperations`（Spring Boot 自動配置 `TransactionTemplate`）
- Produces:
  - `InventoryRepository`: `deductStock` 與 `restoreStock` 標記 `@Modifying(clearAutomatically = true, flushAutomatically = true)`
  - `OrderService(OrderRepository, InventoryRepository, OrderDedupLockService, TransactionOperations)`（透過 `@RequiredArgsConstructor` 注入）

- [ ] **Step 1: 先更新 `OrderServiceTest.java` 加入交易順序與 Commit 失敗測試（Red）**
  新增純 Java `StubTransactionOperations implements TransactionOperations`（記錄執行順序與呼叫次數，支援模擬 Commit 階段拋出例外），並新增兩個測試案例：
  1. `shouldAcquireRedisLockBeforeOpeningDbTransaction`（斷言事件順序為 `["REDIS_ACQUIRE", "TX_BEGIN", "TX_COMMIT"]`，且重複請求或無效參數時 `txCallCount == 0`）
  2. `shouldReleaseLockWhenTransactionCommitFails`（模擬 DB Commit 失敗拋出 `RuntimeException` → 斷言例外向上拋出且 `dedupLockService.releaseCount == 1`）

- [ ] **Step 2: 執行測試確認失敗（Red）**
  Run: `mvn -o test -pl services/flow-service -am -Dtest=OrderServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
  Expected: FAIL（`OrderService` 尚未接收 `TransactionOperations`）

- [ ] **Step 3: 更新 `InventoryRepository.java` 與 `OrderService.java`**
  - `InventoryRepository`：`@Modifying` 改為 `@Modifying(clearAutomatically = true, flushAutomatically = true)`。
  - `OrderService`：注入 `private final TransactionOperations transactionOperations;`；移除 `createOrder` 方法層 `@Transactional`；先做參數檢查與 `tryAcquireLock(dedupKey)`，再以 `transactionOperations.execute(status -> ...)` 包覆 `deductStock` 與 `orderRepository.save`；外層 `catch (Exception ex)` 統一呼叫 `releaseLock(dedupKey)` 後重拋。

- [ ] **Step 4: 執行測試確認通過（Green）**
  Run: `mvn -o test -pl services/flow-service -am -Dtest=OrderServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
  Expected: `Tests run: 13, Failures: 0, Errors: 0`

- [ ] **Step 5: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/repository/InventoryRepository.java services/flow-service/src/main/java/com/aiflow/flow/service/OrderService.java services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java
  git commit -m "refactor(flow-service): isolate redis lock from db transaction and harden @Modifying"
  ```

---

### Task 4: Controller 整合驗簽、例外處理、`README.md` 更新與全專案驗收

**Files:**
- Modify: `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderController.java`
- Modify: `services/flow-service/src/main/java/com/aiflow/flow/exception/OrderExceptionHandler.java`
- Modify: `README.md`

**Interfaces:**
- Consumes: `PaymentCallbackVerifier`（Task 2）、`tools.jackson.databind.ObjectMapper`、`OrderService`（Task 3）
- Produces:
  - `OrderController.handlePaymentCallback(@PathVariable("orderNo") String orderNo, @RequestHeader(value = "X-Timestamp", required = false) String timestamp, @RequestHeader(value = "X-Signature", required = false) String signature, @RequestBody(required = false) String rawBody)`
  - `OrderExceptionHandler` 額外攔截 `tools.jackson.core.JacksonException` → `400 INVALID_REQUEST`

- [ ] **Step 1: 更新 `OrderController.java` 與 `OrderExceptionHandler.java`**
  - `OrderController` 透過 `@RequiredArgsConstructor` 注入 `OrderService`、`PaymentCallbackVerifier`、`ObjectMapper`。
  - `handlePaymentCallback` 先呼叫 `paymentCallbackVerifier.verify(orderNo, timestamp, signature, rawBody)`，通過後再以 `objectMapper.readValue(rawBody, PaymentCallbackRequest.class)` 反序列化並交由 `orderService.handlePaymentCallback(orderNo, request)`。
  - `OrderExceptionHandler` 新增 `@ExceptionHandler(JacksonException.class)`，記錄 `log.error` 並回傳 `400 INVALID_REQUEST`。

- [ ] **Step 2: 更新 `README.md`**
  在 Quick Start 與支付 Callback API 速查補上 `X-Timestamp`、`X-Signature` 規格與可直接執行的 `openssl dgst -sha256 -hmac` 簽章 `curl` 範例，以及錯誤碼對照說明。

- [ ] **Step 3: 執行全專案測試與合規掃描**
  Run: `mvn -o test && (grep -rn "LoggerFactory\|RestTemplate\|log\.warn" adapter/src services/flow-service/src || echo "CLEAN")`
  Expected: 全專案 **31 項測試全數通過**（`adapter` 6 + `flow-service` 25：`OrderDomainTest` 6 + `OrderServiceTest` 13 + `PaymentCallbackVerifierTest` 6），且掃描結果為 `CLEAN`。

- [ ] **Step 4: Commit**
  ```bash
  git add services/flow-service/src/main/java/com/aiflow/flow/controller/OrderController.java services/flow-service/src/main/java/com/aiflow/flow/exception/OrderExceptionHandler.java README.md
  git commit -m "feat(flow-service): enforce callback HMAC verification in controller and update README"
  ```
