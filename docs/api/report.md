# 报告

本文覆盖每周学情、班级试卷报告、家长报告分享与导出，以及家长回执。

## 每周学情

### 每周学情的学科概况

`GET /api/practice/weekly-study` 的响应增加 `subjectResults`，每项包含 `subject`、`graded`、`correct`、`blank` 和 `review`。统计范围与请求的学生、学科和周次一致。学科正确率取 `correct / graded`，未作答和未判定题按原周报口径统计。单科知识点与错题依据继续使用 `points`。

周学情报告同时返回 `baseline`，把裸正确率挂到三根参照上：`currentRate`（本期有效题正确率，取 `correct / (graded + blank)`）、`previousRate`（上一周期，同口径）、`classRate`（同班同周期均值，按该学生所在班级全部学生的有效作答聚合）、`classSize`（参与统计的班级人数）、`targetRate`（阶段目标，当前固定为 80）、`hasClassData`（前端据此决定是否展示班均）。学生没有班级、班级参与人数少于 3 人或当期无法聚合时，`classRate`、`classSize` 为 `null` 且 `hasClassData` 为 `false`；无有效作答时 `currentRate`、`previousRate` 为 `null`。分享页与 PDF 使用同一份 `baseline`。

单科请求（指定 `subject`）还返回 `histories` 和 `paperMaps`。例如 `GET /api/practice/weekly-study?subject=JHighSchool_Math&week=2026-11-23`。每条知识点历史包括六周计数、最近 40 条逐题观察、最近 20 次状态变化及诊断依据。变化里可包含距首次观察到答错的天数。试卷作答地图包含已有逐题记录及卷尾空白提示。逐题状态为 `correct`、`wrong`、`blank` 或 `uncertain`，通过 `practiceId` 和 `questionId` 定位原题。两道不同题连续给出同向结果才改变掌握状态，重复题按题目 ID 或去除空白后完全相同的题面识别。关联新题沿用 `t_similar_written_review`，需先执行已有 `sql/add_similar_written_review.sql`。

### 周报分组与掌握点

周报返回题目复杂度分组 `complexityResults`、题目难度分组 `difficultyResults`（`level` 1 简单、2 中等、3 困难，0 为未标注；每档含 `graded`、`correct`、`blank`、`review`）和可追溯的复习自查记录 `reviewEvidence`。上课记录通过 `PUT /api/class-record/{id}/absent` 登记缺勤，缺勤状态为 6。

`GET /api/practice/weekly-study` 新增 `masteryPoints`：近 30 天出现答错、空白或未判定记录的知识点全量列出，按「未掌握 → 遗忘 → 待巩固 → 粗心 → 已掌握 → 待评估」排序，同一状态按最近错误时间倒序。每项包含 `id`、`name`、`subject`、`status`、`flag`（`粗心` 时非空）、`trend`（本期 30 天与上一 30 天的加权正确率对比，`↑/→/↓`）、`rate`（加权正确率百分数）、`sampleCount`、`recentCount`、`recentCorrect`（近 10 次）、`lastWrongAt`、`lastCause`、`causes`（错因分布）和 `evidence`（最多 10 道错题，可复用错题集查询）。

状态按近 180 天作答计算：`w = exp(-Δ天 / 60)`，加权正确率 `p = Σw·s / Σw`；样本少于 2 次为「待评估」，`p < 0.6` 为「未掌握」，`0.6 ≤ p < 0.85` 为「待巩固」，`p ≥ 0.85` 且最近一次答对为「已掌握」。`p ≥ 0.85` 但最近一次答错时，距统计截止日不足 14 天标记 `flag=粗心`（状态仍为已掌握），14 至 45 天为「待巩固」，45 天以上为「遗忘」。最近错因为「概念不清」时状态降一档。阈值可在 `application.yml` 的 `practice.mastery` 覆盖：`window-days`、`decay-days`、`min-samples`、`weak-rate`、`mastered-rate`、`careless-days`（默认 14）、`forget-days`（默认 45）。

批改写回的 `error_reason` 统一以固定标签开头：`【计算错误】【概念不清】【步骤缺失】【审题错误】【未作答】`，前端按标签展示错因分类与颜色。

`weekly-study` 的 `causes[].name` 与上述固定标签保持一致（另有 `其他`、`未归类`）；旧数据按 `error_type` 关键词归一。人工改判提交的错因若没有标签，服务端会自动补上可归类的标签并同步 `error_type`，人工改判只更新知识点名称时会保留原有掌握情况、小问证据和应用复杂度。

### 统计周期与计划

