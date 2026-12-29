# Order Callback Security & Transaction Boundary Hardening Design Spec

> **狀態**：`Approved`
> **目標服務**：`services/flow-service`（連動環境設定 `deploy/{dev,stg,prod}`）
> **建立日期**：`2026-12-29`
> **適用流程**：Superpowers（`Brainstorming` → `Spec Approved` → `Writing Plans` → `TDD Implementation` → `Verification`）

---

## 1. 背景與動機（Intent & Why）
* **要解決的問題**：
  1. **安全性缺口**：目前支付 Callback API（`POST /api/v1/orders/{orderNo}/payment-callback`）沒有任何來源驗證，任何知悉 `orderNo` 的呼叫方都可偽造 `SUCCESS` 免費將訂單標記為已付款，或偽造 `FAILED` 惡意觸發庫存回補。
  2. **交易邊界風險**：目前 `OrderService.createOrder` 將整個方法掛上 `@Transactional`，導致 Redis 網路 I/O 在 DB 交易內執行、拉長資料庫連線佔用；且若 DB Commit 階段發生例外，外層未能保證釋放 Redis 防重鎖。此外，`InventoryRepository` 的 `@Modifying` 尚未設定快取同步選項。
* **成功標準（Success Criteria）**：
  * 未帶合法 `X-Timestamp` / `X-Signature`、簽章錯誤或時間戳超過 ±300 秒的支付 Callback 一律被拒絕並回傳 `401 Unauthorized`（`INVALID_CALLBACK_SIGNATURE`）。
  * `OrderService.createOrder` 在 DB 交易**外部**完成 Redis 搶鎖與失敗釋鎖，DB 交易僅包覆庫存扣減與訂單寫入，且 DB Commit 失敗時亦會自動釋放 Redis 防重鎖。
  * `InventoryRepository` 原生 SQL 更新均啟用 `clearAutomatically = true, flushAutomatically = true`。
  * 不引入任何未核准套件，全專案單元測試 100% 通過。

---

## 2. 範圍界定（Goals / Non-Goals / Anti-Goals）
* **Goals（本次必達目標）**
  * [ ] 實作 `PaymentCallbackVerifier`（JDK 內建 `javax.crypto.Mac` HMAC-SHA256 + `MessageDigest.isEqual` + Timestamp ±300 秒防重放）。
  * [ ] 更新 `OrderController.handlePaymentCallback` 接收 `X-Timestamp`、`X-Signature` 與 `rawBody`，驗簽通過後再反序列化交由 `OrderService`。
  * [ ] 重構 `OrderService.createOrder`，以 `TransactionOperations`（`TransactionTemplate`）收斂最小 DB 交易邊界，將 Redis 搶鎖與失敗釋鎖移至交易外。
  * [ ] 更新 `InventoryRepository` 的 `@Modifying(clearAutomatically = true, flushAutomatically = true)`。
  * [ ] 於 `deploy/{dev,stg,prod}/application-*.yml` 補上 `payment.callback.secret` 與 `payment.callback.allowed-skew-seconds` 設定，並同步更新 `README.md` 範例。
  * [ ] 補齊 `PaymentCallbackVerifierTest` 與更新 `OrderServiceTest` 核心商業邏輯測試。
* **Non-Goals（本次明確不做）**
  * 不實作逾時未付款自動關單（留待下一輪 RabbitMQ TTL + DLX Spec）。
  * 不引入 Spring Security 或第三方 JWT／簽章套件。
  * 不變更 `POST /api/v1/orders` 的 Request／Response 契約。
* **Anti-Goals（即使技術上可行也不可發生的反目標）**
  * 不可使用一般字串 `String.equals` 比對簽章（必須使用 `MessageDigest.isEqual` 常數時間比對）。
  * 不可在密鑰（`payment.callback.secret`）未設定時放行 Callback（必須 Fail-Closed 拒絕）。
  * 不可將密鑰明文寫死在 Java 程式碼中或印出於 Log 中。
  * 不可違反 `AGENTS.md`（禁止新增未核准套件、禁止 `RestTemplate`、禁止 `log.warn`、禁止手寫 `LoggerFactory`）。

---

## 3. 方案評估與權衡（Approaches & Trade-offs）

