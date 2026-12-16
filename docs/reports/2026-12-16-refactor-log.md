# 重构记账：清理无用代码 · 拆分大文件 · 补注释 · 补日志

规则：每个文件一次提交，逐条记录「改前 → 改后行数、抽出内容、测试结果、提交号」，失败也记录。

## 基线（2026-12-16，改动前）

| 范围 | 源码 | 行数 | >500 行文件 | 有日志的类 |
|---|---|---|---|---|
| backend | 387 Java(main) | 34,578 | 5 | 45 / 387 |
| admin-web | 141 ts/vue | 26,145 | 14（13 生产 + 1 测试） | — |
| ocr-service | 129 py | 未统计 | 约 10（最大 1768） | 待统计 |

质量门禁基线：
- 后端：`./mvnw -o test` → **129 passed / 2 skipped**
- 前端：`vue-tsc -b` 零错误、`vitest run` 全绿

## 批次 A：拆分 >500 行文件

### A-1 `WeeklyStudyReport.java`（后端）

| 项 | 内容 |
|---|---|
| 改前 | 803 行，单类同时承担取数、统计、编排 |
| 改后 | 编排 335 行 + 取数 `WeeklyStudyQueries` 214 行 + 基础统计 `WeeklyStudyMetrics` 309 行 + 掌握度分析 `KnowledgeMasteryReport` 258 行 |
| 抽出内容 | ① SQL 与行映射（subjects/answers/papers/reviewActivity/reviewEvidence/classTotals）② 分布、汇总、基线、错因、知识点对比、最近试卷对比、周趋势 ③ 薄弱知识点、掌握趋势、知识点历史、结论发现 |
| 保持不变的对外契约 | 全部 public record 位置不变；5 参构造器签名不变；`span()` / `periodKey()` 静态方法不变；HTTP 路径与响应字段不变 |
| 顺带清理 | 删除声明后从未使用的局部变量 `trendStart`；`WeeklyStudyReport` 中已无引用的 `db`/`fields`/`mastery` 字段改为构造器内装配 |
| 验证 | `./mvnw -o compile` 通过；`./mvnw -o test` → **129 passed / 2 skipped**，与基线一致；`StudyPeriodTest` 2/2 通过 |
| 提交 | 见下方提交记录 |

### A-2 `CourseScheduleServiceImpl.java`（后端）

| 项 | 内容 |
|---|---|
| 改前 | 801 行 |
| 改后 | 编排 242 行 + 只读查询 `CourseScheduleQueries` 287 行 + 实体装配 `CourseScheduleAssembler` 172 行 + 状态流转 `CourseScheduleOperations` 322 行 |
| 抽出内容 | ① 分页/详情/名单/教师选项/可见范围 ② buildEntity、updateBasicInfo、buildClassRecord、请假名单解析 ③ 请假/调课/取消/签到/下课五个状态流转 |
| 事务边界 | 所有 `@Transactional` 方法仍在 `CourseScheduleServiceImpl`，处理器在调用方事务内执行，边界不变 |
| 顺带清理 | 删除 `buildClassRecord` 中查询后从未使用的 `teacher` 变量（每条上课记录白查一次用户表）；`CourseScheduleViews.emptyPageResult()` 由 private 改为包内可见，消除查询层重复实现 |
| 验证 | `./mvnw -o test` → 129 passed / 2 skipped |
| 提交 | `c2ca8d1` |

### A-3 `admin-web/src/api/exam.ts`（前端）

| 项 | 内容 |
|---|---|
| 改前 | 729 行，94 个导出、28 个请求调用 |
| 改后 | 出口 8 行 + `api/exam/papers.ts` 74 + `grading.ts` 112 + `questions.ts` 254 + `reports.ts` 298 |
| 拆分方式 | 原文件保留为统一出口，`export *` 重导出 + 继续转发 `studentPage`，26 处既有 import 零改动 |
| 一致性核验 | 拆分前后 export 行 94 → 93+1（studentPage 重导出），`request(` 调用 28 → 28，无一行函数体改动 |
| 验证 | `vue-tsc -b` 零错误；`vitest run` 55 passed |
| 提交 | `c2de573` |

### A-4 `DocumentScanner.vue` + `layout/index.vue`（前端）

