# 练习与批改

本文覆盖练习上传与重跑、批改详情、人工判分与教师复核、识别反馈、题库与错题，以及火山引擎 OCR 上线配置。

## 练习上传与重跑

下列路径使用 Java 服务地址和登录令牌。返回的练习 ID 可用于后续查询。

| 方法与路径 | 用途 |
| --- | --- |
| `POST /api/practice/upload` | 表单必填 `title`、`subject`、`paperFiles`，可选 `answerFiles`、`assignmentId`。试卷和答题卡不限张数 |
| `GET /api/practice/result/{practiceId}` | 查看练习结果。状态 0 为待处理、1 为处理中、2 为已完成、3 为失败。完成后仍需检查失败页和待核分数 |
| `POST /api/practice/{id}/rerun` | 请求体 `{}` 为整卷重跑，`{"questionId":456}` 为单题重跑。受理后以原练习 ID 查询进度 |
| `GET /api/practice/{practiceId}/questions/{questionId}/crop` | 读取有权限访问的题目切片 |
| `GET /api/practice/{practiceId}/original-images` | 按批改记录读取权限返回原图页 ID、类型及顺序，适用于各批改状态 |
| `GET /api/practice/{practiceId}/original-images/{imageId}` | 返回该记录中的单页图片二进制，越权、图片不属于该记录或文件缺失时返回 404 |
| `POST /api/practice/{practiceId}/manual-grading/{questionId}` | 授权人员提交逐题人工判分 |

整卷上传支持 JPG、PNG 和 BMP，单张最多 5 MB，单次请求默认最多 100 MB。试卷和答题卡不限张数。Java 在保存或预占额度前校验所有图片的实际格式、解码与尺寸（短边至少 160 像素，总像素不超过 3200 万）。旧记录仍可读取已保存的 WebP 原图。

上传单张图片默认上限 5 MB（`UPLOAD_MAX_FILE_SIZE_MB`，Java 与 ocr-service 同名同值），整批请求默认上限 100 MB。超限返回 HTTP 413，提示说明超限范围和实际限制。multipart 单文件上限由 `UPLOAD_MAX_FILE_SIZE` 控制（默认 20 MB），布置作业的 PDF/Word 解析接口用满该上限；图片的 5 MB 校验在 Java 业务层完成，返回 HTTP 400。调大图片上限时需同步前端 `paperImageRules.maxMb`、扫描仪压缩阈值，并保证不超过 multipart 单文件上限。

上传及重跑受理后由 Python worker 异步处理。重跑要求练习已完成或失败，并检查权限。单题重跑还需要题目关联到该练习并有切片信息。

学生上传（包括首页/记录页入口）不再支持不绑定作业的自由上传：必须从待完成的班级作业进入并提交 `assignmentId`。服务端在保存文件前先检查该生是否存在可提交或可补传的已发布作业；没有待完成作业直接拒绝，存在时也只会放行对应 `assignmentId` 的待完成作业（仍需先认领，截止后不能首次提交）。教师、机构管理员和平台账号的普通试卷上传不受此限制。

```bash
curl -fsS http://127.0.0.1:8080/api/practice/upload \
  -H "Authorization: Bearer ${TOKEN}" \
  -F 'title=初中数学测试' \
  -F 'subject=JHighSchool_Math' \
  -F 'paperFiles=@sample-paper.jpg'
```

`POST /api/practice/upload` 的 multipart 字段 `examTime` 接收北京时间 ISO 本地日期时间，例如 `2026-12-07T09:30:00`。上传页面要求填写。服务端拒绝未来时间，旧客户端省略时仍可上传。周、月、季度学情报告按考试时间归属，未记录考试时间时使用练习完成时间。

## 布置作业（教师 / 机构管理员）

教师与机构管理员可以在班级列表直接上传原生 PDF / Word 布置作业，学生认领后打印、拍照提交。接口都在 `/api/practice/assignments` 下。

