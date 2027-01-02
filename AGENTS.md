# AGENTS.md

本文件定義 `ai-flow` 專案的開發規範與 AI 協作準則。所有程式碼修改與新增皆須遵守以下規則。

## 1. 技術棧與架構
* **語言與框架**：Java 21 / Spring Boot 4.2.1（Maven Multi-Module、Jackson 3：`tools.jackson.*`、JUnit 6）+ Lombok
* **相依注入與 Lombok 慣例**：
  * Spring Bean 的建構子注入優先使用 Lombok 的 **`@RequiredArgsConstructor`** 搭配 `private final` 欄位（除非建構子含自訂初始化邏輯或多載建構子）。
  * 含欄位的 Enum 統一使用 Lombok 的 **`@Getter`** 與 **`@RequiredArgsConstructor`**，不手動撰寫建構子與 Getter。
  * DTO 統一使用一般 `class` 搭配 Lombok（**`@Data`**、**`@Builder`**、**`@NoArgsConstructor`**、**`@AllArgsConstructor`**），不使用 `record`。**預設統一使用 `@Builder`** 以維持簡潔與可讀性；僅在確實有 DTO 繼承需求時，才針對該組父子類改用 `@SuperBuilder`。
  * JPA Entity 統一使用 Lombok 的 **`@Getter`**、**`@Builder`**、**`@NoArgsConstructor(access = AccessLevel.PROTECTED)`** 與 **`@AllArgsConstructor(access = AccessLevel.PRIVATE)`**（不手寫建構子，且**不使用 `@Data`** 以避免 `equals`/`hashCode`、`toString` 遞迴與非預期 Setter 問題）；狀態異動以具語意的方法封裝（如 `updateStatus(...)`）。
* **系統架構**：微服務架構（Microservice Architecture）
* **職責分層**：遵循標準分層設計（包含 Controller / Service / Domain / Entity / Repository / Enums / Exception 等），各服務維持高內聚、低耦合，避免跨服務直接存取資料庫。
* **環境設定管理**：不同環境的設定檔集中放置於根目錄 `deploy/`（依 `dev` / `stg` / `prod` 分資料夾），**不在 `adapter` 模組內建立 `Properties` 類別**。
* **專案目錄結構**：
  ```text
  ai-flow/
  ├── AGENTS.md                        # 開發規範
  ├── README.md                        # 專案說明與 Quick Start
  ├── pom.xml                          # 父專案建置檔（統一控管套件版本）
  ├── .agents/skills/                  # 專案專屬 4 階段開發 Skills（step1 ~ step4）
  ├── docs/                            # 規格與開發文件
  │   ├── FLOW.md                      # AI 開發流程與各階段 Prompt 範本
  │   ├── spec-template.md             # Spec 範本
  │   ├── superpowers/
  │   │   ├── specs/                   # 設計規格書（Brainstorming 產出）
  │   │   └── plans/                   # 實作計畫（Writing Plans 產出）
  │   └── handoffs/                    # 交接紀錄與 AI 犯錯清單
  ├── deploy/                          # 環境設定檔（dev / stg / prod）
  │   ├── dev/
  │   ├── stg/
  │   └── prod/
  ├── adapter/                         # 通用外部 API 呼叫模組（java.net.http.HttpClient）
  │   └── src/main/java/com/aiflow/adapter/
  │       ├── enums/                   # 外部 Domain 列舉
  │       ├── core/                    # GenericHttpClient、ExternalDomainComponent、Registry
  │       └── domain/                  # 各外部 Domain 對應的 @Component 與專屬 DTO
  └── services/                        # 各微服務獨立模組
      └── <service-name>/
          └── src/
              ├── main/java/com/aiflow/<service>/
              │   ├── controller/
              │   ├── dto/
              │   ├── enums/
              │   ├── service/
              │   ├── domain/
              │   ├── entity/
              │   ├── repository/
              │   ├── exception/       # 自訂業務例外與全域例外處理（@RestControllerAdvice）
              │   └── config/
              └── test/java/com/aiflow/<service>/
                  ├── service/         # 核心商業邏輯單元測試
                  └── domain/          # 領域邏輯與邊界條件測試
  ```

## 2. 資料存取（Repository）規範
* **預設使用 `JpaRepository`**：Repository 層統一繼承 Spring Data JPA 的 `JpaRepository`。
* **查詢策略與效能權衡**：實作資料查詢時，**優先評估是否能透過 `JpaRepository` 既有方法或查詢機制達成**；若有明顯效能考量、併發控制（如庫存原子扣減／條件更新）或複雜查詢需求，再改用**原生 SQL（Native SQL）**處理。
* **原生 SQL 異動快取同步**：使用原生 SQL 執行 `UPDATE` / `DELETE` 異動時，須搭配 **`@Modifying(clearAutomatically = true, flushAutomatically = true)`**，避免同交易內讀到過期的 JPA 一級快取。

## 3. 命名規範
* **Method 命名**：所有方法名稱必須採用**小駝峰式命名（lowerCamelCase）**，例如：`getUserById`、`validateOrderRequest`、`calculateTotalAmount`。
* 方法名稱應清楚表達行為意圖，避免無意義縮寫。

## 4. 規則驗證與工具使用
* 進行空值檢查、字串檢查、集合檢查與前置條件斷言時，**優先使用 `org.springframework.util` 套件內的工具類**，例如：
  * `StringUtils`（如 `StringUtils.hasText(...)`）
  * `CollectionUtils`（如 `CollectionUtils.isEmpty(...)`）
  * `ObjectUtils`（如 `ObjectUtils.isEmpty(...)`）
  * `Assert`（如 `Assert.notNull(...)`、`Assert.isTrue(...)`）