| 项 | 内容 |
|---|---|
| 改前 | 714 / 625 行 |
| 改后 | `DocumentScanner.vue` 154 + `useDocumentScanner.ts` 587 + 3 个子组件（44/26/36）；`layout/index.vue` 415 + `LayoutAside.vue` 84 + `LayoutHeader.vue` 106 + `useLayoutNavigation.ts` 90 |
| 关键保持 | `<keep-alive :key="user.token">` 与 `<router-view>` 原地未动；相机取景/裁边面板因依赖 DOM ref 与 pointer capture 未外移；`el-container` 补 `direction="vertical"` 以维持 Element Plus 的 is-vertical 推导结果 |
| 验证 | vitest 55 passed；vue-tsc -b 0 错误（我独立复跑） |
| 剩余边界 | `useDocumentScanner.ts` 587 行仍超阈值，属相机采集与检测状态机强耦合，进一步拆分需浏览器真机回归，暂列为后续项 |
| 提交 | `cbd734e` |

### A-5 `WeeklyProfile.vue`（前端）

| 项 | 内容 |
|---|---|
| 改前 | 943 行 |
| 改后 | 父组件 115 + `useWeeklyStudy.ts` 171 + 11 个展示组件（47~121）+ `weeklyReportFormat.ts` 33 + `weekly-profile.css` 75 |
| 关键保持 | 错题证据弹窗改用 `defineExpose(open/close)` 维持原重置时机；`viewQuestion` 仍在父级组装 router.push 参数；并发保护变量不外暴露 |
| 已知副作用 | 11 个子组件用 `<style scoped src="../weekly-profile.css">` 共享样式，构建后 CSS 会出现 12 份带不同 scopeId 的规则（体积增加，行为不变），后续可改为全局样式类收敛 |
| 验证 | vue-tsc -b 0 错误；vitest 55 passed（我独立复跑） |
| 提交 | `c844ced` |

## 批次 A 收尾：后端剩余 3 个文件

| 文件 | 改前 | 改后 | 抽出的协作类 | 保持点 | 提交 |
|---|---|---|---|---|---|
| `ClassServiceImpl` | 607 | 415 | `ClassConfiguration` 180（配置保存/成员同步/费用校验，合并两处重复的 id 解析工具）、`ClassScheduling` 77（排课生成） | 5 个 `@Transactional` 方法仍在 Impl；`syncPlan → generatePlan` 自调用顺序不变 | `6424397` |
| `PracticeController` | 587 | 315 | `PracticeUploadHandler` 162、`PracticeResultAssembler` 83、`PracticeCropFiles` 77、`PracticeFailureText` 54 | 24 条 `@*Mapping` 逐条比对一致；`upload` 的事务注解仍在 Controller；未拆多 Controller，避免重复映射风险 | `ec6136d` |
| `BillingService` | 544 | 202 | `BillingEntitlements` 177、`BillingMembers` 156、`BillingPayments` 156 | 16 个依赖类的 public/包内签名不变；`recordPayment`/`grantTrial`/`revokeTrial` 的 `@Transactional` 留在原方法 | `bd495e0` |

测试文件改动说明：`billing` 下 4 个单测仅调整 `new BillingService(...)` 的构造参数以注入新增协作者，断言与用例数未改动（129 passed / 2 skipped 与基线一致）。

### A-6 `Parent.vue` + `SharedReport.vue` + `Parent.spec.ts`（前端）

| 项 | 内容 |
|---|---|
| 改前 | 605 / 622 / 618 行 |
| 改后 | 291 / 300 / 364 + `ParentSections.spec.ts` 178 + `parentReportFixture.ts` 124 + 4 个共享展示组件 + 4 个 composable + `parentReportFormat.ts` 152 |
| 共享复用 | `ReportHero`/`ReportPerformanceSection`/`ReportTrendSection`/`ReportFocusCards`、`parentReportFormat.ts`、`useReportImageExport.ts` 被两个页面同时引用 |
| 断言保护 | 拆分前 95 条 `expect` / 18 个 it → 拆分后 54+41 / 12+6，逐条照搬，无删减 |
| 已知约束保持 | 1080 导出宽、`.exporting`/`.no-export` 临时隐藏还原、radial-gradient 换纯色、720px 下 hero 2×2 与行动卡题号换行，均原样保留 |
| 验证 | vue-tsc -b 0 错误；vitest 55 passed（我独立复跑） |
| 提交 | `de12e53` |

### A-7 `Upload.vue` / `Correct.vue` / `StudyPlan.vue`（前端）

| 文件 | 改前 | 改后 | 新增 |
|---|---|---|---|
| `Upload.vue` | 585 | 124 | `usePracticeUpload.ts` 347、`UploadFormDialog.vue` 193 |
| `Correct.vue` | 559 | 160 | `useGrading.ts` 273、`QuestionCard.vue` 133、`GradingStats.vue` 80 |
| `StudyPlan.vue` | 569 | 143 | `useStudyPlan.ts` 350、`StudyPlanList.vue` 140 |