| 接口 | 说明 |
| --- | --- |
| `POST /parse-document` | multipart `file`（.pdf/.docx，≤20MB）。调 ocr-service 切分为「大题 → 材料 → 小问」，返回 `[{title,material,questions:[...]}]`，不落库。大题按「第X部分/第X节」切分，阅读理解再按 A–D 篇拆分；正文中带空格的题号（完形、语法填空、七选五）会反向生成小问并把所在句作为题干，材料放在大题上。文字层只有水印的图片型 PDF 会逐页走切题路由（本地 Qwen+PaddleOCR 优先、失败回落火山；≤20 页，前端超时 10 分钟，反向代理读超时 ≥600s）。返回题目带 `number_key`、`scope_path`、`scope_key`、`question_key`、`type_source`、`sub_questions` 等共享题号/题型结构；发布时保留印刷题号和 `questionKey`。加密 PDF、超页数返回 400 并说明原因；未识别到题目返回 400，提示改用拍照上传 |
| `POST /document` | 参数 `title`、`classId`，可选 `subject`、`dueAt`（ISO）、`sourceName`；请求体是大题数组 `[{title,material,questions:[{no,type,stem,choices,answer,score,questionKey}]}]`。`no` 是试卷印刷题号（前端发布时保留原值，不按数组位置重排）；服务端在草稿 `exercise.number` 保存它，`questionKey` 保存分层唯一键，供批改时按印刷题号/唯一键、再按题干匹配发布卷。题型支持 `选择题`、`填空题`、`判断题`、`计算题`、`解答题`、`作文题`；服务端校验题干非空、选择题 2–7 个选项、分值大于 0；`answer` 可留空（学生版试卷通常不含答案），空答案的题在批改时自动求解选项或转人工判分。大题标题与材料随题目存入草稿，学生打印时按「材料 + 小问」排版 |
| `POST /{id}/claim` | 学生认领作业，写入 `t_class_paper_submission.claimed_at`，返回认领时间；认领是提交的前置条件 |
| `GET /{id}/submissions` | 返回 `claimedAt` 与 `submittedAt`，教师据此监督认领与交卷 |

未认领直接调用 `POST /api/practice/upload` 提交会返回「请先在作业列表点『认领』再提交」。学生没有待完成作业时上传返回「当前没有待完成的作业，无法上传」；不是待完成状态的指定作业返回「这份作业不是待完成状态，无法上传」。

可见范围：机构管理员可看到本机构全部班级与作业；教师可见本人创建的作业（含草稿）以及本班已发布的作业，其他教师布置且不属于本人任教班级的作业不可见；学生只看到名单内已发布给自己的作业。由作业交卷产生的练习/批改结果（列表、详情、原图、切片、人工判分等相关入口）只有平台/机构管理员、交卷学生本人、布置该作业的教师以及目标班级的有效班主任/助教可见，其他教师不可见。

发布时会写入一条 `audience=STUDENT` 的站内通知，`t_class_paper_notice_target` 按名单逐个挂学生，未在名单内的学生看不到（不会给全机构学生刷屏）。学生交卷后写入一条教师通知，并通过 `t_system_notice_staff_target` 只挂该作业的责任老师，其他老师看不到；责任老师是管理员时受众按 `ADMIN` 处理。通知写入失败只记日志，不影响交卷本身。

`t_class_paper_notice_target` 的主键为 `(notice_id, student_id)`，因此一条通知可以挂多名学生；`t_system_notice_staff_target` 主键为 `(notice_id, user_id)`，通知列表与已读接口都会排除「目标不是我」的通知。

## 批改状态与结算

学生班级试卷列表的 `practicePartial` 表示已完成处理但部分题目或页面仍无法判定。新批改中整卷无法判定时返回失败状态并保留逐题诊断，班级交卷可补传。同类解答题正在处理时，重复请求提示稍后查看，已完成的重复请求返回原练习编号。

