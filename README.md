# ai-flow

基於 **Java 21 / Spring Boot（Maven Multi-Module）** 建置的微服務專案，結合 **Superpowers** 與 **`AGENTS.md`** 規範，提供從需求發想、規格撰寫、實作計畫、TDD 開發到交接紀錄的標準化 AI 協作開發流程。

> **專案定位說明**：本專案目前為 side project 練習用途，聚焦於本機 **`dev` 環境**（H2 記憶體資料庫 + 本機 Redis）驗證開發流程與微服務實作；`deploy/stg/` 與 `deploy/prod/` 目前僅為設定骨架，正式資料庫選型與部署方式預留待未來處理。

---

## 技術棧
* **語言與框架**：Java 21、Spring Boot 4.2.1、Maven Multi-Module、Lombok
* **資料與快取**：Spring Data JPA（預設 `JpaRepository`，效能／併發考量採原生 SQL）、H2 + `spring-boot-h2console`（`dev` 本機暫用）、Spring Data Redis
* **外部 API 呼叫**：JDK 內建 `java.net.http.HttpClient`（封裝於 `adapter` 模組，禁用 `RestTemplate`）
* **測試**：JUnit 6（聚焦 `service/` 與 `domain/` 核心商業邏輯單元測試）

---

## 前置環境需求（Prerequisites）

### 必要環境（編譯、測試與本機啟動）
* **JDK**：Java 21（建議 OpenJDK 21+）
* **建置工具**：Apache Maven 3.9+（多模組建置與執行 JUnit 6 測試）
* **快取服務**：Redis（`dev` 環境預設連線 `localhost:6379`；可透過 Homebrew、Docker 或官方原始碼啟動）
  * 提醒：若本機未啟動 Redis，呼叫建立訂單 API 會依 Fail-Closed 策略回傳 `503 DEDUP_SERVICE_UNAVAILABLE`。
* **版本控管**：Git（用於版控與階段 4 `git diff` 審查）

### IDE 設定（Lombok 支援）
* 本專案使用 Lombok（`@Slf4j`、`@RequiredArgsConstructor`、`@Getter`、`@Data`、`@Builder`），請確認 IDE 已啟用 Annotation Processing：
  * **IntelliJ IDEA**：*Settings → Build, Execution, Deployment → Compiler → Annotation Processors → Enable annotation processing*
  * **VS Code / Antigravity**：安裝 *Extension Pack for Java*（搭配 Lombok 支援）

### 本機實測與 AI 協作工具（選用）
* **`curl` 與 `openssl`**（macOS / Linux 內建）：Quick Start 範例用於計算支付 Callback 的 HMAC-SHA256 `X-Signature` 並發送測試請求。
* **Superpowers 插件**（Antigravity Marketplace：`Superpowers`）：若要使用 `docs/FLOW.md` 與 `.agents/skills/step1`～`step4` 四階段 AI 開發工作流，需先安裝此插件。

> 註：H2、`spring-boot-h2console`、Lombok、Spring Data Redis 等 Java 相依套件均由 Maven `pom.xml` 自動管理下載，無需手動安裝。

---

## 專案目錄結構