关键保持：月末回归仍单独按本月最后一周拉 `stage=monthly` 并按「日期:错题:阶段」去重；变式练习先快照 `answeredExercise` 再去重提交；难度与图形数量均 `Number()` 归一；判分弹窗仍用既有 `ManualGradeDialog`。轮询 3 秒间隔、`FormData` 字段顺序未变。
验证：vitest 55 passed（我独立复跑）。
提交：`9ed6594`。

## 批次 D：OCR 服务注释与生产日志（不拆结构）

不拆文件，避免影响已跑通的火山/千问批改链路；只补注释与日志，外部参数、提示词、返回结构、异常类型一律不动。

| 文件 | 改前 | 改后 | 补充内容 | 提交 |
|---|---|---|---|---|
| `ocr_service.py` | 1768 | 1986 | 每页识别开始/完成（页号、题数、耗时）、Seed 无产出告警、千问兜底触发、选项转写与图形描述耗时、子进程识别超时/失败 | `19d5284` |
| `deepseek_correction_service.py` | 987 | 1259 | `_call_deepseek` 成功/超时/HTTP/请求异常四类终态日志、各 stage 耗时、批量分类完成数 | `e02b712` |
| `task/reference_completion.py` | 942 | 1086 | 外部抓取开始/完成（host、字节数、耗时）、http 状态/超时/页面过大告警、本地缓存命中 | `0bf233b` |
| `independent_routes.py` | 922 | 1262 | 阿里云/百炼/百度整页与切片调用耗时、链路分发开始与完成、链路失败告警 | `0d2cf73` |

验证：`py_compile` 四文件全通过；`pytest tests -q` → **220 passed / 1 skipped**（改动前后一致，我独立复跑确认）。
脱敏：日志只记 stage/尺寸/数量/耗时，不打印 API Key、token、base64、完整证件号。

## 提交记录

| 序号 | 提交号 | 范围 | 门禁结果 |
|---|---|---|---|
| 1 | `1524934` | 拆分 WeeklyStudyReport | 后端 129 passed / 2 skipped |
| 2 | `c2ca8d1` | 拆分 CourseScheduleServiceImpl | 后端 129 passed / 2 skipped |
| 3 | `c2de573` | 拆分 admin-web api/exam.ts | vue-tsc 0 错误、vitest 55 passed |
| 4 | `19d5284` | ocr_service 注释 + 日志 | pytest 220 passed / 1 skipped |
| 5 | `e02b712` | deepseek_correction_service 注释 + 日志 | 同上 |
| 6 | `0bf233b` | reference_completion 注释 + 日志 | 同上 |
| 7 | `0d2cf73` | independent_routes 注释 + 日志 | 同上 |
| 8 | `cbd734e` | 拆分 DocumentScanner + layout | vue-tsc 0 错误、vitest 55 passed |
| 9 | `c844ced` | 拆分 WeeklyProfile | 同上 |
| 10 | `6424397` | 拆分 ClassServiceImpl | 后端 129 passed / 2 skipped |
| 11 | `ec6136d` | 拆分 PracticeController | 同上 |
| 12 | `bd495e0` | 拆分 BillingService | 同上 |
| 13 | `de12e53` | 拆分 Parent/SharedReport | vue-tsc 0 错误、vitest 55 passed |
| 14 | `9ed6594` | 拆分 Upload/Correct/StudyPlan | 同上 |
| 15 | `ecbb375` | 拆分 Class/Plan/学生列表/用户管理 | vue-tsc 0 错误、vitest 55 passed |

### A-8 `Class.vue` / `Plan.vue` / `student/List.vue` / `system/user/index.vue`（前端）

| 文件 | 改前 | 改后 | 新增 |
|---|---|---|---|
| `edu/Class.vue` | 545 | 223 | `useClassCourseForm` 279、`useClassList` 45、`useClassOptions` 21、`ClassDetailDialog` 39 |
| `edu/Plan.vue` | 527 | 232 | `usePlanQuery` 151、`usePlanOperations` 137、`usePlanDetail` 40、`planShared.ts` 28 |
| `student/List.vue` | 542 | 265 | `useStudentForm` 127、`useStudentList` 93、`useStudentAssignments` 74、`studentDisplay.ts` 22、`StudentDetailDialog` 30 |
| `system/user/index.vue` | 508 | 203 | `useUserForm` 178、`useUserList` 146 |

关键保持：学生表单仍按 12 个「学段+年级」分组单选；写入仍走原 `studentAdd/studentUpdate/classAddWithDetails`；列表数字字段 `Number()` 归一原样保留；`Plan.vue` 15s 轮询与 `onActivated/onDeactivated` 未变。
验证：vue-tsc -b 0 错误；vitest 55 passed（我独立复跑）。
提交：`ecbb375`。