批改实时通知的轮询间隔为 5 秒；套餐用量仅固化已得到明确判定的完整批改。单题重跑未确认题目身份时，练习仍可显示已完成的旧结果，并通过 `errorMsg` 提供本次失败原因。

练习重跑和识别反馈需要可用的批改套餐额度。人工补判使整卷满足结算条件时，同步校验并固化额度。余额不足时操作失败并保留此前结果。

上传、重跑或人工补判依赖的结算视图不可用时，接口返回「批改服务尚未就绪，请稍后重试」，本次操作回滚。

批改实时连接在暂时无法读取认证依赖时返回 WebSocket 服务器错误关闭码。认证或权限未通过仍返回策略拒绝关闭码。

首次整卷识别已经写入题目和作答、但所有题均待定时，具备原有权限的人工判分人员也可逐题处理。最后一道题获得明确判定后，整卷转为完成，套餐仍按共享结算视图检查。

举一反三书面判定结果不属于人工判分入口。人工判分页列表、图片和提交均执行该限制。

## 批改详情

批改详情的 `correctRate` 只统计已有明确对错或确认空白的题。全部待定时返回 `null`。历史作答若缺少判定状态但有明确正误，仍参与统计。

批改结果接口 `GET /api/practice/result/{practiceId}` 的 `questions` 同时提供题型代码 `type`、题型名称 `typeName` 和逐题复杂度 `cognitiveComplexity`。复杂度为 1、2、3 或空，空表示尚无有效标记。

批改结果详情返回练习的 subject 科目代码。化学科目在题干、选项、作答和解析中启用化学式排版。

批改结果题目可包含 `originalDisplayContent`，仅用于化学和物理的电子原题展示。字段为空时，使用现有授权切片接口展示原题。

批改详情中，各科均可返回已核验的 `originalDisplayContent`。作答识别失败使用 `gradeStatus=ungraded`，具体阶段通过管理员可见的 `gradingIssues` 说明。部分完成的批改记录沿用原有状态值，并在 `errorMsg` 中返回待判汇总。

### 批改详情的题目复杂度

`GET /api/practice/result/{practiceId}` 的 `questions[]` 增加 `cognitiveComplexity`。值 1 表示直接应用，2 表示变形，3 表示拓展，空值表示暂未标记。既有 `difficulty` 字段保留原用途。详情页按低、中、高复杂度分组，正确率分母包含已判错的题和未作答题，暂无法判定的题单列。

## 人工判分与教师复核

超级管理员可在批改结果页修改已有逐题判定。提交同一人工判分接口时可用 `verdict` 指定 `correct`、`wrong` 或 `blank`，并提供学生作答与修改依据。提交后更新整卷统计和审计记录。

逐题更正沿用 `POST /api/practice/{practiceId}/manual-grading/{questionId}`。可随 `verdict` 提交 `contentEdit` 中的题型、题干、选项、标准答案、解题步骤和知识点，并可提交 `complexity`、`errorReason` 和 `feedback`。`contentEdit` 只用于教师人工修改题目内容，不再有外部网页复核草稿导入。超级管理员直接可用。机构管理员与教师需先获得角色权限「修改批改内容」和批改写权限，并受现有练习范围限制。学生不能使用该接口。

## 识别不准确反馈

`POST /api/practice/{practiceId}/question/{questionId}/recognition-feedback` 请求体为 `{"version":1}`。只允许可管理该练习的用户提交。批改结果逐题返回 `recognitionAvailable`、`recognitionVersion`、`recognitionAttempts`、`recognitionPending` 和 `recognitionOutcome`。同版本或尚在处理的请求不会增加次数，最多受理三次。

单题识别反馈排队及处理期间，批改结果仍可读取，反馈中的题暂时没有确认得分。

超级管理员查询批改记录和详情时，可收到可选的 `onlineReference`（`found`、`url`）。只有已读取并验证同版的公开来源才标记找到。

