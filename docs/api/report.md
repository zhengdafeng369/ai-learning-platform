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
