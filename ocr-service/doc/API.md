# API 与联调

## Python 同步识别

`POST /api/ocr/recognize` 接收 `multipart/form-data`，在同一个 HTTP 请求内返回结果。

图片会先检查大小、实际格式与后缀是否一致，以及图片结构和尺寸。短边至少 160 像素，总像素不超过 3200 万。直接接口接收 PDF 时也会检查文件头和结束标记。无效文件返回 400，同批已写入的文件会清理。

| 字段 | 要求 | 含义 |
| --- | --- | --- |
| `subject` | 必填 | 学科枚举，例如 `JHighSchool_Math`；完整枚举见 [路由](../app/api/routes/ocr_api.py) |
| `paper_files` | 必填 | 试卷图片，每页重复传入该字段，依次排列 |
| `answer_files` | 可选 | 答题卡图片，每页重复传入该字段 |
| `engine` | 可选 | 仅 `volcengine`（默认，表示火山兼容的识别入口）。原卷实际按 `OCR_CUT_ROUTE` 本地优先、失败回落火山；独立答题卡使用火山 Seed 识别。 |

生产环境调用必须传入 `X-API-Key`。单文件默认上限为 5 MB，请求体默认上限为 100 MB。服务也会累计分块请求实际读取的字节，超限统一返回 413。

```bash
curl -fsS http://127.0.0.1:8000/api/ocr/recognize \
  -F 'subject=JHighSchool_Math' \
  -F 'engine=volcengine' \
  -F 'paper_files=@sample-paper.jpg'
```

启用鉴权时，在命令中添加 `-H "X-API-Key: ${API_KEY}"`。原卷响应 `engine` 可能是 `volcengine`、`local` 或 `mixed`（`local` 表示本次切题由本地 provider 完成，具体 provider 名见题目与 `recognition_routes`；混合页为 `mixed`）；独立答题卡仍为 `volcengine`。以下是响应字段节选。

```json
{
  "success": true,
  "engine": "volcengine",
  "subject": "JHighSchool_Math",
  "total_questions": 1,
  "question_summary": [{"number": "1", "type": "单选题", "is_correct": true}],
  "correction_status": "success",
  "correction_message": "批改完成"
}
```

逐题明细见 `questions`。批改复用可信标准答案，缺少答案时通过 DeepSeek 聊天接口解题。逐题未能判分时 `grade_status` 为 `ungraded`，`student_score` 为 `null`。识别结果看 `success`，批改结果另看 `correction_status`（`success`、`skipped` 或 `failed`）。一次响应可以识别成功且批改跳过或失败。常见 HTTP 状态为 400（上传校验失败）、401（API Key 缺失或无效）、413（请求体超限）、422（必填字段缺失或枚举无效）和 500（处理异常）。

## 文档试卷切题

`POST /api/ocr/parse-paper` 供「布置作业」上传原生 PDF / DOCX 时切分为「大题 → 材料 → 小问」；原生文字层不做大模型调用，图片型 PDF 走切题路由（本地 Qwen+PaddleOCR 优先，失败回落火山）。

| 字段 | 要求 | 含义 |
| --- | --- | --- |
| `file` | 必填 | `.pdf` 或 `.docx`，大小由调用方（Java 20 MB）限制 |

成功返回 `{"success": true, "count": n, "groups": [...], "questions": [...], "quality": {...}}`。`groups` 每项包含 `title`（大题标题）、`material`（阅读短文/完形与语法填空正文）、`questions`；`questions` 字段为 `no`、`type`、`stem`、`choices`、`answer`、`score`、`issue`，并新增共享题号/题型结构：`number`、`number_key`、`number_main`、`sub_number`、`number_source`、`scope_path`、`scope_key`、`question_key`、`type_source`、`sub_questions`、`matching`（`questions` 旧字段保持兼容）。`quality` 给出 `ok`、`declared_total`、`actual_total`、`issues`，声明题数不足时前端应提示人工核对缺失题号。

切分规则：按「第X部分 / 第X节」分大题，阅读理解再按 A–D 篇拆分；正文中两侧带空格的题号（完形、语法填空、七选五）反向生成小问，题干取编号所在句子，材料放在大题上；七选五的 A–G 选项由整组共用。题号只接受当前大题范围内递增的编号，挡掉卷头说明、写作提示里的 `1．2．`。缺答案会标 `issue`，缺分值按 5 分兜底；卷头出现「每小题 N 分」时按该分值填充，写作题按「满分 N 分」。