## 批次 A 完成后的体积状态（实测）

- backend `src/main/java`：**已无 >500 行文件**（拆分前 5 个）。
- admin-web `src`：生产代码仅剩 1 个 >500 行文件 —— `components/documentScanner/useDocumentScanner.ts` 587 行（相机采集与检测状态机强耦合，需浏览器真机回归后再拆）。
- ocr-service：4 个 >1000 行文件按约定**只补注释与日志、不拆结构**，行数因注释增加而上升（见批次 D）。

## 尚未完成（下一轮批次，需单独确认）

1. **批次 B 死代码清理（全量）**：本轮只在拆分过程中清理了确认零引用的成员（`trendStart` 局部变量、`buildClassRecord` 里白查的教师变量、查询层重复的空分页构造、两处重复的 id 解析工具）。全仓逐模块核对未使用类/方法/导出尚未做，前端无 ESLint，需逐模块人工判定。
2. **批次 C 注释补全**：backend 全量已完成（见下方「批次 C」），仅剩 admin-web 其余 composable 未逐一补公共 API 注释。
3. **批次 D 日志（全量）**：后端有日志的类仍为 45 / 387，控制器入口与状态变更日志未覆盖全量；OCR 已按约定补齐关键链路。
4. `useDocumentScanner.ts`（587 行）进一步拆分。
5. `WeeklyProfile` 子组件共享样式导致构建后 CSS 重复 12 份，可改为全局样式收敛。

## 批次 C：后端公共 API 注释补全（2026-12-16 完成）

范围：`backend/src/main/java` 全部 401 个 Java 文件。只加 Javadoc，不改任何代码行。

| 分组 | 覆盖包 | 提交 |
|---|---|---|
| 练习/题库 | practice、question、exercisePaper、exam | `e2f6917`（46 类级 + 164 方法级） |
| 排课/班级/教师 | course、classes、classRecord、courseStudent、teacher、teacherClass、teacherStudent、attendanceRecord | `7ecdf45`（68 类级 + 191 方法级） |
| 框架/收费/看板 | framework、billing、cost、dashboard | `1f6fbb8` |
| 账号/学生/权限 | tenant、auth、user、userRole、role、permissions、student、studentParent、studentUpload、studentAnswer | `cbbd1c2`（1297 行纯注释） |
| 知识库/考试 | knowledgePoint、knowledgeMastery、english、learningFeedback、examActivity、examResult | `39f0a51`（29 类级 + 32 方法级） |
| 收尾 | 剩余 60 个公共方法 + 6 个缺类级注释的类 | `a7d8590` |

最终覆盖率（脚本实测）：

| 指标 | 数值 |
|---|---|
| 顶层类型类级注释 | 384 / 385 = **99%**（唯一例外 `SlowQueryInterceptor` 实际有注释，因 `@Intercepts` 多行注解导致脚本误判） |
| 公共方法注释 | 795 / 811 = **98%**（剩余 16 个为 `main`×2、MyBatis TypeHandler 接口实现×4、简单 getter×7、多行注解误判×3） |
| Javadoc 块总数 | 2509 |

过程中发现并修复的问题（均由我复核发现，未直接采信子代理结论）：

1. 3 处 Javadoc 插入错位：`PracticeResultAssembler`、`PracticeUploadHandler` 把 Javadoc 与方法签名一起插到类体开头（重复签名，必然编译失败）；`SimilarExercises` 把 Javadoc 插在注解之后并重复 `@Service`。已改为「Javadoc 在注解与声明之前」。
2. 8 个文件被插入多余空行（已还原）；9 个文件把旧占位注释（「Mapper」「服务实现类」）改写为有信息量的描述，属改进，已保留并记录。
3. 收尾阶段 3 处方法签名行被误替换（`ManualGrading.submit`、`SimilarExercises.submit`、`TeacherQuestionReview.confirm`），由子代理自查发现并还原。

复核规则（每个分组提交前执行）：`git diff -U0` 新增行除注释行外必须为 0，删除行必须为 0（有意删除的逐条确认）。

顺带清理：删除空且零引用的类 `generator/config.java`；修正 `AiCostOperations` 两处错位注释块；去掉 `AiLearningApplication` 注解与类声明之间的多余空行。

验证：`./mvnw -o test` → **129 passed / 2 skipped**，与基线一致。

## 批次 B：全量死代码扫描与删除（2026-12-16 完成）

判定方法（不引入新工具，全部脚本 + 人工复核）：

