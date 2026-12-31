# Create Order Feature Design Spec

> **狀態**：`Approved`
> **目標服務**：`services/flow-service`
> **建立日期**：`2026-12-23`
> **適用流程**：Superpowers（`Brainstorming` → `Spec Approved` → `Writing Plans` → `TDD Implementation` → `Verification`）

---

## 1. 背景與動機（Intent & Why）
* **要解決的問題**：在 `flow-service` 中建立完整的訂單建立與支付結果回調流程，並妥善處理真實交易中最常見的三個風險場景：**短時間內重複送出**、**庫存不足（與併發超賣）**、以及**支付 Callback 狀態更新與庫存回補**。
* **成功標準（Success Criteria）**：
  * 不需前端額外產生 `requestId`；同一使用者在防重時間窗（預設 5 秒）內重複送出相同商品與數量的下單請求時，系統透過 Redis 原子鎖穩定拒絕並回傳明確錯誤訊息，不產生重複訂單。
  * 庫存不足時拒絕建單、釋放防重鎖且不扣減庫存；併發下單時不會發生超賣（庫存不為負數）。
  * 支付 Callback 成功時訂單正確轉為 `PAID`；失敗時轉為 `PAYMENT_FAILED` 並精準回補庫存；重複 Callback 不會重複異動狀態或重複回補庫存。

---

## 2. 範圍界定（Goals / Non-Goals / Anti-Goals）
* **Goals（本次必達目標）**
  * [ ] 提供建立訂單 API（`POST /api/v1/orders`），含 Redis 業務指紋原子防重鎖（`SET NX EX`）、庫存原子扣減與訂單持久化。
  * [ ] 提供支付 Callback API（`POST /api/v1/orders/{orderNo}/payment-callback`），處理支付成功／失敗狀態轉換與庫存回補。
  * [ ] 補齊 `service/` 與 `domain/` 的核心商業邏輯與邊界條件單元測試。
* **Non-Goals（本次明確不做）**
  * 不支援單筆訂單包含多項商品（第一版採單筆訂單對應單一 `productId` + `quantity`）。
  * 不透過 `adapter` 呼叫任何外部第三方服務（庫存存於本地 DB，本次無外部 HTTP 呼叫）。
  * 不實作真實金流簽章驗證（HMAC / Webhook Signature），待後續串接真實金流時另案補強。
  * 不實作逾時未付款自動取消排程（TTL Job）。
* **Anti-Goals（即使技術上可行也不可發生的反目標）**
  * 不可發生庫存超賣（`available_stock < 0`）。
  * 不可在防重時間窗內對同一使用者的重複下單建立多筆訂單；Redis 異常時採 **Fail-Closed**（記錄 `log.error` 並拒絕下單，不可靜默放行）。
  * 不可因重複收到支付失敗 Callback 而多次回補庫存。
  * 不可違反 `AGENTS.md` 規範（禁止未核准套件、禁止 `RestTemplate`、禁止 `log.warn`、核准後不可擅自變更 API 契約）。

---

## 3. 方案評估與權衡（Approaches & Trade-offs）

| 方案 | 做法簡述 | 優點 | 缺點／風險 |
| :--- | :--- | :--- | :--- |
| **方案 A（採用）**：Redis 防重鎖（`SET NX EX`）+ `JpaRepository` + 原生 SQL 條件式原子更新 | 防重採用 Redis 原子鎖（Key：`order:dedup:{userId}:{productId}:{quantity}`，預設 TTL 5 秒；失敗釋放、成功待過期）；訂單 CRUD 用 `JpaRepository`；扣減與回補庫存用單條原生 SQL 原子更新。 | 前端零負擔（無需 `requestId`）、重複請求直接擋在 DB 前、併發不超賣且無長鎖等待，符合 `AGENTS.md` 效能考量用原生 SQL 的原則。 | 需核准引入 `spring-boot-starter-data-redis` 與設定 Redis；防重僅在 TTL 時間窗內有效。 |
| **方案 B**：前端 `requestId` + DB 唯一鍵 + 純 JPA 樂觀鎖（`@Version`） | 前端產生 `requestId` 存於 `orders` 唯一索引，並透過 JPA `@Version` 控管庫存。 | 不需 Redis、永久冪等、100% 純 JPA。 | 增加前端實作負擔；高併發下樂觀鎖容易頻繁衝突失敗。 |
| **方案 C**：純 `JpaRepository` + 悲觀鎖（`PESSIMISTIC_WRITE`） | 透過 `@Lock(LockModeType.PESSIMISTIC_WRITE)` 鎖住商品庫存列直到交易結束。 | 不超賣、無原生 SQL。 | 高併發易產生鎖等待與連線池佔用，未來多品項有死鎖風險。 |

