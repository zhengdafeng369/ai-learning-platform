# 部署与数据库迁移

## 环境与目录

| 配置项 | 用途 |
| --- | --- |
| `ENV=production`、`SECRET_KEY`、`ALLOWED_ORIGINS` | 生产模式、应用密钥、逗号分隔的 CORS 来源 |
| `DATABASE_URL` | 指向与 Java 相同的 MySQL，例如 `mysql+pymysql://USER:PASSWORD@HOST:3306/ai_learning`。扫描器使用 `FOR UPDATE SKIP LOCKED` |
| `API_KEY_ENABLED`、`API_KEY` | Python HTTP 接口的服务间鉴权 |
| `VOLCENGINE_ACCESS_KEY`、`VOLCENGINE_SECRET_KEY` 或 `VOLCENGINE_HOMEWORK_API_KEY`（兼容旧名 `VOLCENGINE_CUT_API_KEY`） | 火山试卷切题 API 凭证 |
| `OCR_CUT_ROUTE`、`OCR_LOCAL_CUT_MODULE`、`OCR_LOCAL_CUT_*`、`VOLCANO_CUT_TIMEOUT` | 原卷切题本地优先路由、本地 provider 超时/并发/熔断及火山回落超时。详见 [本地切题 provider](LOCAL_CUT_PROVIDER.md) |
| `OCR_SOFFICE_BIN`、`OCR_SOFFICE_TIMEOUT` | 可选：Word 文档结构质量不达标时用 LibreOffice 无头渲染为 PDF 后重走文档链路；未安装时保留部分结果并标质量异常 |
| `VOLCENGINE_ARK_API_KEY`、`VOLCENGINE_SEED_MODEL` | 火山 Seed 独立答题卡识别凭证和模型（默认 `doubao-seed-2-1-pro-260628`） |
| `AI_RUNTIME_PROBE_TOKEN` | Java 与 Python 使用同一个值，用于内部 OCR 诊断 |
| `DEEPSEEK_API_KEY`、`DEEPSEEK_BASE_URL`、`DEEPSEEK_MODEL`、`DEEPSEEK_VISION_MODEL` | 题目补全、图形/选项识别、卷面手写补读和批改。手写模型留空可关闭视觉补读 |
| `UPLOAD_DIR`、`OCR_CROP_DIR`、`LOG_DIR` | 上传、OCR 切片和日志目录 |

基础配置见 [环境变量示例](../.env.example)。进程环境变量或 `.env` 用于选择 `ENV`，随后加载 `.env.{ENV}`。使用部署系统注入配置时可在进程环境设置 `OVERRIDE_ENV_SPECIFIC=false`。生产凭证由密钥管理系统或部署环境变量注入，不写入仓库。

识别层支持本地 Qwen+PaddleOCR 与火山切题双路由：本地可用时先走本地，本地缺失/拥堵/超时/异常时回落火山。独立答题卡继续使用火山 Seed。百度、阿里云、Qwen 网页版不接入主链。

Java 上传后写入的图片路径必须能从 Python 访问。跨容器部署时，将共享目录挂载到数据库路径可解析的位置，并为两端按读写用途分配权限。保留 OCR 切片以支持单题重跑，核对文件清理与保留时长配置。Java 的 `PRACTICE_CROP_ROOT` 必须与 `OCR_CROP_DIR` 指向同一目录。

## 迁移顺序

由 Java 项目维护共享数据库结构。迁移前记录两端版本，备份并核对目标库已有表、列和索引。先在测试库验证 SQL。带 `USE ai_learning` 的脚本需确认其中的库名与目标一致。