1. **后端**：统计每个类型的名称在「其它文件」中的出现次数；再排除框架注解（`@Component/@Service/@Configuration/@RestController/@Aspect/@Mapper/@Entity` 等，这些由容器扫描激活，无需按名引用）与测试类（JUnit 反射发现）；剩余且零引用的才算候选。
2. **前端（无 ESLint）**：按「文件被引用次数 + 导出符号引用次数 + 路由/入口可达性」三重判定；`__tests__/*.spec.ts` 由 vitest glob 收集、`*.d.ts` 由 TypeScript 全局加载，均排除。
3. **误报复核**：`this::method` 方法引用、`Proposal.class` 反射取值、FastAPI 路由装饰器、仅被测试引用的函数，都会让朴素计数误报，逐个人工确认后才动。

### 后端：删除 27 个文件（提交 `a7c4046`）

| 类别 | 数量 | 说明 |
|---|---|---|
| 未使用的 `*Query` 脚手架类 | 19 | 生成器产物，控制器与服务均未使用；仅 `QuestionQuery`/`UserQueryParam` 等 4 个被引用，保留 |
| 空占位类 | 5 | `ResultCode`、`BaseVO`、`BaseDTO`、`SaTokenConfig`、`Knife4jConfig`：无字段、无注解、无引用 |
| 无引用 DTO | 2 | `TenantStatusDTO`（已拆成 4 个独立接口）、`MarkPracticeDTO` |
| 无引用工具类 | 1 | `ImageUtils`（`compressImage`/`toBase64` 均零调用） |

明确保留（扫描初筛会误报）：
- Spring 组件/配置/切面/拦截器（`JdbcAuditAspect`、`PerformanceMonitorAspect`、`SlowQueryInterceptor`、`RedisConfig`、`MybatisPlusConfig`）—— 由容器扫描激活；
- `AiLearningApplication` 启动类、`CodeGenerator` 开发期生成器（有 `main()`，注释已说明用途）；
- 全部测试类；
- `this::summary`、`this::readSnapshot`、`this::order` 方法引用与 `Proposal.class` 反射调用（实测均在使用）。

### 前端：删除 1 个文件 + 16 个函数 + 2 个类型（提交 `3173e35`）

- 文件：`src/components/HelloWorld.vue`（Vite 脚手架残留，全仓零引用），同时清掉 `components.d.ts` 里指向它的陈旧注册行。
- 函数：`tenant.ts` 7 个（`tenantEnable/Disable/Renew/UpgradePackage/GetAdmin/ResetAdminPassword/checkTenantCodeApi`）、`classRecord.ts` 2 个（`recordLeave/recordReschedule`）、`billing.ts` 2 个、`exam/questions.ts` 3 个、`course.ts` 1 个（`settleTeachingPayroll`）、`exam/reports.ts` 1 个（`reportFollowupState`）。
- 类型：`ReviewStatus`、`ReviewTask`（仅被上述被删函数使用）。
- 说明：这些函数对应的后端接口仍在，需要时可按 git 历史恢复；删除前逐个确认「全仓只剩定义处 1 处」。

### 已扫描但判定为「保留」，留待后续清理

| 项 | 数量 | 判定理由 |
|---|---|---|
| 前端导出但无外部引用的 **type/interface** | 83 | 多数在同文件内部使用，属「导出范围过宽」，删 `export` 才有意义；需逐个判断是否为对外契约，风险高于收益 |
| 前端未使用的具名 import | 117 | 纯整洁性问题，建议引入 ESLint（`unused-imports`）后批量处理，避免手工误删模板中使用的导入 |
| OCR 侧候选函数 | 30 | 扫描结果不可靠：FastAPI 路由函数由装饰器注册（`read_root`/`health_live`/`ocr_prices`/`test_ocr` 为误报），部分函数仅被 `tests/` 引用。该链路对接收费接口，本轮**不删除**，列为待人工复核 |

### 验证

- backend：`./mvnw -o test` → **129 passed / 2 skipped**（删除 27 个文件后仍全绿）。
- admin-web：`npx vue-tsc -b` 零错误；`npx vitest run` → **55 passed**。
- 服务端未改动任何接口、SQL、事务；前端未改动任何 URL 与调用参数。

## 批次 B 补充：引入 ESLint 清理未使用 import（2026-12-16 完成）

配置原则：**只启用 `unused-imports/no-unused-imports` 一条规则**，不开启任何代码风格规则。
若开 recommended，一次 `--fix` 会顺手改动大量无关格式，让 diff 无法 review。