`GET /api/practice/weekly-study` 支持 `period=week|month|quarter`，默认 `week`。`week` 继续接收 ISO 日期，作为统计周期内的任意一天。`current.from` 和 `current.to` 为实际统计边界。响应中的 `pointTrends` 按规范知识点 ID 汇总逐题证据，包含练习完成时间、来源小问、作答表现、依据和该知识点的应用复杂度。每档整题正确率的分母为 `graded + blank`。学习计划接口沿用周口径。

学情接口 `GET /api/practice/weekly-study` 返回 `latestAnswerDate`，表示当前学科筛选下、统计期结束日及之前最近一份有逐题作答记录的考试或练习日期。没有符合条件的记录时为 `null`。页面在默认本期无作答时可据此打开最近有记录的周期。

`GET /api/practice/weekly-study/plan` 读取缓存计划或返回规则计划。`POST` 显式生成 AI 计划，并在缓存未命中时占用目标机构额度。学情报告增加 `reviewActivity`。学生本人使用 `GET /api/practice/review/progress` 读取进度，使用 `POST` 保存一次复习记录，每个考点每天只保存一次。复习记录包括原题关联及作答或自评结果。

### 英语学科画像

全科报告（不传 `subject`）与英语科目报告返回 `englishProfile`，包含 `level`（`weak`/`middle`/`advanced`/`unknown`）、`confidence`（`high`/`medium`/`low`）、分题型 `typeRates`、分难度 `difficultyCurve`、知识点稳定度 `stability`（`steady`/`unstable`/`insufficient`）、稳定度口径 `stabilityScope`、样本量 `sample`（`graded` 有效作答、`wrong` 错题）、错误密度 `errorDensity` 与归类口径 `tagSource`。统计只取 `t_practice.subject` 为 `JHighSchool_English`、`SHighSchool_English` 的作答，并按 `tenant_id` 与 `student_code` 限定到当前学生。

口径分两层：`typeRates`、`difficultyCurve`、`sample`、`level`、`confidence`、`errorDensity` 均限定在报告周期内，区间与同一响应的 `current.from`、`current.to` 完全一致（全科报告与英语单科报告同口径，`typeRates` 的 `graded` 之和等于 `subjectResults` 中英语的 `graded`；`difficultyCurve` 只统计难度已确证的作答，`difficulty = 1` 且 `cognitive_complexity` 为空的题视为未标注，不计入曲线，因此其 `graded` 之和可能小于 `subjectResults`）；`stability` 基于历史最近 5 次作答、跨周期累计，口径由 `stabilityScope: "history"` 标明。`rate = correct / (graded + blank)` 取整。

`errorDensity` 只统计周期内英语错题（`graded = 1` 且答错的作答，与 `sample.wrong` 同源），把 `t_student_answer.error_reason` 按关键词规则归到六类：`spelling`、`morphology`、`collocation`、`pos`、`semantics`、`unknown`。`tagged` 为归纳出类别的错题数（不含 `unknown`），`untagged` 为错因为空或未命中的错题数，两者之和等于 `sample.wrong`；`counts` 为六类各自的条数。`vocabBlock = (spelling + semantics) / tagged`、`morphWeak = morphology / tagged`、`collocWeak = collocation / tagged`，四舍五入取整百分比，`tagged < 3` 时三项均为 `null`（样本不足只给方向、不给百分比，也不下发 0% 的结论）；`tagSource` 当前固定为 `error_reason`，表示口径来自既有错因文本的规则映射，接入模型归因后改为 `model`。注意：当前库中多数英语错因是批改流水线模板文本（`【审题错误】…相关步骤出现偏差`），规则会把它们记为 `unknown`，因此 `tagged` 普遍偏小。

指定非英语 `subject` 时该字段不输出（响应中不出现该键），与其它字段的序列化行为无关。难度为 1 且认知复杂度（`t_question.cognitive_complexity`）为空的题按未标注处理，不参与 `difficultyCurve` 与分档判定：历史入库语句未带 `difficulty` 列时会命中列默认值 1，与真实简单题无法区分，计入会把默认值当成简单题拉低正确率。判定规则：周期内有效作答少于 8 题为 `unknown`；任一难度档（1/2/3）样本不足 3 题也为 `unknown`，不下结论；否则简单题（难度 1）正确率低于 70% 为 `weak`，中档题（难度 2）正确率不低于 90% 为 `advanced`，其余为 `middle`。`confidence` 在周期内有效作答不少于 30 题且三个难度都有样本时为 `high`，不少于 8 题时为 `medium`，否则为 `low`。稳定度按每个知识点最近 5 次有效作答的对错序列统计，少于 3 次记 `insufficient`，全对或全错记 `steady`，其余记 `unstable`。