1. **建立基础结构。** 空库可先用 [init_local.sql](../sql/init_local.sql) 导入基线，已有数据库从当前状态增量迁移。
2. **按缺项补齐历史字段。** [alter_tables.sql](../sql/alter_tables.sql) 提供历史批改统计、逐题详情及题库结构，[add_failure_recovery.sql](../sql/add_failure_recovery.sql) 增加失败页与解题步骤，[create_token_usage.sql](../sql/create_token_usage.sql) 建立 Token 统计表。一次性 `ALTER TABLE` 只执行缺失语句。
3. **补齐重跑、题图与分值。** 按目标库缺项应用 [add_practice_rerun.sql](../sql/add_practice_rerun.sql)、[add_question_figures.sql](../sql/add_question_figures.sql)、[use_printed_question_scores.sql](../sql/use_printed_question_scores.sql)。
4. **完成 Java 侧迁移。** 核对 `backend/sql` 中试卷复用、运行配置、记录来源、班级交卷及权益表。重点检查 `add_practice_reuse.sql`、`add_ai_runtime_settings.sql`、`add_practice_grading_source.sql`、`add_class_paper_assignments.sql`、`add_recharge_plan_entitlements.sql`、`add_similar_written_review.sql`、`add_question_recognition_feedback.sql`、`add_question_identity.sql`。`add_question_identity.sql` 为 `t_question` 增加 `question_key/scope_path`（分层题号持久化，必须先于新 OCR 版本写入）。`add_ai_runtime_settings.sql` 会把已有配置的 OCR 供应商字段归一为 `volcengine`。权益脚本会修改已有支付和充值表，按 Java 发布版本先完成前置迁移。

## 启动与验证