| 项 | 内容 |
|---|---|
| 新增 | `admin-web/eslint.config.js`（flat config）：`.vue` 由 `vue-eslint-parser` 接管、`<script>` 交 `typescript-eslint` 解析；`.ts` 直接用 TS 解析器；显式忽略 `dist`、`coverage`、`components.d.ts`、`auto-imports.d.ts` |
| 依赖 | `eslint@9.39.4`、`typescript-eslint@8.76`、`vue-eslint-parser@9.4`、`eslint-plugin-unused-imports@4.4`（`@eslint/js`、`eslint-plugin-vue` 安装后确认配置未用到，已卸载，避免新增无用依赖） |
| 脚本 | `npm run lint` / `npm run lint:fix` |
| 结果 | 全仓仅 **1 处**真实未使用 import（`views/course/Record.vue` 的 `recordStats`），已删除并清掉它带出的无关注释；当前 `eslint src` 为 0 问题 |
| 验证 | `npx vue-tsc -b` 零错误；`npx vitest run` → **55 passed** |
| 提交 | `2a193e4` |

**重要更正**：前一轮扫描报告的「117 个未使用 import」是脚本缺陷导致的误报（把 `import { type X }` 里的 `type X` 当成完整符号名去匹配，导致所有类型导入都被判为未使用）。以 ESLint + `vue-tsc` 的实际结果为准：真正无用的只有 1 处。同理，「83 个导出但无外部引用的 type/interface」也需重新评估，暂不作为删除依据。

**包管理器统一（提交 `ef456c1`）**：仓库此前同时存在 `package-lock.json` 与 `pnpm-lock.yaml`，且全仓无任何地方引用 pnpm（无 `packageManager` 字段、无 `.npmrc`、无 CI/文档脚本引用），已确认 npm 为唯一事实来源后：新增 `"packageManager": "npm@10.9.7"` 到 `package.json`，删除 `pnpm-lock.yaml`。删除前执行 `npm install --package-lock-only` 确认锁文件同步、`npm ls --depth=0` 确认依赖树完整；删除后 `vue-tsc -b` 零错误、`vitest run` 55 passed、`eslint src` 0 问题。

## 批次 B 二次扫描：前端冗余代码（2026-12-16 完成）

修正上一轮的扫描缺陷后重做，三条证据链交叉验证：

1. **导出符号扫描（修正版）**：区分「完全零引用（含本文件）」与「仅本文件内使用」，避免把 `import { type X }` 误判为未使用。
2. **ESLint `no-unused-imports`**：0 问题（import 层面已干净）。
3. **TypeScript 精确检查**：`tsconfig.app.json` 本就开启 `noUnusedLocals`/`noUnusedParameters`，用 `vue-tsc -b --force` 做全量重检（绕过增量缓存），**0 个未使用局部变量/参数**。

结论与处理：

| 类别 | 数量 | 处理 |
|---|---|---|
| 零引用的导出函数/常量 | 0 | 上一轮已清理 16 个 |
| 未使用 import | 0 | 上一轮 ESLint 已清 |
| 未使用的局部变量/参数 | 0 | TS 全量重检无问题 |
| 完全无引用的类型 | 4 | `LoginForm`/`RegisterForm`/`LoginVO`（`src/types/user.ts` 全文件无人 import，整文件删除）；`FigureMode`（`api/aiRuntime.ts`）；`ImageRules`（`views/exam/uploadImageQuality.ts`） |
| 未使用的 catch 绑定 | 2 | `useUserForm.ts` 两处 `catch (error)` → `catch`（TS 不检查 catch 绑定，ESLint 检出） |
| 注释掉的代码块（≥2 行形似代码） | 0 | 无需处理 |

保留并说明：
- 扫描出的 8 个「未被任何文件导入的文件」全部是误报：`vite-env.d.ts`、`types/global.d.ts`（TypeScript 全局加载）与 6 个 `__tests__/*.spec.ts`（vitest glob 收集）。
- **51 个「导出但仅本文件内使用的 type/interface」**：属导出范围过宽，不是死代码（删 `export` 才有效）。建议后续单独做一次「收敛导出面」的提交，不要混在本次清理里。

验证：`npx eslint src` 0 问题；`npx vue-tsc -b --force` 0 错误；`npx vitest run` 55 passed。提交 `9e6e831`。

## 批次 D 补充：后端业务状态变更日志（2026-12-16 完成）

说明：请求级日志（[请求开始]/[请求完成]/[慢请求]/[请求异常] + traceId/userId/tenantId MDC）已由
`framework/filter/RequestTraceFilter` 统一覆盖，本轮只补「业务状态变更」这一类无法由请求日志表达的日志。