### 全学科分层画像

全学科通用字段 `levelProfile`，结构与英语画像同名的部分保持一致：`level`、`confidence`、分题型 `typeRates`、分难度 `difficultyCurve`、知识点稳定度 `stability`（`stable` / `unstable` / `insufficient` 三个计数）、稳定度口径 `stabilityScope`（固定 `history`）、样本量 `sample`（`graded` 有效作答、`wrong` 错题）、实际生效阈值 `thresholds`，以及本次参与聚合的学科编码 `subjects`。

与 `englishProfile` 的分工是「通用」与「英语专属」：分档、置信度、知识点稳定度是各学科通用能力，统一放在 `levelProfile`；词汇阻塞度、作文批改等英语独有的信号仍只放在 `englishProfile`，不进入通用字段。两个字段各自独立取数，所以全科报告下 `levelProfile` 是白名单内全部学科的聚合口径，`englishProfile` 仍是英语单科口径，两者的 `level` 不保证相同（单科样本不足时 `englishProfile.level` 可能是 `unknown`，而全科聚合有结论）。

`rate` 沿用英语画像的同一公式 `correct / (graded + blank)`，即空白作答计入分母但不算有效作答，所以 `correct / graded` 会高于 `rate`（实测某题型 `graded` 52、`correct` 45，`rate` 为 80 而非 87）。

学科口径：不传 `subject` 时按配置的学科白名单聚合；传 `subject` 时只取该学科；学科不在白名单内时该字段不输出（响应中不出现该键），避免把演示或未知学科算进全科结论。白名单默认 `JHighSchool_English`、`SHighSchool_English`、`SHighSchool_Math`、`SHighSchool_Chinese`。

阈值与判定线可配置，默认值即上节英语口径（8 题起评、单难度 3 题、30 题高置信、简单题低于 70% 判弱、中档题不低于 90% 判进阶）。配置项位于 `practice.level-profile.*`：`min-valid`、`min-level-samples`、`high-confidence-sample`、`weak-rate-below`、`advanced-rate-at-least`、`stability-window`、`stability-min`、`subjects`（逗号分隔）与 `overrides`。`overrides` 用于按学科改判定线，格式 `学科=简单题下限/中档题下限`，多个用逗号分隔，例如 `SHighSchool_Chinese=78/93`；未配置的学科回退默认值，样本门槛不随学科变化。下发的 `thresholds` 就是本次判定实际生效的值，便于前端解释口径与事后对账。

实测（`GET /api/public/report/code/246810`，全科）：`level` 为 `middle`、`confidence` 为 `high`、`sample.graded` 为 76、`subjects` 为四个学科，同一响应里 `englishProfile.level` 为 `unknown`（英语单科难度样本不足），其余既有字段数值未变。

样本口径提醒：`sample.graded` 与 `typeRates`、`difficultyCurve` 一样，只统计「已交卷（`finish_time` 非空）且能关联到有效题目」的作答，并按三态归一剔除空白与未判定，与 `englishProfile` 同源；`current.graded` 与 `subjectResults[].graded` 走报告主链路，不要求 `finish_time` 非空，因此两者的数字可能不相等（实测同一响应为 76 与 144），比较时以各自口径为准，不要相互校验。

## 班级试卷报告

`GET /api/practice/assignments/report` 返回最近 100 份已发布班级试卷的真实交卷和作答统计，支持 `className` 模糊搜索。超级管理员查看全平台，机构管理员限本机构。学生试卷列表增加 `practiceStatus`。已交卷的批改失败后可上传补传图，系统保留首次提交时间和旧批改记录，班级试卷指向新任务。

## 家长报告分享与 PDF 导出

家长有两种免登录查看报告的方式：分享链接（无状态 token）与 6 位访问码。

**POST `/api/practice/report-share`** 签发分享链接，需要登录。参数 `studentId`（缺省为当前账号）、`week`（ISO 日期）、`period`（`week`/`month`/`quarter`）、`subject`、`days`（默认 7，超出 1–90 会被夹到边界）。只能签发自己可读的学生，跨机构返回「无权查看该学生」。

```json
{ "token": "…", "path": "/report/share?token=…", "expireDays": 30 }
```

**GET `/api/public/report/{token}`** 免登录读取报告，返回 `studentName`、`period` 与完整 `report`（结构与 `GET /api/practice/weekly-study` 一致，含 `baseline`、`subjectResults`、`weeklyTrend`）。