**正式服发布前提醒。** 开始正式服发布时，先提醒项目负责人确认[学科网下载部署方式](#专用浏览器下载试卷)、一次充值后可用的下载额度和扣费记录方式。任何冒烟、回归、下载或扣费测试都要先说明范围和可能费用，得到明确同意后再执行。

从仓库根目录安装依赖，使用进程管理器以前台方式启动 `ENV=production python main.py`。先以一个 Python 进程发布，每个进程在 MySQL 模式下会启动独立扫描器。重启后检查以下结果：

1. 请求 `/health` 确认数据库和路由就绪。探针的鉴权规则见 [API 文档](API.md)。
2. 检查日志有扫描器启动记录，确认没有数据库、表结构或图片目录错误。
3. 用脱敏图片从 Java 上传练习，确认任务进入已完成状态。核对题目、答案、分数和失败页。
4. 验证整卷重跑；有可用切片时，验证单题重跑能更新原题并刷新汇总。

## 排障与回滚

| 现象 | 检查方法 |
| --- | --- |
| 健康检查返回 503 | 查 `checks.database`、`checks.ocr_router` 及启动日志；就绪探针不会实际调用云服务 |
| 练习长期待处理 | 检查 Python 是否连接正确的 MySQL、扫描器是否启动，按练习 ID 查看认领和异常日志 |
| 部分页失败、分数待核或重跑失败 | 查看 `failed_pages`、`error_msg` 和原始图片／切片是否可读。确认火山凭证、配额、网络和切片保留策略 |
| 切题接口失败 | 先看日志/`recognition_routes` 的 `provider`、`route`、`reason`；本地不可用/拥堵会回落火山，避免重复请求。再检查火山凭证及 `OCR_CUT_ROUTE`、`OCR_LOCAL_CUT_*` 配置 |
| Seed 答题卡识别失败 | 检查 `VOLCENGINE_ARK_API_KEY`、模型名和额量；部分页失败时保留成功页并记录失败页 |
| HTTP 请求失败 | 从响应的 `X-Trace-Id` 定位日志；后台任务使用 `practice_id` 查询。默认日志文件为 `logs/app.log` |

回滚时先暂停受影响的后台处理，避免正在处理的任务跨版本写入。确认上一版本兼容当前表结构和配置后，再回退应用并重跑冒烟验证。需要回退数据库时使用事先验证的恢复方案。只回退本地切题时把 `OCR_CUT_ROUTE=volcengine` 即可让原卷全部直连火山；答题卡 Seed 链路不受影响。

## DeepSeek 批改配置

配置 `DEEPSEEK_API_KEY`、`DEEPSEEK_BASE_URL`、`DEEPSEEK_MODEL` 和可选的 `DEEPSEEK_VISION_MODEL` 后重启 Python 后台。完整默认值见 [环境变量样例](../.env.example)。确认本地可访问聊天接口后，用脱敏试卷检查选择题直接比较、填空等价表达和跨页小问待核。Java 接口和共享表保持原有结构。

## 试卷参考资料自动补全

整卷后台任务默认使用本地题库。可设置 `OCR_REFERENCE_CATALOG` 指向 Python 进程可读的人工核实 JSON，供本地补全。文件顶层为试卷数组，试卷字段为 `id`、`subject` 和 `questions`，`questions` 以字符串题号键入。题目使用 `content`、可选 `options`（每项含 `label`、`text`）、`standard_answer`、`figure_description`、`scoring_reference`。补回漏题还需 `type` 和 `score`，可提供 `solution_steps`（字符串数组）及 `knowledge_points`（含 `name` 的对象数组）。

设置 `OCR_PUBLIC_REFERENCE_ENABLED=true` 后重启 Python。原卷搜索使用固定的考试院、教研院和公开资源站目录，以及 Bing 公开 RSS 按站点检索。运行环境允许访问 `www.bing.com`、二一教育地区目录和实际配置的来源站点。搜索仅发送印刷卷名和学科。

共享 MySQL 需先执行 Java 仓库的 `sql/add_practice_upload_origin.sql`。Java 上传端记录服务器取得的来源 IP；仅显式启用 `practice.trust-local-upload-proxy` 时才接受回环代理写入的专用请求头。该头必须由代理覆盖。可用 `OCR_REFERENCE_IP_REGIONS` 配置可信 CIDR 对应省份的 JSON 对象。只在卷头缺少明确地区时采用映射，原始 IP 不发送给搜卷站点。

`t_practice_grading_source.details.reference_completion` 记录本地命中、候选网址、整卷锚点数、题号、补全字段、冲突、未补齐题号和耗时。`OCR_REFERENCE_PAGE_CACHE_DIR` 可指向人工核实、已去掉账户内容的公开网页快照目录。公开原卷读取支持 HTTPS 直链及资源页中的 PDF 和 DOCX 附件；附件位于独立文件域时，将该公开域名加入逗号分隔的 `OCR_REFERENCE_DOCUMENT_HOSTS`。单文件上限 12 MB，PDF 最多 40 页。下载不跟随跳转，也不读取登录或付费内容。

## 日志与安全

- Python 日志按练习的 `trace_id` 查找 `上游调用失败`。火山切题、Seed、DeepSeek、原卷搜索和诊断请求按接口或阶段记录调用编号、响应状态、耗时和脱敏异常类型。日志只摘录有限错误字段，处理常见凭证和 URL，省略请求正文、完整响应与 SQL 参数。
- 事务事件记录提交或回滚开始，实际结果仍需结合业务层日志判定。原始异常只留后台日志，对外错误信息使用脱敏后的中文提示。
- 管理端 `POST /internal/ai-runtime/test/route_volcengine` 通过 `X-Runtime-Probe-Token` 鉴权，使用合成卷调用真实火山切题接口并可能产生费用；不执行 Seed 识别与答题卡探测。其他供应商操作编号返回 404。
- 不再提供供应商价格抓取或报价入口，也不再发送百度/阿里云账号类告警。火山切题与 Seed 失败只保留脱敏错误和占用用量记录。

## 专用浏览器下载试卷

学科网等人工下载流程使用独立 Chrome 与原有专用配置，不属于 OCR 识别链路。按实际部署配置浏览器调试端口、登录态和资料目录，禁止对外暴露调试端口。相关脚本与配置沿用仓库中的下载工具，不依赖百度、阿里云、Qwen 网页版或 PaddleOCR 运行环境。