文字层只有水印（如 `{#{QQAB...=}#}`）或没有文字的图片型 PDF，会逐页渲染后走切题路由（`cut_type=snap_qa`；本地优先、失败回落火山），再把每页识别文本交给同一个规则切分器：页数上限 20 页，150 dpi。耗时和调用费用取决于本地模型/火山调用与页数，因此调用方需把读超时放宽到 10 分钟。PDF 加密或超过 20 页会直接返回 400 并说明原因；图片型 PDF 的本地/火山 provider、回退原因写入服务日志。

失败返回 400：文件为空、文档无法解析、或未切出题目。未切出题目的常见原因是切题路由也没识别出文字、Word 使用自动编号导致题号丢失，或题号不在正文/行首可识别位置；扫描件识别效果差时应改用拍照上传。服务会记录文本字数、大题数、小问数与行首样本，便于排查格式差异。

## Java 异步练习接口

以下接口使用 Java 服务地址和登录凭证。Java 受理上传或重跑后，Python 扫描器异步处理。

| 方法与路径 | 请求和用途 |
| --- | --- |
| `POST /api/practice/upload` | 表单含 `title`、`subject`、`paperFiles`，可选 `answerFiles`、`assignmentId`。试卷和答题卡不限张数，单次请求默认最多 100 MB。成功后返回练习 ID |
| `GET /api/practice/result/{practiceId}` | 查询练习的处理和批改结果。状态取值见 [OCR 与批改流程](OCR_PIPELINE.md) |
| `POST /api/practice/{id}/rerun` | 请求体传 `{}` 时重跑整卷，传 `{"questionId": 456}` 时重跑指定题目。受理成功后用同一练习 ID 查询结果 |

调用方需检查 Java 的业务响应。重跑会校验练习访问权限、练习状态和单题切片信息。单题进入后台处理后还会检查实际切片文件。 原卷区域无法可靠定位的题沿用现有待复核状态，响应中无可用切片。历史切片高度不足时，使用整卷重跑从原图重新定位。

整卷异步结果可能含从已核实原卷补回的题目。若没有对应学生作答，记录为错误并保留未作答说明，同时保留可确认的标准答案、解题步骤和知识点。没有实际切片的补回题无法通过单题切片入口重跑。只补回续题题干且学生续答未核实时，逐题按未完成作答判错，仍可返回原卷标准答案及解题步骤。已核实的图表文字可作为「原卷图表说明」随题干返回。

平台和机构管理员通过练习读取权限可在逐题结果中获得可选 `ocrDiagnostic`。该字段来自最新整卷批改日志的诊断摘要，学生结果不返回该字段。

逐题 `correctAnswer` 读取题目的标准答案。`solutionSteps` 优先读取题目的参考解题步骤，历史题目没有参考步骤时读取原批改记录的步骤。

逐题 `figureCount` 可以包含明确标记为重绘的示意图。重绘图和原有配图沿用切片读取接口及鉴权。

## Python 健康与内部诊断

| 路径 | 用途 |
| --- | --- |
| `GET /health/live` | 进程存活，返回 `{"status":"ok"}` |
| `GET /health/ready`、`GET /health` | 检查数据库连接和 OCR 路由。未就绪返回 503。云服务商字段仅反映配置 |
| `GET /api/ocr/health` | 返回 OCR 路由及环境配置的引擎 |
| `POST /internal/ai-runtime/test/{operation}` | Java 管理端发起 OCR 接口探测，额外传 `X-Runtime-Probe-Token` |

开启全局鉴权时，`/health` 在白名单中，`/health/live`、`/health/ready`、OCR 健康和内部诊断路径需要 `X-API-Key`。诊断令牌由 Java 和 Python 的 `AI_RUNTIME_PROBE_TOKEN` 配置，令牌校验失败返回 403。

只有主动发起接口探测才会发送合成测试图，可能产生 OCR 调用费用。内部 `POST /internal/ai-runtime/test/route_volcengine` 用合成卷验证火山切题接口，沿用 `X-Runtime-Probe-Token` 鉴权及 `available`、`checkedAt`、`message` 字段；只调用火山切题接口并校验返回题干文本，不执行 Seed 识别与答题卡探测。其他操作编号返回 404。