* 避免重複造輪子或引入其他第三方工具類來做相同的基礎檢查。

## 5. 日誌（Log）規範
* **宣告方式**：統一使用 Lombok 的 **`@Slf4j`** 注入 `log` 物件，不手動撰寫 `LoggerFactory.getLogger(...)`。
* **錯誤處理**：遇到錯誤或例外狀況時，統一使用 `log.error(...)` 記錄（包含必要的錯誤上下文與例外堆疊），**不使用 `log.warn(...)`**。
  * **設計備註（刻意選擇）**：本專案刻意將「可預期之業務拒絕（如庫存不足、重複下單、驗簽失敗）」與「系統異常」統一以 `log.error(...)` 輸出，以維持單純的兩級制（`info` / `error`）並確保所有失敗路徑皆具可追蹤性。正式環境建置監控告警時，應搭配錯誤碼（`OrderErrorCodeEnum`）或 HTTP `5xx` / `INTERNAL_ERROR` 條件過濾，避免單純以 `ERROR` log 等級觸發誤告警；**惟「付款結果矛盾（`409 INVALID_ORDER_STATUS`）」需人工對帳，應單獨設定告警通知**。
* **一般訊息**：其餘一般流程或狀態訊息目前統一暫定使用 `log.info(...)` 記錄。

## 6. 外部 API 呼叫規範
* **HTTP 用戶端實作**：微服務呼叫外部 API 時，統一使用 JDK 內建的 `java.net.http.HttpClient`，**禁止使用 `RestTemplate`**。
* **通用工具與 Domain 隔離設計**：外部呼叫工具須設計為通用元件（統一處理請求發送、參數檢查、錯誤與日誌記錄），並依據不同外部 Domain 讀取各自對應的 Spring Component 設定（如 Base URL、Headers、Timeout 等），避免在各處重複撰寫底層 HTTP 呼叫程式碼。

## 7. 測試規範
* **必須撰寫測試**：新增或修改功能時，需同步補齊對應的自動化測試。
* **測試範圍聚焦於商業邏輯**：
  * 優先針對核心商業邏輯（如 Service 層、Domain 邏輯、狀態轉換與邊界條件）撰寫單元測試。
  * **避免撰寫不必要的低價值測試**（例如純 Getter/Setter、單純 DTO 映射或無邏輯的 boilerplate 程式碼），保持測試精簡且具維護性。

## 8. 規格與開發流程（Superpowers Flow）
* **標準開發順序（4 階段對應 `step1`～`step4`）**：新增功能或進行非微調變更前，依循 **`階段 1：Brainstorming & Spec Approved` → `階段 2：Writing Plans` → `階段 3：TDD Implementation` → `階段 4：Verification & Handoff`** 流程，設計規格書未獲核准前不得開始實作。
* **文件範本與路徑**：
  * 撰寫設計規格書時統一套用 `docs/spec-template.md`，產出存放於 `docs/superpowers/specs/`。
  * 實作計畫存放於 `docs/superpowers/plans/`。
  * Superpowers 執行期進度帳本（`.superpowers/sdd/`）為暫存工作區（已列入 `.gitignore`）；若需進 Git 保存跨對話或跨成員交接紀錄，可放於 `docs/handoffs/`。
* **AI 協作模式備註**：
  * **現行**：暫時僅使用 Gemini 搭配 Superpowers 執行完整流程（需求審查、Spec／Plan、實作與驗收）。
  * **未來規劃（雙 AI 預留）**：未來若導入 Claude 協作，將改採「Gemini 負責需求審查、Spec／Plan 產出與最終 `git diff` 合規驗收；Claude 負責依 Plan 進行 TDD 實作並於 `docs/handoffs/` 留下交接紀錄」的分工模式，以 Git Commit 作為交接邊界（屆時新增極簡 `CLAUDE.md` 引用本 `AGENTS.md`，維持單一規範來源）。

## 9. 禁止事項（嚴格遵守）
* **禁止新增未核准的套件**：不得擅自在建置設定檔（如 `pom.xml` 或 `build.gradle`）中加入未經明確同意的新相依套件或第三方函式庫。若確實有需求，必須先說明理由並取得核准。
* **禁止擅自修改 API 介面**：不得未經確認就變更既有 API 的路徑（URL）、HTTP Method、請求／回應欄位名稱、資料型別或錯誤格式，以避免破壞微服務間或前端的契約相容性。
* **禁止使用 `RestTemplate`**：呼叫外部 API 一律透過基於 `java.net.http.HttpClient` 的通用呼叫工具處理。
* **禁止未經同意刪除或搬移檔案與資料夾**：未取得明確同意前，不得刪除、重新命名或搬移任何既有檔案與資料夾（例外：已列 `.gitignore` 的暫存與編譯產物目錄，如 `target/`、`.superpowers/sdd/`，可依建置或 Superpowers 流程自動清理，不在此限）。
* **新增檔案或資料夾前必須先取得核准**：需要新增檔案或資料夾時，須先列出預計新增的清單與理由，等待人類確認通過後再執行建立（核准認定：人類主動觸發 `/step2-writing-plans`、`/step4-handoff` 時，即視同授權建立該步驟之 Plan 或 Handoff 檔；核准 Spec／Plan 內的 File Plan 後，即視同授權建立清單內檔案；惟階段 1 建立 Spec 檔前或任何清單外之新增檔案，仍須先列清單與理由取得確認）。
* **禁止洩漏機密資料**：密碼、金鑰、Token 不得寫入程式碼、`deploy/` 設定檔或 log；`dev` 僅可使用無實際權限的測試值（本專案目前為 side project 練習，先聚焦 `dev` 環境；未來若啟用 `stg` / `prod` 一律以環境變數注入）。
