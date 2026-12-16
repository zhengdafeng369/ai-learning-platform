# 重构计划：清理无用代码 · 拆分大文件 · 补注释 · 补日志

> 目标：在**不改变任何对外行为**的前提下，降低单文件复杂度、补齐公共 API 注释、按现有规范补生产日志。
> 原则：只做「移动 + 委托」，不动 HTTP 路径、DTO/record 字段、SQL 语义、组件 props/emits、api 函数签名。

## 一、起点基线（2026-12-16 实测）

| 指标 | 后端 backend | 前端 admin-web |
|---|---|---|
| 源码文件 | 387 个 Java | 141 个 ts/vue |
| 总行数 | 34,578 | 26,145 |
| >500 行文件 | 5 | 14（13 生产 + 1 测试） |
| >600 行文件 | 3 | 7 |
| >800 行文件 | 2 | 1 |
| 已有日志的类 | 43 / 387 | — |
| 质量门禁 | `./mvnw -o test` 129 passed / 2 skipped | `vue-tsc -b` 零错误、`vitest` 55 passed、无 ESLint |

已有基础设施（不需要重建）：
- `framework/log/TraceContext` + `LogHelper`，logback-spring.xml 已配置 traceId/userId/tenantId MDC 与 INFO/WARN/ERROR/ALL 分级滚动文件。
- `GlobalExceptionHandler` 已用 LogHelper 记录异常。
- 前端 tsconfig.app.json 已开 `noUnusedLocals` / `noUnusedParameters`，本地未使用变量会在 `vue-tsc` 阶段暴露。

## 二、批次 A（本次执行）：拆分 >500 行文件

### 后端 5 个

| 文件 | 行数 | 拆分方案 | 对外影响 |
|---|---|---|---|
| `practice/service/WeeklyStudyReport.java` | 803 | 保留对外 record 与编排；新增 `WeeklyStudyQueries`（SQL 与行映射）、`WeeklyStudyMetrics`（周期/错因/趋势计算） | 类型位置不变，调用方零改动 |
| `course/service/impl/CourseScheduleServiceImpl.java` | 801 | 新增 `CourseScheduleQueries`（分页/详情/名单/教师选项）、`CourseScheduleWriter`（增删改、请假/调课/取消、状态流转）；Impl 保留接口实现并委托 | 接口签名不变 |
| `classes/service/impl/ClassServiceImpl.java` | 607 | 新增 `ClassConfiguration`（配置保存、成员同步、费用校验）、`ClassPlanGenerator`（排课生成） | 接口签名不变 |
| `practice/controller/PracticeController.java` | 587 | 按资源域拆 4 个 Controller：`PracticeUploadController`、`PracticeQueryController`、`WeeklyStudyController`、`PracticeReviewController`；统一保留 `/api/practice` 前缀与全部原路径 | 前端零改动 |
| `billing/BillingService.java` | 544 | 新增 `BillingAccess`（access/entitlement/历史可见性）、`BillingMembers`（成员概览）、`BillingPayments`（到账登记/校验）；BillingService 保留全部 public 方法并委托 | 16 个依赖类零改动 |

### 前端 13 生产文件 + 1 测试

| 文件 | 行数 | 拆分方案 |
|---|---|---|
| `views/report/WeeklyProfile.vue` | 943 | `useWeeklyProfile.ts` + `WeeklyOverview.vue` / `WeeklySubjectPanel.vue` / `WeeklyEvidencePanel.vue` |
| `api/exam.ts` | 729 | 拆为 `api/exam/{papers,grading,questions,reports}.ts`，`exam.ts` 重导出，现有 import 零改动 |
| `components/documentScanner/DocumentScanner.vue` | 714 | `useDocumentScanner.ts`（状态机/轮询）+ `ScannerToolbar.vue` + `ScannerPreview.vue` |
| `layout/index.vue` | 625 | `components/layout/SideMenu.vue`、`HeaderBar.vue`、`useMenu.ts` |
| `views/report/SharedReport.vue` | 622 | 与 Parent 共用片段抽到 `components/report/`（`SubjectSummary.vue`、`MistakeList.vue`、`TrendChart.vue`） |
| `views/report/Parent.vue` | 605 | 同上，复用 `components/report/*` |
| `views/exam/Upload.vue` | 585 | `usePracticeUpload.ts` + `UploadForm.vue` |
| `views/review/StudyPlan.vue` | 569 | `useStudyPlan.ts` + `PlanTaskList.vue` |
| `views/exam/Correct.vue` | 559 | `useGrading.ts` + `GradingCard.vue` |
| `views/edu/Class.vue` | 545 | `useClassForm.ts` + `ClassSchedulePanel.vue` |
| `views/student/List.vue` | 542 | `useStudentList.ts` + `StudentDetailDrawer.vue` |
| `views/edu/Plan.vue` | 527 | `useCoursePlan.ts` + `PlanTable.vue` |
| `views/system/user/index.vue` | 508 | `useUserAdmin.ts` + `UserPermissionDrawer.vue` |
| `views/report/__tests__/Parent.spec.ts` | 618 | 随 Parent.vue 拆分同步拆为 2 个 spec，断言内容不变 |

## 三、执行纪律（每一步可追溯）

1. **一个文件一次提交**，信息格式：`refactor: 拆分 X（无行为变更）`，必要时附「抽出哪些成员」。
2. **每批门禁**：`./mvnw -o test` 全绿 → `npx vue-tsc -b` 零错误 → `npx vitest run` 全绿。
3. **前端每批后浏览器冒烟**：对应页面加载、关键交互、控制台无报错。
4. **全程记账**：维护 `docs/reports/2026-12-16-refactor-log.md`，逐文件记录「改前/改后行数、抽出成员、测试结果、提交号」，失败也记录原因与回退。
5. **禁止**：改 HTTP 路径、改 DTO/record 字段名与类型、改 SQL 语义、改组件 props/emits 与 api 函数签名、顺手改逻辑。

## 四、后续批次（本次不执行，逐批确认后再做）

- **批次 B 死代码清理**：未使用的私有方法/字段、未引用的导出与 api 函数、注释掉的代码块、重复工具函数。已扫描：后端无「零外部引用类」，前端无 ESLint，需按模块逐个核对。
- **批次 C 注释补全**：公共类/接口/record 补职责与约束，公共方法补用途/参数/返回/异常；私有逻辑只在非自明处写「为什么」；DTO 字段补含义；不注释 getter/setter。
- **批次 D 生产日志**：沿用 LogHelper/TraceContext——控制器入口 info（操作人 + 关键 id，手机号/身份证脱敏）、状态变更 info、外部调用成功 debug / 失败 warn 带耗时、异常 error 带堆栈；不打印密码/token/完整证件号。当前 43/387 类有日志。
- **批次 E 全量回归与报告**：三端启动 + 关键流程实测 + 更新进展报告。

## 五、风险与止损

- 拆分只做移动与委托，行为零变化；若某文件耦合过深（例如 WeeklyStudyReport 的 record 被跨类引用），优先保留原类型位置，只搬实现。
- `WeeklyProfile.vue`（943 行）含图表与大量派生计算，拆完必须浏览器实测；若风险超出可控，退化为「仅抽 composable、不动模板」的最小方案。
- 任一批次测试失败且两次修复无效，立即停止该文件，回退提交并记录到 refactor-log，不硬撑。