### 3.1 支付 Callback 驗簽與防重放
| 方案 | 做法簡述 | 優點 | 缺點／風險 |
| :--- | :--- | :--- | :--- |
| **方案 A（採用）**：獨立 `PaymentCallbackVerifier` + Controller 接收 `rawBody` | Controller 讀取 `X-Timestamp`、`X-Signature` 與原始 `String rawBody`，先交由 `PaymentCallbackVerifier` 驗簽與檢查時間窗，通過後再以 Jackson 3 `ObjectMapper` 反序列化。 | 驗證原始字串不受 JSON 空白或欄位順序影響、零新套件、無需處理 Servlet Stream 重讀、單元測試最單純。 | Controller 需顯式反序列化 JSON Body（僅 1 個 Endpoint，成本極低）。 |
| **方案 B**：Servlet `OncePerRequestFilter` + `ContentCachingRequestWrapper` | 透過 Filter 攔截 `/payment-callback` 包裝請求流驗簽。 | Controller 保持極簡。 | 需維護路徑匹配與 Request Stream 包裝，單元測試較複雜。 |

### 3.2 Redis 防重鎖與 DB 交易邊界分離
| 方案 | 做法簡述 | 優點 | 缺點／風險 |
| :--- | :--- | :--- | :--- |
| **方案 A（採用）**：`OrderService.createOrder` 改用 `TransactionOperations` 收斂最小 DB 交易 | `createOrder` 不掛 `@Transactional`，先驗參數 → 搶 Redis 鎖 → `transactionOperations.execute(...)` 僅執行 `deductStock` + `save`；任何業務或 Commit 例外於外層 `catch` 釋放 Redis 鎖。 | Redis I/O 不佔用 DB 連線、DB Commit 失敗亦確保釋放鎖、無 `@Transactional` 自呼叫失效問題、單元測試可輕量注入 Stub。 | 需多注入一個 Spring 內建的 `TransactionOperations`。 |
| **方案 B**：保留 `@Transactional` + `TransactionSynchronization.afterRollback` | 在交易內搶鎖，註冊 Rollback 回呼釋放鎖。 | 程式碼變動較少。 | DB 交易開啟後才打 Redis，Redis 慢會拖垮 DB 連線池。 |

* **採用理由**：兩項均採方案 A，在不新增任何套件的前提下同時達成高安全性（Raw Body HMAC 常數時間驗簽）與最小 DB 鎖／連線佔用，且高度可測試。

---

## 4. 核心商業邏輯與邊界條件（Business Rules & Edge Cases）

### 4.1 新增錯誤碼（`OrderErrorCodeEnum`）
* `INVALID_CALLBACK_SIGNATURE(HttpStatus.UNAUTHORIZED, "Invalid payment callback signature")`（HTTP `401`）

### 4.2 支付 Callback 驗簽規則（`PaymentCallbackVerifier.verify`）
* **簽章輸入字串**：`String payload = timestampHeader.trim() + "." + orderNo.trim() + "." + rawBody;`
* **簽章演算法**：`HMAC-SHA256(secret, payload)` 轉為小寫十六進位字串（`HexFormat.of().formatHex(...)`）。
* **檢查順序（任一失敗皆 `log.error` 並拋出 `OrderBusinessException(INVALID_CALLBACK_SIGNATURE)`）**：
  1. 檢查設定的 `secret` 非空白（`StringUtils.hasText`）；若為空代表環境未正確設定密鑰，**Fail-Closed** 拒絕（Log 不可印出 secret）。
  2. 檢查 `orderNo`、`X-Timestamp`、`X-Signature`、`rawBody` 皆非空白（`StringUtils.hasText`）。
  3. 解析 `X-Timestamp` 為 `long`（Unix Epoch 秒）；格式錯誤則拒絕。
  4. 時間窗檢查：`Math.abs(clock.instant().getEpochSecond() - timestampSec) > allowedSkewSeconds`（預設 `300` 秒）→ 拒絕（防重放與異常未來時間戳）。
  5. 計算預期簽章 bytes（UTF-8）與 `signatureHeader.trim().toLowerCase(Locale.ROOT)` bytes（UTF-8），以 **`MessageDigest.isEqual(expected, actual)`** 比對，不符即拒絕。

### 4.3 建立訂單交易邊界（`OrderService.createOrder`）
1. **交易外**：檢查 `request` 非空，呼叫 `OrderDomain.buildDedupKey(...)` 驗證參數並產生 `dedupKey`。
2. **交易外**：呼叫 `orderDedupLockService.tryAcquireLock(dedupKey)`（搶鎖失敗拋 `409 DUPLICATE_ORDER_REQUEST`；Redis 異常拋 `503 DEDUP_SERVICE_UNAVAILABLE`）。
3. **最小 DB 交易內（`transactionOperations.execute(...)`）**：
   * 呼叫 `inventoryRepository.deductStock(productId, quantity)`（回傳 `0` 則區分 `PRODUCT_NOT_FOUND` 或 `INSUFFICIENT_STOCK` 拋出）。
   * 建立 `OrderEntity` 並 `orderRepository.save(order)`。
