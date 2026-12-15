# 练习与批改

本文覆盖练习上传与重跑、批改详情、人工判分与教师复核、识别反馈、题库与错题，以及百度 OCR 上线配置。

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

上传单张图片默认上限 5 MB，整批请求默认上限 100 MB。超限返回 HTTP 413，提示说明超限范围和实际限制。

上传及重跑受理后由 Python worker 异步处理。重跑要求练习已完成或失败，并检查权限。单题重跑还需要题目关联到该练习并有切片信息。

```bash
curl -fsS http://127.0.0.1:8080/api/practice/upload \
  -H "Authorization: Bearer ${TOKEN}" \
  -F 'title=初中数学测试' \
  -F 'subject=JHighSchool_Math' \
  -F 'paperFiles=@sample-paper.jpg'
```

`POST /api/practice/upload` 的 multipart 字段 `examTime` 接收北京时间 ISO 本地日期时间，例如 `2026-12-07T09:30:00`。上传页面要求填写。服务端拒绝未来时间，旧客户端省略时仍可上传。周、月、季度学情报告按考试时间归属，未记录考试时间时使用练习完成时间。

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

逐题更正沿用 `POST /api/practice/{practiceId}/manual-grading/{questionId}`。可随 `verdict` 提交 `webReview` 中的题型、题干、选项、标准答案、解题步骤和知识点，并可提交 `complexity`、`errorReason` 和 `feedback`。超级管理员直接可用。机构管理员与教师需先获得角色权限「修改批改内容」和批改写权限，并受现有练习范围限制。学生不能使用该接口。

## 识别不准确反馈

`POST /api/practice/{practiceId}/question/{questionId}/recognition-feedback` 请求体为 `{"version":1}`。只允许可管理该练习的用户提交。批改结果逐题返回 `recognitionAvailable`、`recognitionVersion`、`recognitionAttempts`、`recognitionPending` 和 `recognitionOutcome`。同版本或尚在处理的请求不会增加次数，最多受理三次。

单题识别反馈排队及处理期间，批改结果仍可读取，反馈中的题暂时没有确认得分。

超级管理员查询批改记录和详情时，可收到可选的 `onlineReference`（`found`、`url`）。只有已读取并验证同版的公开来源才标记找到。

超级管理员的批改详情可返回整卷 `gradingFailure` 和逐题 `gradingIssues`（每项含 `step`、`reason`）。后者用于未判定或按未作答判错的题，说明题干识别、学生作答、原卷补全或批改依据对应的缺口。

批改失败诊断会将整卷题干和作答识别不足归入识别环节。已有记录的管理端汇总可单独展示这些旧记录，数据库中已有判定保持原样。

上传会从服务端请求记录来源 IP 到内部表。原卷检索不会把该 IP 回传给前端或发送到外部站点。

千问兜底因百炼账户受限而失败时，既有失败字段明确显示 `Arrearage`。

## 题库、收藏与错题

从试卷收藏同一练习中的同一题时，重复提交返回已有收藏 ID。此规则适用于保存时已记录来源题目 ID 的收藏。编辑个人收藏保留其来源标识。`DELETE /api/practice/question-bank/{id}` 删除当前教师的个人收藏，原试卷和已经分配的练习仍可使用。收藏不存在或归属其他账号时返回业务错误。

`POST /api/practice/question-bank/recognize-many` 接收一张 `photo` 和 `subject`，返回按版面顺序排列的试题数组。前端确认后按图片分别调用，保留各图结果。 `POST /api/practice/question-bank/photo-selection` 接收所选拍照题的收藏请求数组并在一个事务内保存。整卷批改仍走试卷上传接口。

`GET /api/practice/records` 支持可选 `recordId` 精确筛选，仍按现有用户及机构权限过滤。成本页使用它定位失败试卷。

超级管理员调用 `GET /api/practice/mistakes?pageNum=1&pageSize=10` 可查看全平台已批改练习的错题，`studentId` 可用于缩小范围。机构管理员默认查看本机构学生的错题。教师和学生继续沿用各自的数据权限。

错题集和批改记录可按学科分类查询，例如 `GET /api/practice/mistakes?discipline=Math&pageNum=1` 和 `GET /api/practice/records?discipline=Math&pageNum=1`。分类包含该科的初高中记录及同科旧编码，筛选后分页。批改记录原有的 `subject` 仍可用于精确匹配学段和学科。

