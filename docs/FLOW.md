# AI 開發作業流程（FLOW.md）

本文件整理 `ai-flow` 專案搭配 **Superpowers** 與 **`AGENTS.md`** 的標準開發步驟，以及各階段可直接複製使用的 Prompt 範本。

---

## 流程總覽

```mermaid
flowchart LR
    S1["階段 1: Brainstorming & Spec Approved (釐清需求並核准 Spec)"] --> S2["階段 2: Writing Plans (拆解實作計畫)"]
    S2 --> S3["階段 3: TDD Implementation (照表實作與測試)"]
    S3 --> S4["階段 4: Verification & Handoff (Diff 審查、mvn test 與交接)"]
```

| 產出項目 | 存放位置 | 說明 |
| :--- | :--- | :--- |
| 專案開發規範 | `AGENTS.md` | 技術棧、命名、Lombok、Log、Repository、Adapter 與禁止事項 |
| 階段 1 專用 Skill | `.agents/skills/step1-new-feature-spec/SKILL.md` | 聽到「我想開發一個新功能...」時自動觸發 Brainstorming 與產出 Spec |
| 階段 2 專用 Skill | `.agents/skills/step2-writing-plans/SKILL.md` | 聽到「step2 / Spec 核准通過」時自動標記 Approved 並產出實作計畫 |
| 階段 3 專用 Skill | `.agents/skills/step3-tdd-implement/SKILL.md` | 聽到「step3 / 開始依計畫實作」時自動依 Plan 進行 TDD 實作與驗證 |
| 階段 4 交接 Skill | `.agents/skills/step4-handoff/SKILL.md` | 聽到「幫我整理 handoff / 記錄 AI 犯錯清單」時自動產出交接文件 |
| Spec 範本 | `docs/spec-template.md` | 所有新功能規格書統一套用 |
| 設計規格書（Spec） | `docs/superpowers/specs/` | Brainstorming 定案後產出，核准前不寫程式碼 |
| 實作計畫（Plan） | `docs/superpowers/plans/` | Spec 核准後產出，列出每個小任務與測試步驟 |
| 執行期進度帳本 | `.superpowers/sdd/` | Superpowers 暫存工作區（已列 `.gitignore`，屬 `AGENTS.md` 刪檔規範例外，完成後自動清除） |
| 交接紀錄（選用） | `docs/handoffs/` | 需進 Git 保存的跨對話／跨成員／雙 AI 交接摘要 |

---

## 各階段標準 Prompt 範本

### 階段 1：啟動新功能（自動觸發 `step1-new-feature-spec` Skill）
> 本階段已封裝為專案 Skill（`.agents/skills/step1-new-feature-spec/SKILL.md`），不需輸入長串指令，直接用下面這句起手即可：

```text
我想開發一個新功能：<用一兩句話描述你想做什麼，例如：在 flow-service 新增建立流程的 API，建立成功後呼叫外部通知服務>
```

* **自動觸發行為**：AI 會自動套用 `step1-new-feature-spec` Skill，依序讀取 `AGENTS.md` → 啟動 Superpowers `brainstorming` 一問一答釐清需求與方案權衡 → 定案後先列出預計新增的 Spec 檔名與理由，經確認後套用 `docs/spec-template.md` 產出 Spec 到 `docs/superpowers/specs/`（核准前不會寫任何程式碼）。
* **手動指定（備用）**：若想強制指定，也可以直接輸入 `/step1-new-feature-spec` 或「用 `step1-new-feature-spec` 開發...」。

### 階段 2：核准 Spec → 產出實作計畫（自動觸發 `step2-writing-plans` Skill）
> 確認 Spec 中的 **API 介面契約**、**資料查詢策略** 與 **預計異動檔案清單** 無誤後，直接輸入：

```text
/step2-writing-plans
```