| 文件 | 覆盖方法 |
|---|---|
| `billing/BillingService.java` | savePolicy、setExempt、grantTrial、revokeTrial、recordPayment |
| `billing/RechargeService.java` | 学生/机构充值提交、审核通过/驳回、重复审核幂等跳过（warn） |
| `billing/CooperationService.java` | 合作模式变更、返点结算、开通与幂等跳过（warn） |
| `tenant/service/impl/TenantServiceImpl.java` | 容量调整 |
| `classes/service/impl/ClassServiceImpl.java` | 建班（新建/复用更新）、改班、简单建班、生成排课 |
| `user/service/impl/UserServiceImpl.java` | 改用户与角色（原值→新值）、改密码（仅 userId） |
| `student/service/impl/StudentServiceImpl.java` | 新增/更新/删除学生、重置密码 |
| `practice/service/impl/PracticeServiceImpl.java` | 练习受理（practiceId/userId/图片数） |

脱敏口径：只打 userId/tenantId/orderId/targetId/classId 等主键与金额、月数、状态，不输出手机号、身份证号、密码、token。

验证：`./mvnw -o test` → 129 passed / 2 skipped；`git diff` 仅新增日志行（+60/-4，删除行均为原有日志补字段）。
提交：`77fa5cd`、`819b9a6`、`b6604e3`。

未覆盖：练习的 `rerun/cancel/stop` 状态流转在 `practice/service/PracticeOperations.java`，不在本轮文件范围，留待下轮。

## 批次 C 补充：前端 composable / store / api 公共 API 注释（2026-12-16 完成）

范围：19 个文件（模板扫描与批改、排课班级、学生用户、报告、导航、store、api/user），补文件头 TSDoc、
导出函数 `@param/@returns/@example`、导出 type/interface 逐字段说明，共 +1172 行 / −39 行（删除行均为单行注释改写为 TSDoc 块）。

验证：`vue-tsc -b --force` 0 错误；`vitest run` 6 files / 55 passed。提交：`8e74644`、`9189ba2`、`942340b`。

## 批次 A 收尾：周报重复 CSS 收敛（2026-12-16 完成）

问题：`weekly-profile.css`（75 行）被 11 个子组件各自以 scoped 方式引入，构建产物里同一段样式重复 11 份。

处理：
1. 新建 `views/report/weekly-profile.scss`，全部规则收敛在 `.weekly-profile-root` 之下（`:deep()` 改为普通后代选择器）；
2. `WeeklyProfile.vue` 以非 scoped 方式 `@use` 引入一次，根节点追加 `weekly-profile-root` 类；
3. 删除 11 个子组件的 import 与旧 css 文件。

实测：`WeeklyProfile` chunk 的 CSS 由 77,044 B 降到 8,001 B；`accuracy-figure` 由 22 次降到 2 次，`data-outcome` 由 110 次降到 10 次。

**过程中发现并修复的回归**：`profile` / `role-workspace` 与根元素是同一节点，SCSS 直接嵌套会编译成后代选择器，
导致 `.profile` 的 padding/gap 与 9 条 `.role-workspace` 变体规则全部失效。改为 `&.profile` / `&.role-workspace` 复合写法后
产物为 `.weekly-profile-root.profile{...}`、`.weekly-profile-root.role-workspace .panel{...}`，与原 scoped 语义一致。

验证：`vue-tsc -b --force` 0 错误；`vitest run` 55 passed；`vite build` 成功。
提交：`c34b388`（收敛）、`e5f715e`（修正根节点选择器）。

遗留：**未做浏览器视觉回归**（本机没有可用的登录凭据与自动化截图流程），等价性由「75 条规则逐条映射 + 产物选择器核对」保证。

## 批次 D 补充二：练习操作日志（2026-12-16 完成）

`practice/service/PracticeOperations.java` 补 `@Slf4j` 与 4 处状态变更日志：

| 位置 | 级别 | 内容 |
|---|---|---|
| `enqueue` 受理成功 | info | practiceId / questionId（空=整卷）/ tenantId / userId |
| `enqueue` 被拒绝 | debug | 权限或状态不满足时记录，不打 info 以避免刷屏 |
| `cancel` 停止批改 | info | practiceId / tenantId / userId |
| `delete` 删除前停止 | info | practiceId / userId |
| `delete` 删除完成 | info | practiceId / tenantId / userId |

验证：`./mvnw -o test` → 129 passed / 2 skipped；`git diff` 为 +8 行纯日志。提交：`3ee4dc4`。

## useDocumentScanner 拆分后的浏览器回归（2026-12-16 完成）

验证方式：注册一个临时学生账号（13500001009，已清理），登录后进入「智能批改 → 新建批改」，操作
`UploadFormDialog` 中的 `DocumentScanner`（相机状态机 + `scanImage` / `paperGeometry` / `inkBounds` 模块的调用链）。