* **採用理由**：方案 A 免去前端維護 `requestId` 的成本，透過 Redis 擋住短時間連點與重試，再以原生 SQL 原子更新確保庫存不超賣，兼顧實務易用性與併發效能。

---

## 4. 核心商業邏輯與邊界條件（Business Rules & Edge Cases）

### 4.1 狀態與錯誤碼定義（`enums/`）
* **`OrderStatusEnum`**：
  * `PENDING_PAYMENT`：訂單已建立並完成庫存預扣，等待支付結果。
  * `PAID`：支付成功（終態）。
  * `PAYMENT_FAILED`：支付失敗且已完成庫存回補（終態）。
* **`PaymentCallbackStatusEnum`**：
  * `SUCCESS`：支付成功。
  * `FAILED`：支付失敗。
* **`OrderErrorCodeEnum`**：
  * `INVALID_REQUEST`（HTTP 400）：參數缺失或數量不合法。
  * `PRODUCT_NOT_FOUND`（HTTP 404）：商品庫存資料不存在。
  * `ORDER_NOT_FOUND`（HTTP 404）：訂單不存在。
  * `DUPLICATE_ORDER_REQUEST`（HTTP 409）：短時間內重複送出相同下單請求。
  * `INSUFFICIENT_STOCK`（HTTP 409）：庫存不足。
  * `INVALID_ORDER_STATUS`（HTTP 409）：訂單非 `PENDING_PAYMENT` 狀態（例如重複 Callback）。
  * `DEDUP_SERVICE_UNAVAILABLE`（HTTP 503）：Redis 防重服務異常（Fail-Closed）。

### 4.2 建立訂單流程（`createOrder`，`@Transactional`）
1. **參數檢查**（優先使用 `org.springframework.util`）：
   * `ObjectUtils.isEmpty(request)`、`StringUtils.hasText(request.getUserId())`、`StringUtils.hasText(request.getProductId())`
   * `request.getQuantity() != null && request.getQuantity() > 0`
   * 若檢查失敗，記錄 `log.error` 並拋出 `OrderBusinessException(INVALID_REQUEST)`（不觸碰 Redis 或 DB）。
2. **Redis 業務指紋防重鎖**：
   * 組合 Key：`order:dedup:{userId}:{productId}:{quantity}`。
   * 透過 `OrderDedupLockService.tryAcquireLock(dedupKey)` 執行 `SET key "1" NX EX <ttlSeconds>`（預設 5 秒）。
   * 若 Redis 發生例外（連線失敗、逾時等）：記錄 `log.error`（含例外堆疊）並拋出 `OrderBusinessException(DEDUP_SERVICE_UNAVAILABLE)`（Fail-Closed）。
   * 若回傳 `false`（Key 已存在）：記錄 `log.error` 並拋出 `OrderBusinessException(DUPLICATE_ORDER_REQUEST)`（直接回傳錯誤訊息）。
3. **庫存原子扣減**：
   * 呼叫 `inventoryRepository.deductStock(productId, quantity)`。
   * 若影響筆數 `updatedRows == 0`：
     * 呼叫 `OrderDedupLockService.releaseLock(dedupKey)` 釋放防重鎖（避免使用者修正或補貨後在 TTL 內無法下單）。
     * 再查 `inventoryRepository.existsByProductId(productId)`：若為 `false` 則記錄 `log.error` 並拋出 `PRODUCT_NOT_FOUND`；若為 `true` 則記錄 `log.error` 並拋出 `INSUFFICIENT_STOCK`。