4. **外層例外捕捉**：
   * 任何 `OrderBusinessException` 或非預期例外（包含 DB Commit 階段失敗）→ 統一於外層 `catch` 呼叫 `orderDedupLockService.releaseLock(dedupKey)` 並重拋原例外。
   * 僅當 DB 交易**完整 Commit 成功**後，才保留 Redis 防重鎖至 TTL 到期。

### 4.4 日誌規範
* 驗簽通過不需印出敏感資訊（僅保留 `OrderService` 原有 `log.info`）。
* 所有驗簽失敗、缺 Header、過期 Timestamp、密鑰缺失或交易失敗一律使用 `log.error(...)`，**絕不印出 `secret` 與完整簽章明文**，亦**不使用 `log.warn(...)`**。

---

## 5. API 介面契約（API Contract — 本次經核准調整 Callback Header）
> `POST /api/v1/orders` 契約完全不變；僅為 `POST /api/v1/orders/{orderNo}/payment-callback` 新增必要安全 Header。

### 5.1 支付 Callback（更新後契約）
* **Endpoint**：`POST /api/v1/orders/{orderNo}/payment-callback`
* **Required Headers**：
  * `Content-Type: application/json`
  * `X-Timestamp`: Unix Epoch 秒數（例如 `1766990000`），與伺服器時間差須在 ±300 秒內
  * `X-Signature`: `HMAC-SHA256(secret, "<X-Timestamp>.<orderNo>.<rawBody>")` 小寫 Hex 字串
* **Request Body**：
  ```json
  {
    "paymentStatus": "SUCCESS"
  }
  ```
* **Response（200 OK）**：不變（`{"orderNo": "...", "status": "PAID"}`）
* **新增錯誤回應情境**：
  * `401 Unauthorized`：`{"code": "INVALID_CALLBACK_SIGNATURE", "message": "..."}`（缺 Header、Timestamp 過期／格式錯誤、簽章不符、或伺服器未設定密鑰）
  * 原有 `400 INVALID_REQUEST`（包含驗簽通過但 JSON 格式或 Enum 值非法）、`404 ORDER_NOT_FOUND`、`409 INVALID_ORDER_STATUS` 維持不變。

---

## 6. 資料模型與查詢策略（Entity & Repository）
* **Entity**：無需變更資料表欄位。
* **Repository（`InventoryRepository`）**：
  * `deductStock` 與 `restoreStock` 維持既有原生 SQL，將 `@Modifying` 強化為：
    `@Modifying(clearAutomatically = true, flushAutomatically = true)`
  * 理由：確保同交易內若後續有 JPA Entity 讀取時不會讀到一級快取的舊庫存數值。

---

## 7. 外部系統整合與環境設定（Adapter & Deploy Config）
* **外部系統整合**：無（不修改 `adapter`）。
* **環境設定（`deploy/{dev,stg,prod}/application-*.yml`）**：
  * `dev`：
    ```yaml
    payment:
      callback:
        secret: ${PAYMENT_CALLBACK_SECRET:dev-callback-secret-change-me}
        allowed-skew-seconds: 300
    ```
  * `stg` / `prod`：
    ```yaml
    payment:
      callback:
        secret: ${PAYMENT_CALLBACK_SECRET:}
        allowed-skew-seconds: 300
    ```
    > `stg` / `prod` 不提供硬編碼預設密鑰；若部署忘記注入環境變數 `PAYMENT_CALLBACK_SECRET`，將自動 Fail-Closed 拒絕所有 Callback。

---

## 8. 預計異動檔案清單（File Plan — 核准閘門）
> 依 `AGENTS.md` 規範：核准本 Spec 即代表同意以下新增與修改檔案清單。