超级管理员的批改详情可返回整卷 `gradingFailure` 和逐题 `gradingIssues`（每项含 `step`、`reason`）。后者用于未判定或按未作答判错的题，说明题干识别、学生作答、原卷补全或批改依据对应的缺口。

平台与机构管理员查看批改详情时，逐题还会返回可选的匹配诊断字段：`matchOutcome`（如 `matched`、`matched_type_overridden`、`needs_review`、`unmatched`）、`reviewReasonCode`（待核原因码）和 `matching`（题号、题型、题干/选项匹配方式、相似度与判分路径等证据）。`errorReason` / `ocrDiagnostic` 中的待核说明为中文文案；旧记录没有这些字段时前端不展示。

### 匹配统计

`GET /api/practice/matching-stats?days=30` 返回最近 N 天（默认 30，收敛到 1~365）的题号/题型匹配汇总，仅平台管理员与机构管理员可访问。返回字段包括：`total`（带匹配诊断的题数）、`matched`、`matchedTypeOverridden`、`matchedNumberInferred`、`needsReview`、`unmatched`、`numberShiftCandidates`、`typeConflicts`、`modelFallback`、`matchedByNumber`、`matchedByContent`，以及按原因码/题型来源/题号来源分组的 `reviewReasons`、`typeSources`、`numberSources`。统计口径为每个练习最近一次整卷 OCR 的逐题匹配结果。

批改失败诊断会将整卷题干和作答识别不足归入识别环节。已有记录的管理端汇总可单独展示这些旧记录，数据库中已有判定保持原样。

上传会从服务端请求记录来源 IP 到内部表。原卷检索不会把该 IP 回传给前端或发送到外部站点。

OCR 失败提示只返回脱敏后的中文文案，不向学生或教师透出上游凭证、堆栈或供应商原文。

## 题库、收藏与错题

从试卷收藏同一练习中的同一题时，重复提交返回已有收藏 ID。此规则适用于保存时已记录来源题目 ID 的收藏。编辑个人收藏保留其来源标识。`DELETE /api/practice/question-bank/{id}` 删除当前教师的个人收藏，原试卷和已经分配的练习仍可使用。收藏不存在或归属其他账号时返回业务错误。

`POST /api/practice/question-bank/recognize-many` 接收一张 `photo` 和 `subject`，返回按版面顺序排列的试题数组。前端确认后按图片分别调用，保留各图结果。 `POST /api/practice/question-bank/photo-selection` 接收所选拍照题的收藏请求数组并在一个事务内保存。整卷批改仍走试卷上传接口。

`GET /api/practice/records` 支持可选 `recordId` 精确筛选，仍按现有用户及机构权限过滤。成本页使用它定位失败试卷。

超级管理员调用 `GET /api/practice/mistakes?pageNum=1&pageSize=10` 可查看全平台已批改练习的错题，`studentId` 可用于缩小范围。机构管理员默认查看本机构学生的错题。教师和学生继续沿用各自的数据权限。

错题集和批改记录可按学科分类查询，例如 `GET /api/practice/mistakes?discipline=Math&pageNum=1` 和 `GET /api/practice/records?discipline=Math&pageNum=1`。分类包含该科的初高中记录及同科旧编码，筛选后分页。批改记录原有的 `subject` 仍可用于精确匹配学段和学科。

错题集只收录「做错且有作答」的题：`grade_status = 'blank'` 的空卷不计入错题集（作业分析与复习任务仍会把空白题视为待做项，那是另一套口径）。判错条件另外要求 `grade_status <> 'ungraded'`、错因不是「未识别到完整有效作答 / 未作答」、作答内容非空。

试卷上传的 `subject` 可使用小学语文 `PrimarySchool_Chinese`、小学数学 `PrimarySchool_Math` 或小学英语 `PrimarySchool_English`。初高中沿用原学段学科编码。试卷列表可只按学段筛选，例如 `GET /api/practice/records?schoolStage=PrimarySchool&pageNum=1`。若同时提供 `subject`，按具体学科继续筛选。