| 检查项 | 结果 |
|---|---|
| 上传弹窗打开、两个扫描入口（试卷/答题卡）渲染 | 通过 |
| 扫描器挂载：`.scanner.scanner-live`、`<video>` 元素创建、模式切换「单页/多页」状态可切换 | 通过 |
| 相机启动 | **受环境限制**：无头浏览器无摄像头，`getUserMedia` 既不 resolve 也不 reject，界面停在「正在打开后置摄像头…」 |
| 无摄像头时的错误兜底文案 | 代码存在完整分支（NotAllowed/NotFound/NotReadable/Overconstrained/Security），但仅在 promise 被 reject 时触发；promise 挂起时无超时兜底 |
| 拖拽/点击上传图片（`scanImage` 等模块链路） | 通过：列表出现页码条目、「已选择 N 张试卷图片」计数更新、预览/上移/下移按钮可用 |
| 控制台错误 | 0 |

**发现的异常（判定为自动化注入伪影，非本次拆分回归）**：自动化上传 1 个文件后，`el-upload` 的 `fileList`
出现 2 条不同 uid 的条目。依据：`v-model:file-list` + `:auto-upload="false"` 写法与拆分前
`Upload.vue`（`git show 9ed6594^`）完全一致，且 `UploadFormDialog` 没有任何 watch/on-change 追加逻辑；
自动化工具同时触发 input change 与 drag-drop 时会把同一文件加入两次。真机点击选择文件需再确认。

**产品建议（未改动代码，待确认）**：给 `getUserMedia`/`video.play()` 加超时兜底（例如 6~8 秒），
超时后走「用系统相机拍照」或相册兜底，避免个别机型卡在「正在打开后置摄像头…」。

验证后已清理临时账号（`t_user` / `t_student_info` / `t_user_role` 均归零）。

## 扫描器相机超时兜底（2026-12-16 完成）

上一轮回归发现：无头环境/个别机型里 `getUserMedia` 既不 resolve 也不 reject，界面一直停在
「正在打开后置摄像头…」，只能靠用户手动返回。

改动：
1. 新增 `components/documentScanner/withTimeout.ts`：限时 Promise，超时抛 `name` 可指定的错误；
   超时后才返回的结果会被丢弃，并通过 `discard` 回收（用于停止迟到的媒体流，避免摄像头指示灯常亮）。
2. `useDocumentScanner.ts`：`getUserMedia` 与 `video.play()` 都套上 `CAMERA_OPEN_TIMEOUT_MS = 8000`，
   新增 `CameraTimeout` 文案「相机启动超时…请点重试，或先拍照再裁边和校正」。

验证：
- `withTimeout.spec.ts` 4 例：正常透传、挂起超时、迟到结果回收、原错误优先。
- `vue-tsc -b --force` 0 错误；`vitest run` **59 passed**（原 55 + 新增 4）。
- 浏览器实测（临时注册学生 13500001010，已清理）：点「拍照扫描」后 2 秒仍是「正在打开后置摄像头…」，
  8 秒后自动切换为超时提示并出现「重试 / 相册」入口。

## 扫描器找边帧读取拆分（2026-12-16 完成）

`useDocumentScanner.ts`（721 行）的 `readFrame` 里混着「取帧 → 三级回退找边 → 四角归一化 → 诊断上报」四件事，
先把纯计算部分抽成 `components/documentScanner/paperFrame.ts`：

- `readPaperFrame(source, width, height, target, frame?)` 返回 `{ corners, kind, contrast }`，无状态、不读写模块变量；
  `kind` 记录命中来源（`area-outline` / `line-outline` / `ink-outline` / `none`），供调用方决定诊断字段。
- `useDocumentScanner.readFrame` 只保留两处状态副作用：字迹框路径切换时 `stability.reset()`、相机帧 1450ms 节流上报诊断；
  返回结构、日志字段顺序、45% / 55% 找边边界与原实现一致。

验证：
- 新增 `paperFrame.spec.ts` 7 例：整页映射、左/右半页边界与反算、贴边结果丢弃、照片不用字迹框、相机帧对比度、取景裁剪。
- `vue-tsc -b --force` 0 错误；`vitest run` **66 passed**（原 59 + 新增 7）。
- 浏览器实测（临时注册学生 17700000009，已清理）：`/exam/record → 新建批改 → 拍照扫描` 能打开扫描器，
  8 秒后出现相机超时提示与「重试 / 相册」入口，控制台 0 错误。
- **未验证**：真机实时取景与自动找边、相册入口的实际选图（扫描器的相册/拍照 input 为 `hidden`，自动化工具无法定位，
  相机也不可用），需真机复验。