`POST /api/practice/{practiceId}/manual-grading/{questionId}` 接受原有人工判分字段，以及可选 `contentEdit`，其中包含 `questionNo`、`stem`、`type`、`options`、`standardAnswer`、`solutionSteps`、`knowledgePoints`、`maximum`。权限和待复核状态校验沿用人工判分。选择题验证选项内容、字母、作答与分值一致。通过后保存解析和题库索引，并追加 `manual_review` 记录。


## 识别反馈

批改结果中的逐题字段包含 `recognitionAvailable`、`recognitionVersion`、`recognitionAttempts`、`recognitionPending` 和 `recognitionOutcome`。允许管理该练习的用户可向 `POST /api/practice/{practiceId}/question/{questionId}/recognition-feedback` 发送 `{"version":1}`，其中版本取自最新结果。重复版本、正在处理或已达到三次的请求不增加次数。提交后可轮询批改结果。反馈排队及处理期间仍返回已有逐题结果，待重识别题得分保持空值。

结果值包括 `volcengine_updated`、`retake_photo` 和 `undetermined`（历史记录保留原值）。识别更新表示已核对题目，最终是否能判分以逐题状态和得分为准。

批改记录和详情仅向超级管理员返回可选 `onlineReference`（`found`、`url`）。`found=true` 表示读取了公开来源并核验为同版。没有批改来源记录时省略字段。

超级管理员的批改详情可返回整卷 `gradingFailure` 和逐题 `gradingIssues`（每项含 `step`、`reason`）。后者用于未判定或按未作答判错的题，说明题干识别、学生作答、原卷补全或批改依据对应的缺口。

整卷在多数题干缺失且没有可信作答时会保存为逐题 `ungraded`。超级管理员按原有 `gradingIssues` 查看实际缺失的材料和识别原因。

原卷切题由本地 Qwen+PaddleOCR 优先、失败回落火山；独立答题卡使用火山 Seed；不调用百度、阿里云或 Qwen 网页版兜底。本地与火山都失败的页面记入 `failed_pages` 并按原有失败规则处理。批改结果继续使用原有字段，识别来源保留在后台诊断中。重跑已有结果的练习时保留旧结果。

小学试卷使用 `PrimarySchool_Chinese`、`PrimarySchool_Math` 或 `PrimarySchool_English` 作为 `subject`。Java 上传接口和 Python OCR 接口使用相同编码。


同步 OCR 接口的独立答题卡和后台批改均按页匹配。答题卡无法可靠匹配的题返回 `grade_status: ungraded`，`is_correct` 为 `null`。可从题目反馈查看原因。


同步 OCR 响应的 `answer_text` 保持现有格式，并新增 `answer_page_failures`。空数组表示未记录到答题卡识别页失败，每条失败包含从 1 开始的 `page` 和非敏感的 `reason`。


MySQL 部署的 `/health/ready` 和 `/health` 同时检查整卷结算视图。视图缺失或不可读时，`checks.grading_settlement` 为 `unavailable`，就绪接口返回 503。数据库故障只返回依赖状态。


同步 OCR 上传接受受支持的图片格式并在落盘前解码校验。PDF 未接入试卷页识别，提交 PDF 会返回 400。公开原卷检索仍可读取 PDF 参考资料。


MySQL 部署的就绪探针还返回 `checks.task_scanner`。扫描任务未启动、已退出或服务正在关闭时返回 `unavailable`，整体验证返回 503。


扫描任务持续运行但尚未成功认领检查，或最近一次成功扫描已过期时，就绪探针同样返回 `task_scanner: unavailable`。

识别或批改接口拒绝访问时，已知服务商和接口会保留在失败原因，供记录页展示。旧记录若仅有 `Access Denied`，页面显示请求被拒绝，并提示凭记录编号查询来源。

Java 批改详情中的逐题类型可通过 `type` 或 `typeName` 展示，复杂度来自共用问题表的 `cognitive_complexity`。页首和低、中、高复杂度统计使用同一批逐题记录。正确率的分母是答对、答错和未作答的题数，暂无法判定单列。

Java 的 JSON 数字可以按字符串输出，批改页统一把 `cognitiveComplexity` 的 1、2、3 或对应数字字符串转换为三个档位后再展示和统计。

切题结果遇到跨页不同的同号题时，`number` 和 Java 详情的 `questionNo` 使用合成数字编号，如 8005 表示第 8 张上传图片的原卷第 5 题。Python 切题保留 `original_number`。共享表继续使用整数题号和原有页码字段。