**GET `/api/public/report/{token}/pdf`** 返回 `application/pdf`，由服务端渲染，内容与网页报告一致。token 过期或被篡改时统一提示重新生成。

**POST `/api/practice/report-code`** 生成 6 位数字访问码，需要登录。参数 `studentId`、`subject`、`period`（默认 `month`）。访问码落库到 `t_report_access_code`，可按 `status` 停用。

**GET `/api/public/report/code/{code}`** 与 **GET `/api/public/report/code/{code}/pdf`** 的响应与 token 版本一致，仅凭据不同；访问码不存在或已停用时统一返回「访问凭证无效或已过期」，PDF 返回 404。公开入口按 IP 限流：JSON 入口超限返回业务失败「尝试次数过多，请稍后再试」，PDF 入口直接返回 HTTP 429。

家长入口页为 `/report/access`，可粘贴完整分享链接或输入访问码。

## 家长报告回执

家长用报告访问码或分享链接免登录登记「已读 / 家庭约定 / 回顾结果」，教师端可读取同一份回执。学生、机构和周期一律由凭据解析，请求不接受 `studentId`。周期标识 `periodKey` 形如 `2026-12-01|2026-12-15|month`，与 `GET /api/practice/weekly-study` 的 `current.from`、`current.to` 同源（周为自然周、月为自然月、季为自然季，结束日不晚于今天）。

**POST `/api/public/report/followup`** 写回执，请求体：

```json
{ "kind": "code", "credential": "246810", "event": "view", "text": "", "result": "" }
```

| 字段 | 说明 |
|---|---|
| `kind` | `code` 使用 6 位访问码（须有效），`token` 使用 `POST /api/practice/report-share` 签发的分享链接 token |
| `event` | `view` 已读、`action` 家庭约定、`review` 回顾结果 |
| `text` | `action`/`review` 的说明，最多 200 字，超长截断并去除 HTML 标签与控制字符 |
| `result` | 仅 `review` 使用，取值 `done`/`partial`/`none`，其他值按 `none` |

`view` 同一 `periodKey` 同一自然日只累加一次（按 `view_date` 判断），`viewCount` 为累计查看天数；`action` 与 `review` 为覆盖写，同一周期每天各最多 5 次，超出静默忽略并返回当前状态。

**GET `/api/public/report/followup?kind=&credential=`** 返回当前回执状态。

**GET `/api/public/report/followup/history?kind=&credential=&limit=&subject=`** 返回该生近 N 条回执（`limit` 默认 8、上限 20），按周期起始日倒序，只包含「已读 / 约定 / 回顾」至少一项非空的行。`subject` 可选，按学科编码过滤。`summary` 汇总 `periods`、`viewed`、`actioned`、`reviewed` 和 `doneRate`（回顾结果为 `done` 的占比，分母是已回顾条数；无回顾时为 `null`），`windowDays` 为最早一条的周期起始日到当天的天数。

**GET `/api/practice/report-followup?studentId=&period=&week=&subject=`** 教师端读取同一份回执，需要登录。鉴权与 `GET /api/practice/weekly-study` 相同：只能查看自己可读的学生，跨机构返回「无权查看该学生」。`period` 默认 `week`，可取 `week`/`month`/`quarter`。

状态响应（数字按全局配置序列化为字符串）：

```json
{ "code": 200, "data": {
  "viewedAt": "2026-12-15 21:04", "viewCount": "3",
  "action": { "text": "每天 2 道分数题", "at": "2026-12-15 21:05" },
  "review": { "result": "partial", "text": "坚持了 3 天", "at": "2026-12-16 21:10" },
  "periodKey": "2026-12-01|2026-12-15|month", "periodLabel": "2026-12-01 至 2026-12-15",
  "subject": "", "subjectName": "全科"
} }
```

`history` 另含 `studentName`、`windowDays`、`summary` 和 `items[]`，`items` 元素与上面结构相同。响应不返回主键、来源地址摘要和机构编号。

错误码：凭据无效、已停用或 token 过期统一返回业务码 `500` 与「凭证无效或已失效，请让老师重新生成」，不区分具体原因；读接口每 IP 每分钟 20 次、写接口 10 次，超限返回 HTTP `429` 与 `{"code":429,"msg":"操作过于频繁，请稍后再试"}`；同一 IP 连续 10 次凭据校验失败后冷却 10 分钟，冷却期内同样返回 429；`event` 取值非法返回业务码 `400`「回执类型不正确」。