* **自然語言替代說法**：`執行 step2`、`Spec 核准通過，請產出計畫`。
* **自動觸發行為**：AI 會將 Spec 標記為 `Approved`，呼叫 Superpowers `writing-plans` 產出細顆粒度實作計畫到 `docs/superpowers/plans/`，並請你確認執行方式（Native / Subagent-driven）。

### 階段 3：核准計畫 → 開始 TDD 實作（自動觸發 `step3-tdd-implement` Skill）
> 確認 Plan 步驟合理後，直接輸入：

```text
/step3-tdd-implement
```

* **自然語言替代說法**：`執行 step3`、`確認沒問題，請用 Native 開始實作`。
* **自動觸發行為**：AI 會依 Plan 逐 Task 執行 TDD（Red → Green），嚴格遵守 `AGENTS.md` 規範（Lombok、`org.springframework.util`、`log.info`/`log.error`、`JpaRepository`/原生 SQL、僅寫核心商業邏輯測試），並自動跑完 `mvn -o test`（若因相依套件未快取而失敗，改用 `mvn test`）與合規掃描。

### 階段 4：最終驗收（Verification）
> 實作完成後，透過變更審查與實際執行測試做最後把關：

```text
請對照 docs/superpowers/specs/<檔名>.md 與 AGENTS.md，審查目前分支相對於 main 的所有變更（包含已 commit、未 commit 與未追蹤的新檔案），先列出異動檔案清單，再確認 API 契約、禁止事項與商業邏輯測試都合規，並實際執行 mvn test 驗證全部通過。
```

### 階段 4 收尾／交接（自動觸發 `step4-handoff` Skill）
> 本步驟已封裝為專案 Skill（`.agents/skills/step4-handoff/SKILL.md`），不需手動貼長指令，直接說下面任一句即可觸發：

```text
/step4-handoff
```

* **自然語言替代說法**：`幫我整理 handoff`、`產出交接紀錄`、`記錄 AI 犯錯清單`。
* **何時使用 `step4-handoff`**：
  1. **功能驗收完成、準備收工或開新功能前**：留存本次實作摘要、測試驗證結果與 **AI 犯錯／修正清單**，並檢查是否需沉澱進 `AGENTS.md`。
  2. **做到一半要暫停，或對話太長準備換新視窗接續時**：將目前進度與下一步存成檔案，方便下個對話無痛接手。
  3. **未來雙 AI 協作交棒時**：階段 3（Claude 實作完）交棒給階段 4（Gemini 驗收）前，產出統一格式的實作交接紀錄。
* **產出位置**：`docs/handoffs/YYYY-MM-DD-<feature-name>-handoff.md`（進 Git 保存）。

---

## 例外原則（小修改免走全套）
* 若僅為極小幅度的修正（例如修正單一錯誤訊息文字、修 typo、單行邏輯微調），直接說明修改需求即可，不需要跑完整 Brainstorming 與 Spec 流程。
* 小修改若涉及商業邏輯，仍須補齊或更新對應測試，並執行 `mvn test` 通過。
* 只要涉及**新增功能、新增檔案／資料夾、變更 API 或新增相依套件**，一律依本流程與 `AGENTS.md` 執行。

---

## 未來規劃：雙 AI 協作模式（預留）
> 目前先由 **Gemini** 單一模型搭配 Superpowers 走完階段 1–4；未來若導入 **Claude** 協作，可依以下分工切換：

1. **階段 1–2（Gemini）**：負責需求審查、Brainstorming、產出 Spec 與 Plan，並將文件 commit 至 Feature Branch。
2. **階段 3（Claude）**：讀取 `AGENTS.md`（透過極簡 `CLAUDE.md` 引用）、Spec 與 Plan，進行 TDD 實作、逐 Task commit，並於 `docs/handoffs/` 記錄實作交接摘要。
3. **階段 4（Gemini）**：依據 `git diff` 與實際 `mvn test` 結果獨立驗收；若有不合規項目列出檔案與行號交回修正，複驗通過後合併。
