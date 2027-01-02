---
name: step4-handoff
description: >-
  Generate a structured handoff document (progress, test verification, AI mistakes & fixes,
  and next steps) into docs/handoffs/ for ai-flow. Use whenever the user says
  "幫我整理 handoff", "產出交接紀錄", "記錄 AI 犯錯清單", "收尾交接",
  or invokes step4-handoff after verification, before switching sessions, or during dual-AI handoff.
---

# Step 4 Handoff & AI Mistake Log Workflow (`ai-flow`)

當功能完成驗收、開發中途暫停準備換新對話，或未來在雙 AI（Claude ↔ Gemini）之間交棒時，依下列步驟產出標準交接紀錄。

## Steps

1. **蒐集最新事實（不憑記憶猜測）**
   * 確認對應的 Spec（`docs/superpowers/specs/`）與 Plan（`docs/superpowers/plans/`）進度。
   * 執行或確認最新的全專案測試結果（`mvn -o test`；若相依套件未快取則改用 `mvn test`）與 `AGENTS.md` 合規掃描（無 `RestTemplate`、`log.warn`、`LoggerFactory` 或未核准套件）。
   * 若專案已初始化 Git，檢查目前分支相對於 `main` 的所有變更（含已 commit 的 `git diff main...HEAD`、未 commit 的 `git diff` 與未追蹤新檔 `git status`）及近期 `git log -n 5 --oneline` 作為交接基準點。

2. **整理固定結構的交接內容**
   交接文件須涵蓋以下五個區塊：
   * **基本資訊**：日期、對應 Spec / Plan 路徑、目標服務、目前狀態（已完成 / 進行中）。
   * **已完成項目**：列出本次新增或修改的核心模組與功能摘要。
   * **驗證與測試結果**：附上實際執行指令、通過的測試數量與合規檢查結果。
   * **AI 犯錯與修正清單（Lessons Learned）**：誠實記錄本次開發過程中 AI 犯過的錯、踩過的坑（例如環境、框架、風格、分層或漏項）與最終修正方式。
   * **未完成項目與下一步（Next Steps）**：明確列出待確認決策、尚未補齊的項目或下個對話可直接接續的第一步。

3. **核准並寫入交接檔**
   * 依 `AGENTS.md` 規範，建立檔案前先告知預計新增的路徑：`docs/handoffs/YYYY-MM-DD-<feature-name>-handoff.md`，取得確認後再寫入（若使用者在觸發時已明確要求直接建立該檔，則可直接寫入）。

4. **規範沉澱提醒**
   * 檢視「AI 犯錯與修正清單」中是否有值得永久固化為專案規範的項目；若有尚未寫入 `AGENTS.md` 者，主動向使用者提案是否同步補充至 `AGENTS.md`。