## 错题集复习状态机

错题本体仍由 `GET /api/practice/mistakes` 派生，本组接口只补复习状态。错题由后台对账登记进 `t_mistake_item`（见下节），学生查看错题集时再补一次当页懒登记作为兜底（幂等）；没有状态记录的历史错题按 `pending` 返回，因此复习进度不再依赖前端本地存储。状态表由 `sql/add_mistake_review_state.sql` 创建，字段与 `init.sql` 一致。

### 错题如何入库（后台对账）

批改结果由 OCR 服务直接写 `t_student_answer`，Java 侧没有批改链路可埋点，所以错题入库改为后台对账，不依赖学生是否打开错题集：

- 对账主体是 `MistakeReconcileService`，用一条 `INSERT INTO t_mistake_item ... SELECT ... FROM t_student_answer JOIN t_practice JOIN t_question ... ON DUPLICATE KEY UPDATE` 完成全量或增量登记，不逐题查库。
- 幂等：唯一键是 `(student_id, question_id)`，重复执行只刷新 `updated_time`，并在 `subject`、`knowledge_point_id`、`knowledge_point_name` 为空时补齐展示字段；`state`、`fixed_at`、`dormant_at`、`last_review_at`、`relapse_count`、`first_wrong_time` 一律不由对账改写，状态只能由复习事件推进。
- 取数口径与错题集派生查询完全一致（复用 `LearningHistory.MISTAKE`）：只登记 `is_correct = 0` 的作答，排除 `grade_status` 为 `blank` 的空卷与 `ungraded` 的未判定行，排除错因为「未识别到完整有效作答 / 未作答」以及作答为空的记录；同时要求题目未删除（`t_question.deleted = 0`）、练习未删除（`COALESCE(p.deleted,0) = 0`）且已批改完成（`p.finish_time IS NOT NULL`）。
- 学生归一化按三级回连 `t_user`，任一级命中即为入账的 `student_id`：`student_code` 直接等于 `t_user.id`；否则按「练习归属人 `p.user_id` + `user_no = student_code`」；仍不成立时按 `t_user.user_no = student_code` 单独等值匹配（`user_no` 全局唯一），用于练习由教师代传、`p.user_id` 不是学生本人的情况。三级都要求租户一致、`role = 'STUDENT'` 且 `deleted = 0`，三条路径都解析不出时整行跳过，不写入无主记录。
- 只增不删：人工改判为「正确」或整卷重批后不再算错题的条目保留在表里作为历史，不回删。**语义约定**：教师改判只说明这题当时批错，不等于学生独立答对，因此该条目退出周计划与期末清单，但不置为 `fixed`，仍计入当月 `stats.total`（当月新增错题）。为免它继续被排期，`GET /api/practice/mistakes/plan` 与 `GET /api/practice/mistakes/final-review` 都追加了与错题集口径一致的 `EXISTS` 子查询（复用 `LearningHistory.STILL_MISTAKE`）；接口返回结构不变。
- 延迟：对账是异步后台任务，默认 5 分钟一轮（`practice.mistake-reconcile-interval-ms`，默认 `300000`）。窗口由 `practice.mistake-reconcile-window-minutes` 控制，默认 `0` 表示**每轮全量对账**；填正数时实际窗口取 `max(配置值, 2×间隔, 60 分钟)`，因此把间隔调大也不会漏账。未赶上对账的错题仍可在学生打开错题集时懒登记。开关 `practice.mistake-reconcile-enabled`（默认 `true`）关闭后只剩懒登记。历史数据可用 `reconcileSince` 加时间下界分批回填。

### 状态与判定

