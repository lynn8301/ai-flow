# Create Order Feature Handoff

## 1. 基本資訊
* **日期**：`2026-12-25`
* **目標服務**：`services/flow-service`（連動環境設定 `deploy/{dev,stg,prod}`）
* **對應 Spec**：`docs/superpowers/specs/2026-12-23-create-order-design.md`（狀態：`Approved`，檢核表 5/5 完成）
* **對應 Plan**：`docs/superpowers/plans/2026-12-24-create-order.md`（5/5 Task 完成）
* **目前狀態**：**已完成核心功能與單元測試（待初始化 Git 與本機端對端 API 驗證）**
* **Git 狀態**：目前專案根目錄尚未初始化 `.git`（未建立 Commit）

---

## 2. 已完成項目
* **專案開發流程與規範體系**：
  * 完善 `AGENTS.md`（Java 21 / Spring Boot / Maven Multi-Module / Lombok / Repository / Log / Adapter / Superpowers Flow / 禁止事項）。
  * 建立 `docs/spec-template.md`、`docs/FLOW.md` 與專案 Skills：`step1-new-feature-spec`、`step4-handoff`。
* **通用外部呼叫模組（`adapter`）**：
  * 建立基於 `java.net.http.HttpClient` 的 `GenericHttpClient`、`ExternalDomainComponent`、`DomainClientRegistry`、`ExternalDomainEnum` 及 6 項單元測試（不建 `Properties`，環境設定統一收於 `deploy/`）。
* **建立訂單與支付 Callback 功能（`services/flow-service`）**：
  * **防重複送出**：改用 Redis 業務指紋原子鎖（`OrderDedupLockService`，Key：`order:dedup:{userId}:{productId}:{quantity}`，預設 TTL 5 秒；建單成功保留鎖、失敗釋放鎖；Redis 異常 Fail-Closed 回 `503`）。
  * **庫存管理**：`InventoryRepository` 採原生 SQL 原子 `deductStock` / `restoreStock` 防止併發超賣；`OrderRepository` 採純 `JpaRepository`。
  * **狀態機與領域規則**：`OrderDomain` 封裝防重 Key 規則與 `PENDING_PAYMENT` → `PAID` / `PAYMENT_FAILED` 狀態轉換，重複 Callback 拒絕且不重複回補庫存。
  * **API 與例外處理**：`OrderController`（`POST /api/v1/orders`、`POST /api/v1/orders/{orderNo}/payment-callback`）與獨立於 `exception/` 的 `OrderBusinessException`、`OrderExceptionHandler`。
  * **本機 H2 啟動設定**：已核准於 `services/flow-service/pom.xml` 加入 `com.h2database:h2`，並於 `deploy/dev/application-dev.yml` 補上 H2 記憶體資料庫與 `/h2-console` 設定。
  * **Lombok 風格統一**：Bean 用 `@RequiredArgsConstructor` + `@Slf4j`；含欄位 Enum 用 `@Getter` + `@RequiredArgsConstructor`；DTO 用 `class` + `@Data` + `@Builder`（僅繼承時用 `@SuperBuilder`）；Entity 用 `@Getter` + `@Builder` + `@NoArgsConstructor(access = PROTECTED)` + `@AllArgsConstructor(access = PRIVATE)`。

---

## 3. 驗證與測試結果
* **測試指令**：`mvn -o test`
* **執行結果**：`BUILD SUCCESS`（總耗時 6.75 秒，**23 / 23 全數通過**）
  * `adapter`（6 / 6）：`GenericHttpClientTest`（3）、`DomainClientRegistryTest`（3）
  * `flow-service`（17 / 17）：`OrderServiceTest`（11）、`OrderDomainTest`（6）
* **`AGENTS.md` 合規掃描**：
  * 掃描 `adapter/src` 與 `services/flow-service/src`：**CLEAN**（零 `LoggerFactory`、零 `RestTemplate`、零 `log.warn`）。
  * 新增相依套件皆經明確核准：`org.projectlombok:lombok`、`spring-boot-starter-data-redis`、`com.h2database:h2`。