```text
ai-flow/
├── AGENTS.md                        # AI 與團隊開發規範（技術棧、Lombok、Log、禁止事項）
├── pom.xml                          # 父專案建置檔（統一控管版本與 Lombok 設定）
├── deploy/                          # 各環境設定檔（不於 adapter 內建立 Properties）
│   ├── dev/application-dev.yml      # 開發環境（目前主要使用：H2 + Redis + 防重 TTL + Callback 驗簽設定）
│   ├── stg/application-stg.yml      # 測試環境骨架（未來處理；啟用時需注入 REDIS_HOST / PAYMENT_CALLBACK_SECRET）
│   └── prod/application-prod.yml    # 正式環境骨架（未來處理；啟用時需注入 REDIS_HOST / PAYMENT_CALLBACK_SECRET）
├── adapter/                         # 通用外部 API 呼叫模組（java.net.http.HttpClient）
│   └── src/main/java/com/aiflow/adapter/
│       ├── enums/                   # ExternalDomainEnum
│       ├── core/                    # GenericHttpClient、ExternalDomainComponent、DomainClientRegistry
│       └── domain/                  # 各外部 Domain 對應的 @Component 與專屬 DTO
├── services/
│   └── flow-service/                # 核心微服務（目前含建立訂單與支付 Callback）
│       └── src/main/java/com/aiflow/flow/
│           ├── controller/          # REST API 入口
│           ├── dto/                 # Request / Response DTO（@Data + @Builder）
│           ├── enums/               # 狀態與錯誤碼列舉（含欄位者使用 @Getter + @RequiredArgsConstructor）
│           ├── service/             # 核心商業邏輯與 Redis 防重鎖
│           ├── domain/              # 純領域規則（防重 Key、訂單狀態機）
│           ├── entity/              # JPA Entity（@Getter + @Builder，不使用 @Data）
│           ├── repository/          # JpaRepository 與原生 SQL 原子庫存更新
│           ├── exception/           # 自訂業務例外與全域例外處理（@RestControllerAdvice）
│           └── config/              # 服務專屬設定
├── docs/                            # 開發流程、規格、實作計畫與交接紀錄
│   ├── FLOW.md                      # 4 階段 AI 開發流程與操作指南
│   ├── spec-template.md             # 設計規格書範本
│   ├── superpowers/
│   │   ├── specs/                   # 設計規格書（Brainstorming 產出）
│   │   └── plans/                   # 實作計畫（Writing Plans 產出）
│   └── handoffs/                    # 交接紀錄與 AI 犯錯清單
└── .agents/skills/                  # 專案專屬 4 階段開發 Skills
    ├── step1-new-feature-spec/
    ├── step2-writing-plans/
    ├── step3-tdd-implement/
    └── step4-handoff/
```

---

## 本機建置、測試與啟動

### 1. 執行全專案單元測試
```bash
mvn test
# 若相依套件皆已快取，可使用離線模式加速：
mvn -o test
```
涵蓋 `adapter` 與 `flow-service` 的核心商業邏輯、領域狀態機與支付 Callback 安全驗簽單元測試。

### 2. 5 分鐘跑通 Quick Start（`dev` 環境）
> 本專案目前僅針對 `dev` 環境提供完整啟動流程（`stg` / `prod` 預留待未來處理）。

1. **取得程式碼**：
   ```bash
   git clone https://github.com/lynn8301/ai-flow.git
   cd ai-flow
   ```
2. **啟動本機 Redis**（確保 `localhost:6379` 可連線，例如 `redis-server --bind 127.0.0.1 --port 6379`）。
3. **啟動 `flow-service`**（預設 `SPRING_PROFILES_ACTIVE=dev`）：
   * **IDE 啟動**：直接執行 `services/flow-service/src/main/java/com/aiflow/flow/FlowServiceApplication.java`。
   * **終端機啟動**：
     ```bash
     mvn install -DskipTests
     mvn spring-boot:run -pl services/flow-service
     ```
4. **於 H2 Console 寫入一筆測試庫存**：
   * 瀏覽器開啟 `http://localhost:8080/h2-console`（JDBC URL：`jdbc:h2:mem:aiflow`，User Name：`sa`，密碼留空）。
   * 執行以下 SQL 建立測試商品 `PROD-001`（庫存 5）：
     ```sql
     INSERT INTO inventory (product_id, available_stock, updated_at)
     VALUES ('PROD-001', 5, CURRENT_TIMESTAMP);
     ```
   * **提醒**：H2 為記憶體資料庫，每次重啟 `flow-service` 後資料都會清空，需重新執行上述 `INSERT` SQL。
5. **使用 `curl` 實測建立訂單與支付 Callback**：
   ```bash
   # (1) 建立訂單（成功回傳 201 Created；5 秒內重送同一指令將回傳 409 DUPLICATE_ORDER_REQUEST）
   curl -i -X POST http://localhost:8080/api/v1/orders \
     -H "Content-Type: application/json" \
     -d '{"userId":"USER-001","productId":"PROD-001","quantity":2}'

   # (2) 測試庫存不足（庫存剩 3，買 4 會回傳 409 INSUFFICIENT_STOCK）
   curl -i -X POST http://localhost:8080/api/v1/orders \
     -H "Content-Type: application/json" \
     -d '{"userId":"USER-002","productId":"PROD-001","quantity":4}'

   # (3) 模擬支付 Callback（須帶 X-Timestamp 與 HMAC-SHA256 X-Signature；將 <ORDER_NO> 換成步驟 1 回傳的 orderNo）
   ORDER_NO="<ORDER_NO>"
   BODY='{"paymentStatus":"SUCCESS"}'
   TS=$(date +%s)
   SIG=$(printf '%s.%s.%s' "$TS" "$ORDER_NO" "$BODY" | openssl dgst -sha256 -hmac "dev-callback-secret-change-me" | awk '{print $NF}')
   curl -i -X POST "http://localhost:8080/api/v1/orders/${ORDER_NO}/payment-callback" \
     -H "Content-Type: application/json" \
     -H "X-Timestamp: ${TS}" \
     -H "X-Signature: ${SIG}" \
     -d "$BODY"
   ```