错题集只收录「做错且有作答」的题：`grade_status = 'blank'` 的空卷不计入错题集（作业分析与复习任务仍会把空白题视为待做项，那是另一套口径）。判错条件另外要求 `grade_status <> 'ungraded'`、错因不是「未识别到完整有效作答 / 未作答」、作答内容非空。

试卷上传的 `subject` 可使用小学语文 `PrimarySchool_Chinese`、小学数学 `PrimarySchool_Math` 或小学英语 `PrimarySchool_English`。初高中沿用原学段学科编码。试卷列表可只按学段筛选，例如 `GET /api/practice/records?schoolStage=PrimarySchool&pageNum=1`。若同时提供 `subject`，按具体学科继续筛选。

## 百度 OCR 与教师复核上线

### 数据库迁移

Java 管理后端和 Python OCR worker 必须连接同一个应用数据库。先执行下列 MySQL 迁移，再部署应用。先确认目标库已经应用常规练习、题库复用和 AI 用量迁移，包含 `sql/add_practice_reuse.sql`、`sql/add_ai_cost_accounting.sql` 与当前批改流程使用的历史变更。

1. `sql/add_ai_runtime_settings.sql` 创建平台运行配置。新环境默认使用百度 OCR。已有配置通过主键保留，上线前应核对是否为预期值。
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

- 运行设置支持 `baidu` 和 `aliyun`。超级管理员使用 `POST /api/saas/ai-runtime/test/route_baidu` 或 `route_aliyun` 验证对应路线。切换需要十分钟内该路线的成功结果，单接口结果不能用于放行。旧分阶段字段保留兼容。
- 授权教师可以查看原图并人工判分。千问网页版复核结果作为草稿导入，提交时 `POST /api/practice/{practiceId}/manual-grading/{questionId}` 可附带 `webReview`。内容包括 `questionNo`、`stem`、`type`、`options`、`standardAnswer`、`solutionSteps`、`knowledgePoints` 和 `maximum`。
- 复核只处理当前练习尚待复核的题，服务端校验题号、题型、选项内容、答案字母和判分结果。确认后更新原题及作答，写入判分审计，符合条件的题进入本地检索索引。

### 来源标记

`t_practice_grading_source` 按事件追加记录。整卷保存 `full_ocr`，单题重跑保存 `question_rerun`，人工判分保存 `manual_review`，确认网页复核则保存 `qwen_web_review`。OCR 事件记录供应商、配置版本、接口实际调用计数、试卷缓存复用状态和可确认的逐题作答来源。组合图形模式是任务设置，实际调用以 `details.calls` 为准。人工事件记录判分人和作答记录 ID，原作答、复核依据和人工得分保存在 `t_practice_manual_grade`。

### OCR 接口测试与官网报价

在「系统管理 → AI 运行设置」逐项发送合成试卷测试。测试会调用供应商并可能消耗额度。报价来自供应商官网的公开按量价格，服务端缓存五分钟，页面显示获取时间。官网格式变化或无法访问时，页面显示上次可用价格或注明暂无可核实报价。

部署前在 Java 和 Python 两端配置相同的 `AI_RUNTIME_PROBE_TOKEN`。Java 的 `AI_RUNTIME_WORKER_URL` 默认是 `http://127.0.0.1:8000`，服务分开部署时设为 worker 内网地址。Python 启用了全局 API Key 鉴权时，Java 同时使用 `AI_RUNTIME_WORKER_API_KEY` 传递该鉴权。更新 Python 依赖后再部署。诊断和报价功能无需数据库迁移。

超级管理员使用 `GET /api/saas/ai-runtime/probes` 查询各识别接口最近一次测试图结果。`POST /api/saas/ai-runtime/test/{operation}` 持久化结果，并允许 `dashscope_vision` 验证百炼单项接口。失败记录包含安全的原因，诊断链路异常会通知超级管理员。

### 百度补漏与手写交叉核对

先应用 `sql/add_ocr_fallback_switches.sql` 再发布 Java、Python 和管理前端。两个选项默认关闭，阿里云默认供应商保持原配置。开启后使用现有百度应用凭证，并为应用授权高精度含位置版 `accurate` 和手写文字识别 `handwriting`。

补漏接口只增加当前切题遗漏的题号锚点，或核对已经补回的锚点。单靠首行补回的题保留待复核。专用手写只用于已有不确定信号的卷面作答，冲突时交给人工复核。整页匹配成功的选择题保持原有处理。各次调用和逐题核对结果可在 `t_practice_grading_source.details` 查询。