| 動作（新增／修改） | 檔案路徑 | 理由與職責 |
| :--- | :--- | :--- |
| 修改 | `deploy/dev/application-dev.yml` | 新增 `payment.callback.secret`（dev 測試預設值）與 `allowed-skew-seconds: 300` |
| 修改 | `deploy/stg/application-stg.yml` | 新增 `payment.callback.secret`（環境變數注入，無明文預設）與 `allowed-skew-seconds: 300` |
| 修改 | `deploy/prod/application-prod.yml` | 新增 `payment.callback.secret`（環境變數注入，無明文預設）與 `allowed-skew-seconds: 300` |
| 修改 | `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderErrorCodeEnum.java` | 新增 `INVALID_CALLBACK_SIGNATURE(HttpStatus.UNAUTHORIZED, ...)` |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/service/PaymentCallbackVerifier.java` | 封裝 HMAC-SHA256 簽章計算、常數時間比對與 Timestamp 防重放驗證 |
| 修改 | `services/flow-service/src/main/java/com/aiflow/flow/repository/InventoryRepository.java` | 將 `@Modifying` 調整為 `@Modifying(clearAutomatically = true, flushAutomatically = true)` |
| 修改 | `services/flow-service/src/main/java/com/aiflow/flow/service/OrderService.java` | 移除 `createOrder` 方法層 `@Transactional`，改以 `TransactionOperations` 包覆最小 DB 寫入範圍，於外層 `catch` 統一釋放 Redis 鎖 |
| 修改 | `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderController.java` | `handlePaymentCallback` 接收 `X-Timestamp`、`X-Signature` 與 `rawBody`，呼叫 `PaymentCallbackVerifier` 驗簽後以 `ObjectMapper` 反序列化 |
| 修改 | `services/flow-service/src/main/java/com/aiflow/flow/exception/OrderExceptionHandler.java` | 補上對 Jackson 3 `JacksonException` 的攔截，確保驗簽通過但 JSON／Enum 非法時穩定回傳 `400 INVALID_REQUEST` |
| 新增 | `services/flow-service/src/test/java/com/aiflow/flow/service/PaymentCallbackVerifierTest.java` | 測試合法簽章、錯誤簽章、缺 Header、過期／超前 Timestamp、非數字 Timestamp、密鑰空白 Fail-Closed |
| 修改 | `services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java` | 配合 `TransactionOperations` 補測 DB Commit 失敗時仍釋放 Redis 鎖，並驗證 Redis 搶鎖發生在 DB 交易開啟之前 |
| 修改 | `README.md` | 更新支付 Callback 的 `X-Timestamp` / `X-Signature` Header 規格與 `curl` 簽章計算範例 |

* **套件相依變更**：無（完全使用 JDK 21 內建 `javax.crypto.Mac`、`java.security.MessageDigest`、`java.util.HexFormat` 與 Spring 內建 `TransactionOperations`）。

---

## 9. 核心商業邏輯測試案例（Business Logic Test Cases）
> 聚焦於 `service/` 與 `domain/` 的核心安全驗簽與交易邊界條件；使用純 Java Stub／Fake（不依賴 Mockito inline agent）。

| 測試類別 | 測試案例（lowerCamelCase） | 測試情境與預期結果 |
| :--- | :--- | :--- |
| `PaymentCallbackVerifierTest` | `shouldPassWhenSignatureAndTimestampValid` | 合法 `X-Timestamp` 與正確 HMAC-SHA256 小寫 Hex 簽章 → 驗證通過不拋例外 |
| `PaymentCallbackVerifierTest` | `shouldRejectWhenSignatureInvalid` | 簽章竄改或 Body 被改動 → 拋出 `INVALID_CALLBACK_SIGNATURE`（401） |
| `PaymentCallbackVerifierTest` | `shouldRejectWhenHeadersMissingOrBlank` | 缺 `X-Timestamp` 或 `X-Signature` → 拋出 `INVALID_CALLBACK_SIGNATURE`（401） |
| `PaymentCallbackVerifierTest` | `shouldRejectWhenTimestampExpiredOrTooFarInFuture` | 時間差超過 ±300 秒或非數字 → 拋出 `INVALID_CALLBACK_SIGNATURE`（401） |
| `PaymentCallbackVerifierTest` | `shouldRejectWhenSecretNotConfigured` | `secret` 為空字串 → Fail-Closed 拋出 `INVALID_CALLBACK_SIGNATURE`（401） |
| `OrderServiceTest` | `shouldAcquireRedisLockBeforeOpeningDbTransaction` | 驗證呼叫順序：`tryAcquireLock` 先於 `transactionOperations.execute` 執行 |
| `OrderServiceTest` | `shouldReleaseLockWhenTransactionCommitFails` | 模擬 `transactionOperations.execute` 在 Commit 階段拋出例外 → 驗證 `releaseLock` 被呼叫 1 次且例外向上拋出 |

---

## 10. 開發流程檢核表（Superpowers Flow）
- [x] **Step 1：Brainstorming** — 釐清安全與交易範圍，採納兩項方案 A
- [x] **Step 2：Spec Approved** — 本文件審核通過（含 Callback API Header 契約變更與預計異動檔案清單）
- [x] **Step 3：Writing Plans** — 拆解成小步驟實作計畫
- [x] **Step 4：TDD Implementation** — 依計畫實作並補齊核心商業邏輯測試
- [x] **Step 5：Verification** — 執行全專案測試驗證與合規掃描