---

## 已實作 API 速查（`flow-service`）

### 1. 建立訂單
* `POST /api/v1/orders`（成功回傳 `201 Created`）
* 內建 Redis 業務指紋防重鎖（Key：`order:dedup:{userId}:{productId}:{quantity}`，預設 TTL 5 秒）與原生 SQL 庫存原子扣減。

**Request**
```json
{
  "userId": "USER-001",
  "productId": "PROD-001",
  "quantity": 2
}
```

**Response (`201 Created`)**
```json
{
  "orderNo": "ORD-20261226-XXXXXXXX",
  "userId": "USER-001",
  "productId": "PROD-001",
  "quantity": 2,
  "status": "PENDING_PAYMENT"
}
```

### 2. 支付結果 Callback
* `POST /api/v1/orders/{orderNo}/payment-callback`（成功回傳 `200 OK`）
* **必要安全 Header**：
  * `X-Timestamp`：Unix Epoch 秒數（容許時間誤差預設 ±300 秒，防重放攻擊）
  * `X-Signature`：`HMAC-SHA256(secret, "<X-Timestamp>.<orderNo>.<rawBody>")` 小寫 Hex 字串（`dev` 預設測試密鑰見 `deploy/dev/application-dev.yml`；`stg`/`prod` 透過環境變數 `PAYMENT_CALLBACK_SECRET` 注入，未設定時服務啟動即 Fail-Fast 失敗）
* `SUCCESS` 轉為 `PAID`；`FAILED` 轉為 `PAYMENT_FAILED` 並原子回補庫存；**相同結果重複 Callback 採冪等回傳 `200 OK`（不寫 DB、不重複回補庫存，避免金流平台持續重送）**；**結果矛盾（如已 `PAID` 卻收到 `FAILED`）不改狀態並回傳 `409 INVALID_ORDER_STATUS`（留存 `log.error` 供人工對帳）**；驗簽失敗或過期回傳 `401 INVALID_CALLBACK_SIGNATURE`。

**Request**
```json
{
  "paymentStatus": "SUCCESS"
}
```

**Response (`200 OK`)**
```json
{
  "orderNo": "ORD-20261226-XXXXXXXX",
  "status": "PAID"
}
```

### 3. 統一錯誤回應格式與錯誤碼對照
所有業務與驗證錯誤皆回傳 `{"code": "<OrderErrorCodeEnum>", "message": "<說明>"}`：

| HTTP Status | `code` | 觸發情境 |
| :---: | :--- | :--- |
| `400` | `INVALID_REQUEST` | 參數空白、`quantity <= 0`、JSON 格式或 Enum 值不合法 |
| `401` | `INVALID_CALLBACK_SIGNATURE` | 缺少 `X-Timestamp` / `X-Signature`、時間戳超過 ±300 秒、簽章不符，或環境未設定 `PAYMENT_CALLBACK_SECRET`（Fail-Closed） |
| `404` | `PRODUCT_NOT_FOUND` | 查無該商品的庫存紀錄 |
| `404` | `ORDER_NOT_FOUND` | 查無該 `orderNo` 訂單 |
| `409` | `DUPLICATE_ORDER_REQUEST` | 防重時間窗（預設 5 秒）內重複送出相同下單請求 |
| `409` | `INSUFFICIENT_STOCK` | 商品庫存不足 |
| `409` | `INVALID_ORDER_STATUS` | 訂單狀態與 Callback 結果矛盾（如已 `PAID` 又收到 `FAILED`）；不改狀態並以 `log.error` 記錄供人工對帳 |
| `500` | `INTERNAL_ERROR` | 未預期的系統內部錯誤 |
| `503` | `DEDUP_SERVICE_UNAVAILABLE` | Redis 防重服務異常（Fail-Closed 拒絕下單） |