- 状态迁移：`pending`（待巩固）→ `reviewing`（复习中）→ `fixed`（已修正）→ `dormant`（休眠）；任意阶段答错都回到 `reviewing` 并累加 `relapseCount`。
- 已修正采用双级判定，两级同时满足才置 `fixed`：题目级要求同一道错题在不同日期独立答对 2 次；知识点级要求该知识点在首次答错后的新作答中连续正确 3 次。数据都取自 `t_student_answer`（`is_correct = 1`，按 `update_time` 排序）。
- 已修正的错题在月末回归中答对后进入 `dormant`；`fixed` 与 `dormant` 都不进周计划。
- 同一错题同一天、同一阶段只记一次：重复提交时不写事件流水、不推进状态，返回 `repeated = true`；判定键是「错题 + 日期 + 阶段」，与周计划槽位完成标记同一个口径，因此一次提交只会让对应槽位打勾。

### 接口

| 接口 | 说明 |
| --- | --- |
| `GET /api/practice/mistakes/board?studentId=&state=&pageNum=1&pageSize=10` | 错题集列表，在既有派生错题上合并 `state`、`lastReviewAt`、`relapseCount` 与 `mistakeId`。`state` 取 `pending` / `reviewing` / `fixed` / `dormant`，作用于合并后的当页结果；`total` 仍是派生错题总数。全平台或整机构视图无法定位到单个学生，状态统一按 `pending` 返回且 `mistakeId` 为空。 |
| `POST /api/practice/mistakes/review` | 提交一次复习结果，服务端写事件流水、更新 `lastReviewAt`、按双级规则重算状态，并返回新状态与下一次复习阶段。 |
| `GET /api/practice/mistakes/plan?studentId=&week=YYYY-MM-DD` | 该 ISO 周（周一为第一天，时区 Asia/Shanghai）应复习的错题与阶段安排。`week` 缺省取本周。每个槽位带 `done`，按「该错题 + 该日期 + 该阶段」在复习事件流水里是否有记录判定，一次查询批量取；同日早/中/晚三条槽位各算各的。 |
| `GET /api/practice/mistakes/stats?studentId=&month=YYYY-MM` | 自然月统计：`total` 当月新收集、`fixed` 当月转为已修正、`relapse` 当月复发次数、`dormant` 当月进入休眠。`month` 缺省取本月。 |
| `GET /api/practice/mistakes/final-review?studentId=&term=` | 期末重点清单，未修正优先、复发次数降序、首次答错时间升序，最多 100 条。`term` 为可选字符串，原样回传，暂不做学期主数据。 |

`POST /api/practice/mistakes/review` 请求体：

```json
{
  "mistakeId": 1024,
  "stage": "w2",
  "action": "variant",
  "result": "smooth",
  "corrected": true
}
```

`stage` 取 `w1_morning` / `w1_noon` / `w1_evening` / `w2` / `w3` / `w4` / `monthly`；`action` 取 `self_test`（原题自测）/ `variant`（同类题）/ `acceptance`（W4 验收）/ `monthly_recap`（月末回归）；`result` 取 `smooth`（顺畅）/ `stuck`（卡住）/ `wrong`（答错）；`corrected` 表示本次是否答对，`result` 为 `wrong` 时不能标记为已答对。响应包含 `state`、`nextStage`、`relapseCount`、`lastReviewAt`、`fixedAt`、`dormantAt` 与 `repeated`（同一天同一阶段是否已提交过、本次是否被跳过）。

### 排期规则

- W1：收集当天早、中、晚各一次原题自测（`w1_morning` / `w1_noon` / `w1_evening`）。
- W2：第二周每天一次同类题（`w2`）；W3：第三周周一与周三（`w3`）；W4：第四周周五验收（`w4`）。
- 超过 W4 仍未修正的错题按 W4 验收节奏继续安排，避免逾期错题从周计划里消失。
- 该 ISO 周包含月末最后一天时，额外返回已修正错题的 `monthly` 月末回归项，答对后进入休眠。

### 权限

