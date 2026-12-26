---
name: step2-writing-plans
description: >-
  Approve the current feature spec and generate a detailed TDD implementation plan in
  docs/superpowers/plans/ using Superpowers writing-plans for ai-flow. Use whenever the
  user says "執行 step2", "step2", "step2-writing-plans", "Spec 核准通過", "產出實作計畫",
  or asks to move from an approved spec to an implementation plan.
---

# Step 2 Writing Plans Workflow (`ai-flow`)

當設計規格書（Spec）經人類審核通過時，依下列步驟產出實作計畫（Implementation Plan）。

## Steps

1. **確認目標 Spec 與規範**
   * 讀取最新或使用者指定的 Spec（`docs/superpowers/specs/YYYY-MM-DD-<feature>.md`）以及根目錄 `AGENTS.md`。
   * 確認 Spec 中已載明 API 契約、資料查詢策略（`JpaRepository` vs 原生 SQL）、預計異動檔案清單與套件相依核准狀態。

2. **更新 Spec 狀態為 `Approved`**
   * 將該份 Spec 標頭狀態更新為 `Approved`，並勾選流程檢核表的 `Step 2：Spec Approved` 與 `Step 3：Writing Plans`。

3. **執行 Superpowers `writing-plans`**
   * 載入並遵循 `writing-plans` skill：
     * 將規格拆解為多個可獨立驗證的小 Task（含明確檔案路徑、上下層介面 `Consumes`/`Produces`、TDD Red → Green 步驟與驗證指令）。
     * 在 `Global Constraints` 帶入 `AGENTS.md` 核心約束（Lombok 慣例、`org.springframework.util`、`log.info`/`log.error`、無 `RestTemplate`、僅寫核心商業邏輯測試、JDK 21 優先純 Java Stub / Proxy 測試）。
     * 在 `Review Focus` 列出 3–5 個 Spec 未明講但最容易踩雷的邊界情境，並綁定至對應 Task。
   * 產出計畫檔案至：`docs/superpowers/plans/YYYY-MM-DD-<feature-name>.md`。

4. **等待審核與選擇執行模式（Hard Gate）**
   * 計畫產出後先自我檢視（Spec 覆蓋率、型別與方法簽名一致性），**不可直接開始寫程式碼**。
   * 提供計畫連結請使用者確認，並詢問階段 3 要採用 **Native（單一對話依序 TDD 實作）** 或 **Subagent-driven（子代理逐任務開發與審查）**。