4. **建立與儲存訂單**：
   * 建立 `OrderEntity`（生成唯一 `orderNo`、記錄 `userId`、初始狀態 `OrderStatusEnum.PENDING_PAYMENT`）並呼叫 `orderRepository.save(entity)`。
   * 若持久化發生非預期例外，釋放防重鎖、記錄 `log.error` 並向上拋出讓 `@Transactional` 回滾庫存扣減。
5. **成功收尾**：
   * **不刪除 Redis 防重 Key**，讓它自然於 TTL（5 秒）後過期，以攔截連點與快速重試。
   * 以 `log.info` 記錄訂單建立成功（含 `orderNo`、`userId`、`productId`、`quantity`）。

### 4.3 支付 Callback 流程（`handlePaymentCallback`，`@Transactional`）
1. **參數檢查**：使用 `StringUtils.hasText(orderNo)` 與 `ObjectUtils.isEmpty(callbackRequest)` / `callbackRequest.getPaymentStatus()` 檢查，不合法則 `log.error` 並拋出 `INVALID_REQUEST`。
2. **查詢訂單**：呼叫 `orderRepository.findByOrderNo(orderNo)`；不存在則 `log.error` 並拋出 `ORDER_NOT_FOUND`。
3. **領域狀態轉換檢查**（由 `OrderDomain` 封裝規則）：
   * 只有 `PENDING_PAYMENT` 會執行狀態寫入（轉為 `PAID` 或 `PAYMENT_FAILED`）。
   * **相同結果重複 Callback（冪等重送）**：若訂單已為 `PAID` 且收到 `SUCCESS`，或已為 `PAYMENT_FAILED` 且收到 `FAILED`，以 `log.info` 記錄冪等略過並直接回傳 `200 OK`（**不修改 DB、絕不重複回補庫存**），避免金流平台因非 `2xx` 持續重送。
   * **矛盾結果 Callback（狀態衝突）**：若已為 `PAID` 卻收到 `FAILED`，或已為 `PAYMENT_FAILED` 卻收到 `SUCCESS`，以 `log.error` 記錄完整上下文供人工對帳並拋出 `OrderBusinessException(INVALID_ORDER_STATUS)`（HTTP `409`，不改狀態也不異動庫存）。
4. **更新狀態與庫存回補**：
   * `SUCCESS`：更新訂單狀態為 `PAID` 並儲存，`log.info` 記錄。
   * `FAILED`：更新訂單狀態為 `PAYMENT_FAILED` 並儲存，同時呼叫 `inventoryRepository.restoreStock(order.getProductId(), order.getQuantity())` 原子回補庫存，`log.info` 記錄。

### 4.4 日誌規範
* 一般業務節點（收單成功、Callback 狀態更新完成）統一使用 `log.info(...)`。
* 所有驗證失敗、重複送出、Redis 異常、庫存不足、狀態異常或資料庫例外統一使用 `log.error(...)`，**不使用 `log.warn(...)`**。

---

## 5. API 介面契約（API Contract）
> Spec 核准後即鎖定契約；開發期間不可擅自變更路徑、HTTP Method、欄位名稱或型別。

### 5.1 建立訂單
* **Endpoint**：`POST /api/v1/orders`
* **Request**：
  ```json
  {
    "userId": "USER-001",
    "productId": "PROD-001",
    "quantity": 2
  }
  ```
* **Response（201 Created）**：
  ```json
  {
    "orderNo": "ORD-20261223-xxxx",
    "userId": "USER-001",
    "productId": "PROD-001",
    "quantity": 2,
    "status": "PENDING_PAYMENT"
  }
  ```
