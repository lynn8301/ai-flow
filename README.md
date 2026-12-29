# ai-flow

基於 **Java 21 / Spring Boot（Maven Multi-Module）** 建置的微服務專案，結合 **Superpowers** 與 **`AGENTS.md`** 規範，提供從需求發想、規格撰寫、實作計畫、TDD 開發到交接紀錄的標準化 AI 協作開發流程。

---

## 技術棧
* **語言與框架**：Java 21、Spring Boot 4.2.1、Maven Multi-Module、Lombok
* **資料與快取**：Spring Data JPA（預設 `JpaRepository`，效能／併發考量採原生 SQL）、H2（`dev` 本機暫用）、Spring Data Redis
* **外部 API 呼叫**：JDK 內建 `java.net.http.HttpClient`（封裝於 `adapter` 模組，禁用 `RestTemplate`）
* **測試**：JUnit 5（聚焦 `service/` 與 `domain/` 核心商業邏輯單元測試）

---

## 前置環境需求（Prerequisites）
* **JDK**：Java 21（建議 OpenJDK 21+）
* **建置工具**：Apache Maven 3.9+
* **快取服務**：Redis（`dev` 環境預設連線 `localhost:6379`）
  * 提醒：若本機未啟動 Redis，呼叫建立訂單 API 會依 Fail-Closed 策略回傳 `503 DEDUP_SERVICE_UNAVAILABLE`。

---

## 專案目錄結構

```text
ai-flow/
├── AGENTS.md                        # AI 與團隊開發規範（技術棧、Lombok、Log、禁止事項）
├── pom.xml                          # 父專案建置檔（統一控管版本與 Lombok 設定）
├── deploy/                          # 各環境設定檔（不於 adapter 內建立 Properties）
│   ├── dev/application-dev.yml      # 開發環境（H2 + Redis + 防重 TTL）
│   ├── stg/application-stg.yml      # 測試環境
│   └── prod/application-prod.yml    # 正式環境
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
目前涵蓋 `adapter`（6 項）與 `flow-service`（17 項），共 23 項核心商業邏輯單元測試。

### 2. 5 分鐘跑通 Quick Start（`dev` 環境）

1. **啟動本機 Redis**（確保 `localhost:6379` 可連線，例如 `redis-server --bind 127.0.0.1 --port 6379`）。
2. **啟動 `flow-service`**（預設 `SPRING_PROFILES_ACTIVE=dev`）：
   * **IDE 啟動**：直接執行 `services/flow-service/src/main/java/com/aiflow/flow/FlowServiceApplication.java`。
   * **終端機啟動**：
     ```bash
     mvn install -DskipTests
     mvn spring-boot:run -pl services/flow-service
     ```
3. **於 H2 Console 寫入一筆測試庫存**：
   * 瀏覽器開啟 `http://localhost:8080/h2-console`（JDBC URL：`jdbc:h2:mem:aiflow`，User Name：`sa`，密碼留空）。
   * 執行以下 SQL 建立測試商品 `PROD-001`（庫存 5）：
     ```sql
     INSERT INTO inventory (product_id, available_stock, updated_at)
     VALUES ('PROD-001', 5, CURRENT_TIMESTAMP);
     ```
4. **使用 `curl` 實測建立訂單與支付 Callback**：
   ```bash
   # (1) 建立訂單（成功回傳 201 Created；5 秒內重送同一指令將回傳 409 DUPLICATE_ORDER_REQUEST）
   curl -i -X POST http://localhost:8080/api/v1/orders \
     -H "Content-Type: application/json" \
     -d '{"userId":"USER-001","productId":"PROD-001","quantity":2}'

   # (2) 測試庫存不足（庫存剩 3，買 4 會回傳 409 INSUFFICIENT_STOCK）
   curl -i -X POST http://localhost:8080/api/v1/orders \
     -H "Content-Type: application/json" \
     -d '{"userId":"USER-002","productId":"PROD-001","quantity":4}'

   # (3) 模擬支付 Callback（將 <ORDER_NO> 換成步驟 1 回傳的 orderNo；paymentStatus 可填 SUCCESS 或 FAILED）
   curl -i -X POST http://localhost:8080/api/v1/orders/<ORDER_NO>/payment-callback \
     -H "Content-Type: application/json" \
     -d '{"paymentStatus":"SUCCESS"}'
   ```

---

## 已實作 API 速查（`flow-service`）

### 1. 建立訂單
* `POST /api/v1/orders`（成功回傳 `201 Created`）
* 內建 Redis 業務指紋防重鎖（Key：`order:dedup:{userId}:{productId}:{quantity}`，預設 TTL 5 秒）與原生 SQL 庫存原子扣減。

```json
// Request
{
  "userId": "USER-001",
  "productId": "PROD-001",
  "quantity": 2
}

// Response (201 Created)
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
* `SUCCESS` 轉為 `PAID`；`FAILED` 轉為 `PAYMENT_FAILED` 並原子回補庫存；重複 Callback 拒絕回傳 `409 INVALID_ORDER_STATUS` 且不重複回補。

```json
// Request
{
  "paymentStatus": "SUCCESS"
}

// Response (200 OK)
{
  "orderNo": "ORD-20261226-XXXXXXXX",
  "status": "PAID"
}
```

---

## AI 協作開發流程

本專案所有變更須遵守 [AGENTS.md](./AGENTS.md)，完整步驟與說明詳見 [docs/FLOW.md](./docs/FLOW.md)。開發新功能時可直接使用四個專案 Skill 依序推進：

1. **階段 1（需求釐清與產出 Spec）**：輸入 `我想開發一個新功能：<簡述想法>` 或 `/step1-new-feature-spec`
2. **階段 2（核准 Spec 並產出計畫）**：輸入 `/step2-writing-plans`（或 `執行 step2`）
3. **階段 3（依計畫 TDD 實作與驗證）**：輸入 `/step3-tdd-implement`（或 `執行 step3`）
4. **階段 4（收尾交接與 AI 犯錯清單）**：輸入 `/step4-handoff`（或 `幫我整理 handoff`）
