---
name: step3-tdd-implement
description: >-
  Execute an approved implementation plan in ai-flow using strict TDD and AGENTS.md
  conventions, then run full Maven tests and compliance checks. Use whenever the user says
  "執行 step3", "step3", "step3-tdd-implement", "開始依計畫實作", "照計畫開始寫扣",
  or approves a plan to begin implementation.
---

# Step 3 TDD Implementation Workflow (`ai-flow`)

當實作計畫（Plan）經人類核准後，依下列步驟執行 TDD 實作與驗證。

## Steps

1. **讀取計畫、Spec 與專案規範**
   * 讀取目標 Plan（`docs/superpowers/plans/`）、其引用的 Spec（`docs/superpowers/specs/`）與根目錄 `AGENTS.md`。
   * 確認專案是否已初始化 Git（若尚未初始化 `.git`，略過 Plan 中的 `git commit` 步驟並於結尾備註）。

2. **依執行模式逐 Task 以 TDD 實作**
   * 若使用者選擇 **Native**：載入並遵循 `executing-plans` 與 `test-driven-development`（先寫失敗測試驗證 Red → 撰寫最小實作驗證 Green）。
   * 若使用者選擇 **Subagent-driven**：載入並遵循 `subagent-driven-development`。
   * 實作過程嚴格遵守 `AGENTS.md`：
     * **Lombok 慣例**：Bean 用 `@RequiredArgsConstructor` + `@Slf4j`；含欄位 Enum 用 `@Getter` + `@RequiredArgsConstructor`；DTO 預設 `class` + `@Data` + `@Builder`（僅繼承時改 `@SuperBuilder`）；Entity 用 `@Getter` + `@Builder` + `@NoArgsConstructor(access = PROTECTED)` + `@AllArgsConstructor(access = PRIVATE)`（禁用 `@Data`）。
     * **驗證與日誌**：優先使用 `org.springframework.util`；僅用 `log.info` 與 `log.error`（禁用 `log.warn` 與手寫 `LoggerFactory`）。
     * **資料與外部呼叫**：`JpaRepository` 優先、效能／併發考量再改原生 SQL；外部呼叫統一走 `adapter`（禁用 `RestTemplate`）。
     * **測試範圍**：聚焦 `service/` 與 `domain/` 核心商業邏輯與邊界條件；優先使用純 Java Stub / `Proxy` 避免 JDK 21 Mockito self-attach 問題；不寫低價值 Getter/Setter 測試。
     * **禁止事項**：不擅自新增未核准套件、不擅自修改已鎖定的 API 契約、不建立或刪除 Plan 外的檔案。

3. **全專案驗證與合規掃描**
   * 執行 `mvn -o test`（若因相依套件未快取而失敗，改用 `mvn test`）確認所有模組編譯與測試 100% 通過。
   * 掃描原始碼確認無殘留 `LoggerFactory`、`RestTemplate`、`log.warn`。
   * 更新對應 Spec 檢核表的 `Step 4：TDD Implementation` 與 `Step 5：Verification`。

4. **回報成果與下一步**
   * 列出實際新增／修改的檔案與測試結果。
   * 提示使用者可接著執行 `/step4-handoff` 產出交接紀錄與 AI 犯錯清單。