* **錯誤回應情境**（統一格式 `{"code": "<OrderErrorCodeEnum>", "message": "<說明>"}`）：
  * `400 Bad Request`：`INVALID_REQUEST`（`userId` / `productId` 為空，或 `quantity <= 0`）
  * `404 Not Found`：`PRODUCT_NOT_FOUND`（查無商品庫存資料）
  * `409 Conflict`：`DUPLICATE_ORDER_REQUEST`（防重時間窗內重複送出相同下單請求）
  * `409 Conflict`：`INSUFFICIENT_STOCK`（庫存不足）
  * `503 Service Unavailable`：`DEDUP_SERVICE_UNAVAILABLE`（Redis 防重服務異常）

### 5.2 支付 Callback
* **Endpoint**：`POST /api/v1/orders/{orderNo}/payment-callback`
* **Request**：
  ```json
  {
    "paymentStatus": "SUCCESS"
  }
  ```
  > `paymentStatus` 允許值：`SUCCESS`、`FAILED`
* **Response（200 OK）**：
  ```json
  {
    "orderNo": "ORD-20261223-xxxx",
    "status": "PAID"
  }
  ```
* **錯誤回應情境**：
  * `400 Bad Request`：`INVALID_REQUEST`（`orderNo` 為空或 `paymentStatus` 不合法／為空）
  * `404 Not Found`：`ORDER_NOT_FOUND`（查無訂單）
  * `409 Conflict`：`INVALID_ORDER_STATUS`（訂單狀態與 Callback 結果矛盾，如已 `PAID` 卻收到 `FAILED`，拒絕異動並留存 `log.error` 供人工對帳；若為相同結果重複 Callback 則冪等回傳 `200 OK` 且不重複處理）

---

## 6. 資料模型與查詢策略（Entity & Repository）

### 6.1 資料表／Entity 設計（`entity/`）
* **`orders`（`OrderEntity`）**：
  * `id` (`BIGINT`, PK, Auto Increment)
  * `order_no` (`VARCHAR(64)`, `NOT NULL`, `UNIQUE`)
  * `user_id` (`VARCHAR(64)`, `NOT NULL`)
  * `product_id` (`VARCHAR(64)`, `NOT NULL`)
  * `quantity` (`INT`, `NOT NULL`)
  * `status` (`VARCHAR(32)`, `NOT NULL`) — 對應 `OrderStatusEnum`
  * `created_at` (`TIMESTAMP`, `NOT NULL`)
  * `updated_at` (`TIMESTAMP`, `NOT NULL`)
* **`inventory`（`InventoryEntity`）**：
  * `id` (`BIGINT`, PK, Auto Increment)
  * `product_id` (`VARCHAR(64)`, `NOT NULL`, `UNIQUE`)
  * `available_stock` (`INT`, `NOT NULL`)
  * `updated_at` (`TIMESTAMP`, `NOT NULL`)

### 6.2 查詢策略（`repository/`）
* **`OrderRepository extends JpaRepository<OrderEntity, Long>`**（純 `JpaRepository`）：
  * `Optional<OrderEntity> findByOrderNo(String orderNo)`
* **`InventoryRepository extends JpaRepository<InventoryEntity, Long>`**：
  * `boolean existsByProductId(String productId)`（純 `JpaRepository`）
  * `int deductStock(String productId, int quantity)`（**原生 SQL**）：
    ```sql
    UPDATE inventory
    SET available_stock = available_stock - :quantity,
        updated_at = CURRENT_TIMESTAMP
    WHERE product_id = :productId
      AND available_stock >= :quantity
    ```
    * **原生 SQL 理由**：將「檢查庫存是否足夠」與「扣減庫存」合併為單一原子操作，避免併發讀寫造成超賣與長鎖等待，效能與一致性均優於先查後存。
  * `int restoreStock(String productId, int quantity)`（**原生 SQL**）：
    ```sql
    UPDATE inventory
    SET available_stock = available_stock + :quantity,
        updated_at = CURRENT_TIMESTAMP
    WHERE product_id = :productId
    ```
    * **原生 SQL 理由**：支付失敗回補庫存採原子加回，避免併發下單同時覆蓋庫存數值。

---