四个读接口与 `GET /api/practice/mistakes` 完全一致：超级管理员可查看全平台、机构管理员查看本机构、教师与学生按各自数据权限；传入无权访问的 `studentId` 返回「无权查看该学生」。提交复习结果要求当前账号对该错题的学生有读权限，且机构一致。


## 火山引擎 OCR 与教师复核上线

### 数据库迁移

Java 管理后端和 Python OCR worker 必须连接同一个应用数据库。先执行下列 MySQL 迁移，再部署应用。先确认目标库已经应用常规练习、题库复用和 AI 用量迁移，包含 `sql/add_practice_reuse.sql`、`sql/add_ai_cost_accounting.sql` 与当前批改流程使用的历史变更。

1. `sql/add_ai_runtime_settings.sql` 创建平台运行配置。OCR 链路只支持 `volcengine`，脚本会把已有配置的 `paper_provider`、`handwriting_provider`、`figure_mode` 统一为 `volcengine`。
2. `sql/add_practice_manual_grading.sql` 创建教师人工判分审计表。
3. `sql/add_practice_grading_source.sql` 创建新批改操作的来源表。历史记录不回填，也不会重跑试卷。

```sql
SELECT paper_provider, handwriting_provider, figure_mode, revision
FROM t_ai_runtime_settings WHERE id = 1;

SELECT practice_id, question_id, source_kind, paper_provider, handwriting_provider,
       figure_mode, settings_revision, details, created_at
FROM t_practice_grading_source
WHERE practice_id = ? ORDER BY id;
```

### 配置与发布

- OCR 链路固定为 `volcengine`，原卷使用火山试卷切题 API，独立答题卡使用火山 Seed 视觉识别，题目补全与批改使用 DeepSeek。运行设置不再提供其他 OCR 供应商选择。超级管理员使用 `POST /api/saas/ai-runtime/test/route_volcengine` 验证切题接口；该测试只验证切题，不会执行 Seed 答题卡识别。
- 授权教师可以查看原图并人工判分。提交时 `POST /api/practice/{practiceId}/manual-grading/{questionId}` 可附带 `contentEdit`，内容包括 `questionNo`、`stem`、`type`、`options`、`standardAnswer`、`solutionSteps`、`knowledgePoints` 和 `maximum`。人工修改题目内容仍需符合服务端校验，并写入判分审计。
- 复核只处理当前练习尚待复核的题，服务端校验题号、题型、选项内容、答案字母和判分结果。确认后更新原题及作答，写入判分审计，符合条件的题进入本地检索索引。

### 来源标记

`t_practice_grading_source` 按事件追加记录。整卷保存 `full_ocr`，单题重跑保存 `question_rerun`，人工判分保存 `manual_review`。OCR 事件记录供应商、配置版本、接口实际调用计数、试卷缓存复用状态和可确认的逐题作答来源。组合图形模式是任务设置，实际调用以 `details.calls` 为准。人工事件记录判分人和作答记录 ID，原作答、复核依据和人工得分保存在 `t_practice_manual_grade`。

### OCR 接口测试

在「系统管理 → AI 运行设置」使用合成试卷测试火山切题接口。测试会调用供应商并可能消耗额度。系统不提供其他 OCR 供应商的报价或测试入口。

部署前在 Java 和 Python 两端配置相同的 `AI_RUNTIME_PROBE_TOKEN`。Java 的 `AI_RUNTIME_WORKER_URL` 默认是 `http://127.0.0.1:8000`，服务分开部署时设为 worker 内网地址。Python 启用了全局 API Key 鉴权时，Java 同时使用 `AI_RUNTIME_WORKER_API_KEY` 传递该鉴权。更新 Python 依赖后再部署。诊断功能无需数据库迁移。

超级管理员使用 `GET /api/saas/ai-runtime/probes` 查询切题接口最近一次测试图结果。`POST /api/saas/ai-runtime/test/{operation}` 只接受 `route_volcengine` 并持久化结果。失败记录包含安全的原因，诊断链路异常会通知超级管理员。