---

## 4. AI 犯錯與修正清單（Lessons Learned）

| # | 問題與犯錯內容 | 修正方式 | 是否已固化進 `AGENTS.md` |
| :-: | :--- | :--- | :---: |
| 1 | **JDK 21 Mockito self-attach 失敗**：初版 `GenericHttpClientTest` 用 Mockito mock `java.net.http.HttpClient`，在 JDK 21 環境下觸發 `ByteBuddyAgent` 錯誤 | 改以純 Java Stub 與 `java.lang.reflect.Proxy` 撰寫單元測試，零警告且可離線執行 | 建議可評估補充 |
| 2 | **Lombok 與 DTO / Entity 風格未一次到位**：初版手寫 `LoggerFactory`、手寫建構子，DTO 先用 `record` 與 `@SuperBuilder`，Entity 未加 `@Builder` 且保留手寫建構子 | 全面統一為 `@Slf4j`、`@RequiredArgsConstructor`、DTO 預設 `@Data` + `@Builder`、Entity `@Getter` + `@Builder` + 私有全參建構子 | ✅ 已寫入 |
| 3 | **例外類別分層散落**：初版將 `OrderBusinessException` 放 `domain/`、`OrderExceptionHandler` 放 `controller/` | 獨立建立 `exception/` 資料夾統一收斂 | ✅ 已寫入 |
| 4 | **過度防禦性程式碼**：初版 `OrderBusinessException` 在內部例外建構子重複寫了三元空值判斷與 `Assert.notNull` | 移除冗餘檢查並加上 `@Getter` 精簡程式碼 | 建議留意即可 |
| 5 | **多模組 Maven 單跑子模組缺相依**：未 `mvn install` 前單跑 `-pl services/flow-service` 找不到 `adapter` | 改從根目錄跑 `mvn -o test`，或搭配 `-am -Dsurefire.failIfNoSpecifiedTests=false` | 記錄於本交接檔 |
| 6 | **`application.yml` 的 `spring.config.import` 變數解析風險**：初版使用 `${spring.profiles.active}` 容易在 Spring Boot 3 import 階段抓不到同檔變數導致略過 `deploy/dev/application-dev.yml` | 改為 `${SPRING_PROFILES_ACTIVE:dev}` 確保穩定載入外部環境設定檔 | 記錄於本交接檔 |
| 7 | **初版 Spec 未涵蓋本機啟動用 DB Driver**：導致單元測試全通但無法直接啟動 `FlowServiceApplication` | 取得核准後補上 `com.h2database:h2` 與 `deploy/dev/application-dev.yml` 設定 | 記錄於本交接檔 |

---

## 5. 未完成項目與下一步（Next Steps）
1. **初始化 Git 並建立基準 Commit**：執行 `git init` 並提交目前這版程式碼與文件，讓後續開發能使用 `git diff` 進行階段 4 審查與未來雙 AI 交接。
2. **本機實際啟動與端對端驗證**：
   * 啟動本機 Redis（`localhost:6379`）與 `FlowServiceApplication`。
   * 透過 `http://localhost:8080/h2-console` 在 `inventory` 表塞入一筆測試庫存，實測 `POST /api/v1/orders`（正常建單、5 秒內重複送出 `409`、庫存不足 `409`）與 `POST /api/v1/orders/{orderNo}/payment-callback`（`SUCCESS` / `FAILED` 回補庫存 / 重複 Callback `409`）。
3. **後續資料庫切換**：準備對接正式環境前，依核准流程將 H2 換為目標資料庫驅動（MySQL / PostgreSQL）並補上 `deploy/{stg,prod}` 的 `spring.datasource` 設定。
4. **開發下一個功能**：開啟新對話後直接說「我想開發一個新功能：...」即可自動觸發 `step1-new-feature-spec`。