---

## 安全與交易設計重點
* **使用者身分驗證（尚未實作）**：目前 `POST /api/v1/orders` 直接由 Request Body 接收 `userId`，尚未加上使用者認證與授權機制（例如 JWT / OAuth2 / API Gateway 統一驗權）；正式對外開放前須補齊身分驗證，並改由已驗證的身分上下文取得 `userId`，不可信任用戶端自行傳入。
* **支付 Callback 驗簽防重放**：於 `OrderController` 接收原始 `rawBody` 後，先交由 `PaymentCallbackVerifier` 驗證 `X-Timestamp`（±300 秒）與 `HMAC-SHA256`（`MessageDigest.isEqual` 常數時間比對），通過後才反序列化進入業務層；`stg` / `prod` 未注入 `PAYMENT_CALLBACK_SECRET` 時服務啟動即失敗（Fail-Fast），避免線上靜默全回 `401`。
* **Redis 鎖與 DB 交易邊界分離**：`OrderService.createOrder` 先在 DB 交易外取得 Redis 防重鎖，再以 `TransactionOperations` 僅包覆最小範圍的 DB 寫入（原生 SQL 原子扣庫存 + 儲存訂單）；若業務驗證失敗或 DB Commit 拋出例外，外層統一釋放 Redis 鎖，避免 DB 連線被 Redis I/O 拖長佔用。
* **JPA 快取同步**：`InventoryRepository` 的原生 SQL 庫存扣減與回補均啟用 `@Modifying(clearAutomatically = true, flushAutomatically = true)`，避免同交易內讀到過期的一級快取庫存。
* **日誌分級與告警備註（刻意設計）**：依 [AGENTS.md](./AGENTS.md) 規範，本專案刻意僅採 `log.info` 與 `log.error`（不使用 `log.warn`），因此庫存不足、重複下單、驗簽失敗等可預期業務拒絕亦會以 `log.error` 記錄以便追蹤。正式環境串接監控告警時，除針對 `INTERNAL_ERROR` / `5xx` 告警外，**亦須對 `409 INVALID_ORDER_STATUS`（付款結果矛盾）單獨設定告警通知人工對帳**，並排除一般業務拒絕以避免誤告警。
* **目前已知限制與刻意取捨（`dev` / Side Project 練習階段）**：
  * **未付款逾時自動關單尚未實作**：若訂單建立後未付款或未收到 Callback，已扣減之庫存不會自動釋放（未來規劃透過 MQ TTL + DLX 機制補齊）。
  * **支付 Callback 尚未核對金額**：目前 Callback 僅驗證簽章與支付狀態，尚未包含金額欄位與實付金額核對。
  * **Redis 5 秒防重鎖為防連點（Debounce）取捨**：防重鎖預設 TTL 5 秒，僅防止短時間內重複點擊（同使用者同商品同數量 5 秒內重送會被擋，超過 5 秒重試則會放行），非永久冪等 Key。
  * **付款結果矛盾回應碼**：目前統一回傳 `409 INVALID_ORDER_STATUS`；未來若對接特定金流平台，須依該平台重試策略調整回應碼。
  * **`stg` / `prod` 環境預留**：目前僅維護 `dev` 環境設定與本機驗證流程，`stg` / `prod` 的資料庫選型、連線池與部署方式待未來有需求時再補齊。

---

## AI 協作開發流程

本專案所有變更須遵守 [AGENTS.md](./AGENTS.md)，完整步驟與說明詳見 [docs/FLOW.md](./docs/FLOW.md)。開發新功能時可直接使用四個專案 Skill 依序推進：

1. **階段 1（Brainstorming 與 Spec 核准）**：輸入 `我想開發一個新功能：<簡述想法>` 或 `/step1-new-feature-spec`
2. **階段 2（Writing Plans 產出計畫）**：輸入 `/step2-writing-plans`（或 `執行 step2`）
3. **階段 3（TDD 實作與測試）**：輸入 `/step3-tdd-implement`（或 `執行 step3`）
4. **階段 4（最終驗收與收尾交接）**：先對照 Spec 與 `AGENTS.md` 審查目前分支相對於 `main` 的所有變更（含已 commit、未 commit 與未追蹤新檔）並執行 `mvn test` 驗收，確認通過後輸入 `/step4-handoff`（或 `幫我整理 handoff`）產出交接與 AI 犯錯清單