## 7. 外部系統整合與環境設定（Adapter & Deploy Config）
* **外部系統整合**：無（本次庫存與訂單皆存於本地 DB，不需使用 `adapter`）。
* **環境設定（`deploy/{dev,stg,prod}/application-*.yml`）**：
  * 新增 Redis 連線設定：`spring.data.redis.host`、`spring.data.redis.port`
  * 新增防重鎖過期秒數：`order.dedup.ttl-seconds`（預設 `5`）

---

## 8. 預計異動檔案清單（File Plan — 核准閘門）
> 依 `AGENTS.md` 規範：核准本 Spec 即代表確認以下預計新增／修改清單與套件變更，進入實作階段後將照此執行。

| 動作（新增／修改） | 檔案路徑 | 理由與職責 |
| :--- | :--- | :--- |
| 修改 | `services/flow-service/pom.xml` | 加入已核准的 `spring-boot-starter-data-redis` 相依套件 |
| 修改 | `deploy/dev/application-dev.yml` | 補上 `dev` 環境 Redis 與 `order.dedup.ttl-seconds` 設定 |
| 修改 | `deploy/stg/application-stg.yml` | 補上 `stg` 環境 Redis 與 `order.dedup.ttl-seconds` 設定 |
| 修改 | `deploy/prod/application-prod.yml` | 補上 `prod` 環境 Redis 與 `order.dedup.ttl-seconds` 設定 |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderStatusEnum.java` | 定義訂單狀態（`PENDING_PAYMENT` / `PAID` / `PAYMENT_FAILED`） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/enums/PaymentCallbackStatusEnum.java` | 定義支付 Callback 狀態（`SUCCESS` / `FAILED`） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/enums/OrderErrorCodeEnum.java` | 定義訂單業務錯誤碼與對應 HTTP Status |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/domain/OrderBusinessException.java` | 訂單領域業務例外（夾帶 `OrderErrorCodeEnum`） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/domain/OrderDomain.java` | 封裝訂單狀態轉換規則與防重 Key 組合規則 |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/entity/OrderEntity.java` | `orders` 資料表 JPA Entity |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/entity/InventoryEntity.java` | `inventory` 資料表 JPA Entity |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/repository/OrderRepository.java` | 繼承 `JpaRepository`，提供 `findByOrderNo` |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/repository/InventoryRepository.java` | 繼承 `JpaRepository`，含原生 SQL `deductStock`、`restoreStock` |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/dto/CreateOrderRequest.java` | 建立訂單 Request DTO（`userId`、`productId`、`quantity`） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/dto/OrderResponse.java` | 建立訂單／Callback 回應 DTO |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/dto/PaymentCallbackRequest.java` | 支付 Callback Request DTO |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/dto/ErrorResponse.java` | 統一錯誤回應 DTO（`code`、`message`） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/service/OrderDedupLockService.java` | 封裝 Redis `SET NX EX` 防重鎖取得與釋放（異常時 `log.error` 並 Fail-Closed） |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/service/OrderService.java` | 建立訂單與支付 Callback 核心商業邏輯 |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderController.java` | 暴露 `POST /api/v1/orders` 與支付 Callback API |
| 新增 | `services/flow-service/src/main/java/com/aiflow/flow/controller/OrderExceptionHandler.java` | 統一攔截 `OrderBusinessException` 與參數例外，以 `log.error` 記錄並回傳 `ErrorResponse` |
| 新增 | `services/flow-service/src/test/java/com/aiflow/flow/domain/OrderDomainTest.java` | 訂單狀態轉換與防重 Key 規則單元測試 |
| 新增 | `services/flow-service/src/test/java/com/aiflow/flow/service/OrderServiceTest.java` | 建立訂單、Redis 防重、庫存不足與支付 Callback 核心商業邏輯單元測試 |

* **套件相依變更**：新增 `org.springframework.boot:spring-boot-starter-data-redis` 至 `services/flow-service/pom.xml`（供 Redis 防重鎖使用，待本 Spec 核准後加入）。

---

## 9. 核心商業邏輯測試案例（Business Logic Test Cases）
> 聚焦於 `service/` 與 `domain/` 的核心邏輯、狀態轉換與邊界條件；不寫無邏輯的 Getter/Setter 或單純 DTO 測試。

