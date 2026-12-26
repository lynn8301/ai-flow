# [Feature Name] Design Spec

> **狀態**：`Draft` | `In Review` | `Approved`
> **目標服務**：`services/<service-name>`（如有外部整合：`adapter`）
> **建立日期**：`YYYY-MM-DD`
> **適用流程**：Superpowers（`Brainstorming` → `Spec Approved` → `Writing Plans` → `TDD Implementation` → `Verification`）

---

## 1. 背景與動機（Intent & Why）
* **要解決的問題**：說明為什麼現在要做這個功能，以及誰會使用它。
* **成功標準（Success Criteria）**：功能上線後，什麼結果代表這次開發成功？

---

## 2. 範圍界定（Goals / Non-Goals / Anti-Goals）
* **Goals（本次必達目標）**
  * [ ] 目標一
  * [ ] 目標二
* **Non-Goals（本次明確不做）**
  * 明確排除的範圍，避免開發時過度延伸。
* **Anti-Goals（即使技術上可行也不可發生的反目標）**
  * 例如：不可破壞既有 API 契約、不可跨服務直連其他微服務 DB、不可在 `adapter` 建立 `Properties`。

---

## 3. 方案評估與權衡（Approaches & Trade-offs）
> 搭配 Superpowers Brainstorming，在動手前列出 2–3 個可行方案並記錄最終決策。

| 方案 | 做法簡述 | 優點 | 缺點／風險 |
| :--- | :--- | :--- | :--- |
| **方案 A（採用）** | | | |
| **方案 B** | | | |

* **採用理由**：說明為何選擇此方案。

---

## 4. 核心商業邏輯與邊界條件（Business Rules & Edge Cases）
* **主要流程**：逐步描述核心邏輯與狀態轉換（若有狀態機，列出對應的 `enums/` 值）。
* **前置檢查與驗證**：列出必填、空值、集合、狀態等檢查（實作一律優先使用 `org.springframework.util`：`StringUtils`、`CollectionUtils`、`ObjectUtils`、`Assert`）。
* **邊界條件與例外處理**：
  * 邊界案例 1（如重複請求、空結果、外部逾時）→ 預期行為。
  * **日誌規範**：一般流程用 `log.info`，錯誤與例外一律用 `log.error`（不使用 `log.warn`）。

---

## 5. API 介面契約（API Contract）
> Spec 核准後即鎖定契約；開發期間不可擅自變更路徑、HTTP Method、欄位名稱或型別。

* **Endpoint**：`<HTTP METHOD> /api/v1/...`
* **Request**：
  ```json
  {
    "fieldA": "string"
  }
  ```
* **Response（成功）**：
  ```json
  {
    "result": "string"
  }
  ```
* **錯誤回應情境**：列出各業務錯誤對應的 HTTP Status 與錯誤訊息格式。

---

## 6. 資料模型與查詢策略（Entity & Repository）
* **資料表／Entity 設計**（`entity/`）：
  * Table 名稱與主要欄位、主鍵、索引。
* **查詢策略**（`repository/`）：
  * 預設使用 `JpaRepository`，列出預計新增的查詢方法（小駝峰命名）。
  * **效能評估**：若有複雜關聯或明顯效能考量需改用**原生 SQL（Native SQL）**，請於此說明理由。

---

## 7. 外部系統整合與環境設定（Adapter & Deploy Config）
> 若本功能無外部 API 呼叫，可標註「無」。

* **外部 Domain**：對應 `adapter` 的 `ExternalDomainEnum`（既有或需新增）。
* **呼叫方式**：統一透過 `GenericHttpClient`（`java.net.http.HttpClient`，禁止 `RestTemplate`）與對應的 `ExternalDomainComponent`。
* **環境設定鍵名**：列出需新增於 `deploy/dev`、`deploy/stg`、`deploy/prod` 的設定 Key（不在 `adapter` 內建 `Properties`）。

---

## 8. 預計異動檔案清單（File Plan — 核准閘門）
> 依 `AGENTS.md` 規範：新增、刪除或搬移任何檔案／資料夾前，須先於此列出清單與理由並取得確認。

| 動作（新增／修改） | 檔案路徑 | 理由與職責 |
| :--- | :--- | :--- |
| 新增 | `services/<service>/src/main/java/...` | |
| 修改 | `deploy/dev/application-dev.yml` | |

* **套件相依變更**：無（若有新增套件需求，須於此說明理由並另行核准）。

---

## 9. 核心商業邏輯測試案例（Business Logic Test Cases）
> 聚焦於 `service/` 與 `domain/` 的核心邏輯、狀態轉換與邊界條件；不寫無邏輯的 Getter/Setter 或單純 DTO 測試。

| 測試類別 | 測試案例（lowerCamelCase） | 測試情境與預期結果 |
| :--- | :--- | :--- |
| `XxxServiceTest` | `should...When...` | 正常流程 |
| `XxxServiceTest` | `shouldThrowWhen...` | 參數驗證失敗／邊界異常 |

---

## 10. 開發流程檢核表（Superpowers Flow）
- [ ] **Step 1：Brainstorming** — 透過問答釐清需求與方案權衡
- [ ] **Step 2：Spec Approved** — 本文件審核通過（API 契約與檔案清單確認）
- [ ] **Step 3：Writing Plans** — 拆解成小步驟實作計畫
- [ ] **Step 4：TDD Implementation** — 依計畫實作並補齊核心商業邏輯測試
- [ ] **Step 5：Verification** — 執行測試驗證全部通過，確認符合 `AGENTS.md` 所有規範