Java 批改详情的 subject 字段用于前端决定是否整卷启用化学显示格式。显示层不改写保存的题干、选项和批改数据。

批改内容中的 `[[structure:N]]` 表示题图索引 N，从 0 开始，沿用已有鉴权的题图接口。

Java 批改详情对化学和物理题目提供可选的 `originalDisplayContent`，值来自同一批改记录已核验的在线电子原题。为空则由页面显示原卷题目切片。无需新增表或字段。

Java 批改详情的 `canManualGrade` 按超级管理员或显式授权角色计算。题干经人工更正后，化学和物理详情优先显示人工更正文本，原卷切片仍可查看。

### Java 用户角色关联

超级管理员可通过 `POST /api/user/update` 更新用户的 `roleIds`。省略该字段保留已有角色关联，传入空数组清空关联。提交不存在或已删除的角色会拒绝整次更新。`GET /api/user/detail?id=123` 返回仍有效的关联 `roleIds` 和 `roleNames`。

`POST /api/role/delete?id=123` 在角色仍分配给用户时拒绝删除，涵盖主角色和附加角色关联。

超级管理员批改来源诊断中的 `details.reference_completion` 可包含 `source=paper_upload`、`result=duplicate_page_skipped` 事件。`page` 和 `retained_page` 均为从 1 开始的上传页码。

`GET /api/practice/weekly-study` 返回 `complexityResults`，按当前所选周和学科汇总。各行含 `level`、`graded`、`correct`、`blank`、`review`。等级 1、2、3 对应低、中、高复杂度，0 表示未标记。题数为 `graded + blank + review`，正确率的分母为 `graded + blank`。

`PUT /api/class-record/{id}/absent` 由机构管理员或任课教师对已签到的学生记录登记缺勤，重复登记返回成功。上课记录状态 6 表示缺勤，状态 4 仍表示请假；列表可用 `status=6` 筛选缺勤。

头像通过 `GET /api/user/profile/avatar` 读取、`PUT /api/user/profile/avatar` 上传。上传请求使用 multipart 字段 `file`，接受 PNG 或 JPEG，单张最多 5 MB。接口只操作当前账号，返回 PNG 数据地址；未上传时返回默认 PNG 数据地址。

`POST /api/tenant/register` 提交机构合作申请后返回 `data.receipt`。申请人可用 `POST /api/tenant/register/status` 提交 JSON 字段 `receipt` 查询审核状态。查询无需登录，按来源限流，返回 `data.status`，值为 `PENDING`、`APPROVED` 或 `REJECTED`。响应不含机构和联系人资料。示例回执可用占位值 `00000000-0000-4000-8000-000000000000`。

`GET /api/practice/weekly-study` 的 `reviewEvidence` 返回所选周及此前最多五周内的复习自查记录。每项提供 `pointId`、`time`、`correct`、`variant` 和原题引用 `question`。这些记录显示在知识点时间线中。本周与候选知识点匹配的记录参与下一次学习计划生成；同一组证据复用缓存。

机构排课管理员可用 `GET /api/course/schedule/availability/{teacherId}` 读取教师每周可用时段，通过同路径的 `PUT` 保存 `windows`。每项包含 `weekDay`（周一为 1）、`startTime` 和 `endTime`，使用北京时间；空数组清除限制。仅可操作所属机构的教师，平台管理员可按实际所属机构操作。排课、调课或生成课次时，已配置的教师必须有可容纳完整课次的时段。

批改记录的状态值沿用既有接口。整卷有待判题或失败页时，部分完成的记录通过 `errorMsg` 返回汇总说明，详情仍读取各题 `gradeStatus`。确认空白记录为 `blank`，识别不确定记录为 `ungraded`。

内部路线探测只支持 `POST /internal/ai-runtime/test/route_volcengine`。不提供其他供应商的单项探测。

批改记录列表将已知的识别失败和整卷待核转换为可操作的 `errorMsg`。未归类的故障提示联系管理员核查，原始异常仍留在后端诊断记录。整卷待核时可以通过详情查看逐题结果。

整卷逐题结果均待核时，记录返回对应的可操作提示。

智能批改返回逐题对错、未作答和待核状态，兼容字段 `studentScore` 与 `obtainScore` 在该流程的记录和详情中返回空值。原卷满分、题面分值仍用于试卷资料和完整性核对。