| 測試類別 | 測試案例（lowerCamelCase） | 測試情境與預期結果 |
| :--- | :--- | :--- |
| `OrderDomainTest` | `shouldBuildDedupKeyFromUserProductAndQuantity` | 正確產生 `order:dedup:{userId}:{productId}:{quantity}` |
| `OrderDomainTest` | `shouldTransitionToPaidWhenPendingAndPaymentSuccess` | `PENDING_PAYMENT` + `SUCCESS` → `PAID` |
| `OrderDomainTest` | `shouldTransitionToPaymentFailedWhenPendingAndPaymentFailed` | `PENDING_PAYMENT` + `FAILED` → `PAYMENT_FAILED` |
| `OrderDomainTest` | `shouldThrowWhenOrderAlreadyPaidOrFailed` | `PAID` 或 `PAYMENT_FAILED` 再次收到 Callback → 拋出 `INVALID_ORDER_STATUS` |
| `OrderServiceTest` | `shouldCreateOrderSuccessfullyAndKeepDedupLock` | 參數合法、Redis 搶鎖成功、扣庫存回傳 1 → 建立 `PENDING_PAYMENT` 訂單且**不釋放鎖** |
| `OrderServiceTest` | `shouldRejectWhenDuplicateRequestBlockedByRedis` | Redis 搶鎖回傳 `false` → 拋出 `DUPLICATE_ORDER_REQUEST`，不扣庫存也不建單 |
| `OrderServiceTest` | `shouldRejectWhenRedisUnavailable` | Redis 拋出例外 → 拋出 `DEDUP_SERVICE_UNAVAILABLE`（Fail-Closed），不扣庫存 |
| `OrderServiceTest` | `shouldRejectAndReleaseLockWhenStockInsufficient` | `deductStock` 回傳 0 且商品存在 → **釋放 Redis 鎖**並拋出 `INSUFFICIENT_STOCK` |
| `OrderServiceTest` | `shouldRejectAndReleaseLockWhenProductNotFound` | `deductStock` 回傳 0 且商品不存在 → **釋放 Redis 鎖**並拋出 `PRODUCT_NOT_FOUND` |
| `OrderServiceTest` | `shouldRejectWhenCreateOrderRequestInvalid` | `userId` / `productId` 空白或 `quantity <= 0` → 拋出 `INVALID_REQUEST`，不呼叫 Redis |
| `OrderServiceTest` | `shouldMarkOrderPaidWhenPaymentCallbackSuccess` | 訂單為 `PENDING_PAYMENT` 且收到 `SUCCESS` → 轉為 `PAID`，不回補庫存 |
| `OrderServiceTest` | `shouldMarkOrderFailedAndRestoreStockWhenPaymentCallbackFailed` | 訂單為 `PENDING_PAYMENT` 且收到 `FAILED` → 轉為 `PAYMENT_FAILED` 並呼叫 `restoreStock` |
| `OrderServiceTest` | `shouldRejectDuplicatePaymentCallbackWithoutRestoringStock` | 訂單已是 `PAID` 或 `PAYMENT_FAILED` → 拋出 `INVALID_ORDER_STATUS`，絕不呼叫 `restoreStock` |
| `OrderServiceTest` | `shouldRejectWhenCallbackOrderNotFound` | 查無 `orderNo` → 拋出 `ORDER_NOT_FOUND` |

---

## 10. 開發流程檢核表（Superpowers Flow）
- [x] **Step 1：Brainstorming** — 透過問答釐清需求與方案權衡（採納方案 A：Redis 防重鎖 + 原生 SQL 庫存原子更新）
- [x] **Step 2：Spec Approved** — 本文件審核通過（含 API 契約、檔案清單與 `spring-boot-starter-data-redis` 套件核准）
- [x] **Step 3：Writing Plans** — 拆解成小步驟實作計畫
- [x] **Step 4：TDD Implementation** — 依計畫實作並補齊核心商業邏輯測試
- [x] **Step 5：Verification** — 執行測試驗證全部通過，確認符合 `AGENTS.md` 所有規範
