---
name: step1-new-feature-spec
description: >-
  Start a new feature in ai-flow using Superpowers brainstorming and the project spec template.
  Use whenever the user says "我想開發一個新功能...", "我要新增功能...", "幫我規劃...",
  or asks to design, brainstorm, or write a spec for a new feature or non-trivial change.
---

# New Feature Spec Workflow (`ai-flow`)

當使用者提出新功能開發想法時，依下列步驟執行階段 1（需求釐清 → 設計規格書產出）。

## Steps

1. **先讀專案規範與現況**
   * 確認專案根目錄的 `AGENTS.md`（技術棧、分層、`JpaRepository` vs 原生 SQL、`org.springframework.util`、`log.info`/`log.error`、`adapter` 與 `deploy/` 規範，以及禁止事項）。
   * 檢視受影響模組（例如 `services/flow-service`、`adapter`、`deploy/`）的現有程式碼，避免問出專案裡已經有答案的問題。

2. **啟動 Superpowers Brainstorming**
   * 載入並遵循 `brainstorming` skill 的流程：
     * 一次問一個關鍵問題，釐清「為什麼要做（Intent）」、「成功標準」、「Goals / Non-Goals / Anti-Goals」與核心邊界條件。
     * 在撰寫任何文件前，先提出 2–3 個可行方案與各自權衡（Trade-offs），讓使用者選定方向。

3. **依範本產出設計規格書（Spec）**
   * 讀取並嚴格套用 `docs/spec-template.md` 的所有章節結構。
   * 依 `AGENTS.md` 規範，建立檔案前先告知預計新增的 Spec 路徑：`docs/superpowers/specs/YYYY-MM-DD-<feature-name>.md`，取得確認後再寫入。
   * 務必填寫完整：
     * API 介面契約（鎖定路徑、Method、Request / Response）
     * 資料模型與 `JpaRepository` / 原生 SQL 評估
     * 外部整合（是否使用 `adapter` 與對應 `deploy/{dev,stg,prod}` 設定鍵名）
     * **預計異動檔案清單（File Plan）**與核心商業邏輯測試案例

4. **硬性卡關（Hard Gate）**
   * 在使用者明確審核通過這份 Spec（包含 API 契約與預計異動檔案清單）之前，**嚴禁撰寫任何正式程式碼、建立程式檔案或修改 `pom.xml`**。
   * Spec 完成後，請使用者審核，並提示核准後可進入階段 2（使用 Superpowers `writing-plans` 產出實作計畫）。
