# 部署与数据库迁移

## 环境与目录

| 配置项 | 用途 |
| --- | --- |
| `ENV=production`、`SECRET_KEY`、`ALLOWED_ORIGINS` | 生产模式、应用密钥、逗号分隔的 CORS 来源 |
| `DATABASE_URL` | 指向与 Java 相同的 MySQL，例如 `mysql+pymysql://USER:PASSWORD@HOST:3306/ai_learning`。扫描器使用 `FOR UPDATE SKIP LOCKED` |
| `API_KEY_ENABLED`、`API_KEY` | Python HTTP 接口的服务间鉴权 |
| `ALIBABA_CLOUD_ACCESS_KEY_ID`、`ALIBABA_CLOUD_ACCESS_KEY_SECRET`、`DASHSCOPE_API_KEY` | 阿里云 OCR 和视觉识别 |
| `BAIDU_OCR_API_KEY`、`BAIDU_OCR_SECRET_KEY` | 百度 OCR OAuth 凭证。可记录 `BAIDU_OCR_APP_ID` 对照控制台应用 |
| `AI_RUNTIME_PROBE_TOKEN` | Java 与 Python 使用同一个值，用于内部 OCR 诊断 |
| `DEEPSEEK_VISION_MODEL` | 卷面手写补读模型，默认 `deepseek-flash`，留空关闭。使用现有 DeepSeek 凭证，仅向官方 HTTPS 地址发送题目切片。启用后有额外图像 token 用量 |
| `UPLOAD_DIR`、`OCR_CROP_DIR`、`LOG_DIR` | 上传、OCR 切片和日志目录 |

基础配置见 [环境变量示例](../.env.example)。进程环境变量或 `.env` 用于选择 `ENV`，随后加载 `.env.{ENV}`。环境专用文件默认可以覆盖进程注入值。使用部署系统注入配置时，可在进程环境设置 `OVERRIDE_ENV_SPECIFIC=false`。使用密钥管理系统或部署环境变量保存生产凭证。

迁移百度变量名时同时更新 API Key 和 Secret Key。旧部署可暂用 `BAIDU_API_KEY` 与 `BAIDU_SECRET_KEY`，新旧两组凭证不会混用。

Java 上传后写入的图片路径必须能从 Python 访问。跨容器部署时，将共享目录挂载到数据库路径可解析的位置，并为两端按读写用途分配权限。保留 OCR 切片以支持单题重跑，核对文件清理与保留时长配置。

## 迁移顺序

由 Java 项目维护共享数据库结构。迁移前记录两端发布版本，备份并核对目标库已有表、列和索引。先在测试库验证 SQL。带 `USE ai_learning` 的脚本需确认其中的库名与目标一致。

1. **建立基础结构。** 空的本地开发库可先用 [init_local.sql](../sql/init_local.sql) 导入基线。它已包含若干历史迁移项。已有数据库从当前状态增量迁移。
2. **按缺项补齐历史字段。** [alter_tables.sql](../sql/alter_tables.sql) 提供历史批改统计、逐题详情及题库结构，[add_failure_recovery.sql](../sql/add_failure_recovery.sql) 增加失败页与解题步骤，[create_token_usage.sql](../sql/create_token_usage.sql) 建立 Token 统计表。部分脚本含一次性 `ALTER TABLE`，目标库已有其中部分字段或索引时，只执行缺失的语句。
3. **补齐重跑、题图与分值。** 按目标库缺项应用 [add_practice_rerun.sql](../sql/add_practice_rerun.sql)、[add_question_figures.sql](../sql/add_question_figures.sql)、[use_printed_question_scores.sql](../sql/use_printed_question_scores.sql)。分值脚本将题目分值及试卷满分改为可空，保留历史值。
4. **完成 Java 侧迁移。** 在对应版本的 `backend/sql` 中核对试卷复用、运行配置、记录来源、班级交卷及权益表。重点检查 `add_practice_reuse.sql`、`add_ai_runtime_settings.sql`（先于 `add_ocr_fallback_switches.sql`）、`add_practice_grading_source.sql`、`add_class_paper_assignments.sql`、`add_recharge_plan_entitlements.sql`、`add_similar_written_review.sql`。权益脚本会修改已有支付和充值表，按 Java 发布版本先完成其前置迁移。完成整卷任务时会更新 `t_package_usage`，重跑受理会查询 `t_similar_written_review`。

## 启动与验证

**正式服发布前提醒。** 开始正式服发布时，先提醒项目负责人确认[学科网下载部署方式](#学科网下载操作手册)、一次充值后可用的下载额度和扣费记录方式。任何冒烟、回归、下载或扣费测试都要先说明范围和可能费用，得到明确同意后再执行。

从仓库根目录安装依赖，使用进程管理器以前台方式启动 `ENV=production python main.py`。先以一个 Python 进程发布，每个进程在 MySQL 模式下会启动独立扫描器。重启后检查以下结果。

1. 请求 `/health` 确认数据库和路由就绪。探针的鉴权规则见 [API 文档](API.md)。
2. 检查日志有扫描器启动记录，确认没有数据库、表结构或图片目录错误。
3. 用脱敏图片从 Java 上传练习，确认任务进入已完成状态。核对题目、答案、分数和失败页。
4. 验证整卷重跑；有可用切片时，验证单题重跑能更新原题并刷新汇总。

## 排障与回滚

百度接口发送前按各接口校验图片。整页分析、标准切题、多模态切题和高精度识别允许边长 15–8192 像素，智能作业批改为 512–8192 像素。上述接口编码上限为 10 MB。手写识别为 15–4096 像素、8 MB。超出编码上限时尝试在原有像素尺寸下重新压缩，避免坐标偏移。

同步 OCR 使用表单编码。两个异步任务接口沿用官方 Python 示例在 JSON 中传原始 Base64。百度实测拒绝在 JSON 中预先做 URL 编码的图片。鉴权明确返回 110 或 111 时刷新 Token 后重试一次，异步查询限流时在下一轮轮询继续查询，提交请求超时交由任务层处理。排障优先保留接口名和百度 `log_id`。 [智能作业批改](https://cloud.baidu.com/doc/OCR/s/omimjkvlz) · [多模态试卷切题](https://cloud.baidu.com/doc/OCR/s/Cmn8k7ihq)

| 现象 | 检查方法 |
| --- | --- |
| 健康检查返回 503 | 查 `checks.database`、`checks.ocr_router` 及启动日志。就绪探针不会实际调用云服务 |
| 练习长期待处理 | 检查 Python 是否连接正确的 MySQL、扫描器是否启动，按练习 ID 查看认领和异常日志 |
| 部分页失败、分数待核或重跑失败 | 查看 `failed_pages`、`error_msg` 和原始图片／切片是否可读。确认云服务配置和切片保留策略 |
| HTTP 请求失败 | 从响应的 `X-Trace-Id` 定位日志；后台任务使用 `practice_id` 查询。默认日志文件为 `logs/app.log` |

回滚时先暂停受影响的后台处理，避免正在处理的任务跨版本写入。确认上一版本兼容当前表结构和配置后，再回退应用并重跑冒烟验证。需要回退数据库时，使用事先验证的恢复方案，先评估发布以来新增的练习和批改数据。


### 发布百度主线路及题库复核

1. 先确认共享库已执行 Java 仓库的 `sql/add_practice_reuse.sql`、`sql/add_practice_manual_grading.sql`、`sql/add_practice_grading_source.sql` 和 `sql/add_ai_provider_probe.sql`，再执行 `sql/add_question_lookup_indexes.sql`。新索引覆盖试卷题目、学生作答和原图页查询。
2. 同批发布 Python worker、Java 后端和管理前端。配置百度凭证，两端沿用相同的 `AI_RUNTIME_PROBE_TOKEN`。发布前在管理端执行百度主线路探测，用脱敏原卷验证题号、图像区域及复核入口。
3. 运行 `python -m scripts.backfill_question_lookup` 查看符合条件的存量题数量。发布后运行 `python -m scripts.backfill_question_lookup --apply` 分批更新检索指纹。原题、作答和成绩不受回填影响。旧应用依赖旧指纹，回滚前需恢复索引备份或安排旧格式重建。
4. 有人工判分权限的人员可以手工导入网页复核结果。后台 OCR 自动兜底使用下文的专用浏览器配置。


### 发布自动千问兜底与识别反馈

识别反馈依赖 Java 仓库的 `sql/add_question_recognition_feedback.sql`。已有迁移的环境可以单独更新 Python 的网页 OCR 兜底。

1. 在 Python 服务所在机器安装 Chrome 或 Chromium，保持可用于首次登录的桌面会话。在 Python 环境执行 `python -m pip install -r requirements-qwen-web.txt`。
2. 运行 `python -m scripts.start_qwen_web_browser`，在专用窗口登录千问并保持窗口运行。浏览器专用资料默认在 `~/.ailearn/qwen-web-chrome`，调试端口默认是本机的 `9222`。禁止对外暴露调试端口。
3. 调试地址用 `OCR_QWEN_WEB_CDP_URL` 配置。若启动时指定其他端口，相应修改这个地址。将服务与专用浏览器部署在同一台机器并共用本机网络，单个浏览器会话由一个 Python 工作进程使用。容器部署时，容器内的本机地址需要能访问这个浏览器。
4. `OCR_QWEN_WEB_ENABLED` 默认开启，`OCR_QWEN_WEB_TIMEOUT_SECONDS` 默认 75 秒。页面布局变化时可按 `.env.example` 设置输入框、附件和发送等选择器。重启 Python 服务后生效。
5. 经用户明确授权后，用脱敏原卷验证百度失败后的整页兜底、单题和答题卡路径。从日志区分网页连接、登录、附件上传和输出解析。必要时设置 `OCR_QWEN_WEB_ENABLED=false` 后重启 Python 服务，恢复仅按主 OCR 运行。


### DeepSeek 批改配置

配置 `DEEPSEEK_API_KEY`、`DEEPSEEK_BASE_URL` 和账户可用的 `DEEPSEEK_MODEL`，重启 Python 后台。完整配置和默认值见 [环境变量样例](../.env.example)。确认本地可访问聊天接口后，用脱敏试卷检查选择题直接比较、填空等价表达和跨页小问待核。Java 接口和共享表保持原有结构，本次无需迁移。

### 试卷参考资料自动补全

整卷后台任务默认使用本地题库。可设置 `OCR_REFERENCE_CATALOG` 指向 Python 进程可读的人工核实 JSON，供本地补全。文件顶层为试卷数组，试卷字段为 `id`、`subject` 和 `questions`，`questions` 以字符串题号键入。题目使用 `content`、可选 `options`（每项含 `label`、`text`）、`standard_answer`、`figure_description`、`scoring_reference`。补回漏题还需 `type` 和 `score`，可提供 `solution_steps`（字符串数组）及 `knowledge_points`（含 `name` 的对象数组）。明确核实印刷材料完整的题可标记 `material_complete: true`。参考资料只写印刷内容和标准答案。

设置 `OCR_PUBLIC_REFERENCE_ENABLED=true` 后重启 Python。原卷搜索使用固定的考试院、教研院和公开资源站目录，以及 Bing 公开 RSS 按站点检索，无需 Brave 密钥。运行环境允许访问 `www.bing.com`、二一教育地区目录和实际配置的来源站点。搜索仅发送印刷卷名和学科。

共享 MySQL 需先执行 Java 仓库的 `sql/add_practice_upload_origin.sql`。Java 上传端记录服务器取得的来源 IP；仅显式启用 `practice.trust-local-upload-proxy` 时才接受回环代理写入的专用请求头。该头必须由代理覆盖。可用 `OCR_REFERENCE_IP_REGIONS` 配置可信 CIDR 对应省份的 JSON 对象。只在卷头缺少明确地区时采用映射，原始 IP 不发送给搜卷站点。旧记录没有来源 IP 时正常走卷头检索。

`t_practice_grading_source.details.reference_completion` 记录本地命中、候选网址、整卷锚点数、题号、补全字段、冲突、未补齐题号和耗时。该字段沿用已有 JSON 存储，Java 仓库 `sql/add_practice_grading_source.sql` 已执行的部署无需新增迁移。Python 日志会记录同一批补全事件，便于在批改事务失败时追踪。

`OCR_REFERENCE_PAGE_CACHE_DIR` 可指向人工核实、已去掉账户内容的公开网页快照目录，文件名为二一教育资源号加 `.html`。配置后同一来源优先读取快照，仍需通过同卷锚点或已核实的测试原图指纹校验。机构和平台管理员的逐题诊断从既有 `t_practice_grading_source.details` 读取，需要同步更新 Java 和管理端；不需要新迁移。

公开原卷读取支持 HTTPS 直链及资源页中的 PDF 和 DOCX 附件。附件位于独立文件域时，将该公开域名加入逗号分隔的 `OCR_REFERENCE_DOCUMENT_HOSTS`，并在出站网络放行。单文件上限 12 MB，PDF 最多 40 页。下载不跟随跳转，也不读取登录或付费内容。扫描件、损坏文本层和不可展开的复杂图形仅作为未补全记录。

练习结果从 `t_question.solution_steps` 优先读取原卷解析。已有共享表使用现存的 `sql/add_failure_recovery.sql` 列定义，新库使用 `sql/init_local.sql`，本次无需新增迁移。已保存的练习需要执行整卷重跑或对已核实的题补写原卷资料，才能更新持久化结果。

图形重绘沿用 DeepSeek 聊天配置和共享 `OCR_CROP_DIR`。调用用量记录为 `figure_layout`，失败记录题号和异常类型。生成 PNG 由现有切片接口读取，不需要新列或存储目录。

上传不再使用 `UPLOAD_MAX_FILES`。Python 直接上传接口总请求上限由 `MAX_REQUEST_SIZE_MB` 控制，默认 100 MB。Java 整卷上传默认也是 100 MB，可通过 `PRACTICE_MAX_REQUEST_SIZE` 配置。

整卷识别缓存配置版本已更新。可按「启动千问网页版兜底」「启动千问原页兜底」「答题卡转千问兜底」「启动单题千问兜底」筛选日志。后台以 `qwen_web:*` 标记调用阶段，网页会话的额度和费用以网页账户为准。


### 学科网下载操作手册

目前已核验「测试卷2」在学科网的同版资源，尚未验证实际下载和扣费。正式服尚未接入专用下载浏览器。

1. 选择浏览器运行位置。可以在服务器的独立浏览器会话中完成首次登录，也可以由保持在线的本地电脑通过已登录的浏览器下载，再将文件交给服务器。服务器不会继承本地浏览器的登录状态。会话过期时由项目负责人重新登录。
2. 先检查本地文件，再尝试下载公开同版原卷和答案。公开来源仍有缺项才进入学科网，按学校、学年、考试月份、年级和科目找候选。核对卷头及多道印刷题和选项，确认同版后检查附件是否同时包含原卷与答案或解析。同一资源已在本地时直接使用已下载的文件。
3. 上线下载功能前，在登录账号下核对所有合格版本的整套实付。分别收费的附件应合计原卷和参考答案费用，优先使用可用会员权益或下载券，再选实付最低的版本。价格相同优先普通试题加答案。诊断中的 `listed_price_cny` 是可核对的公开标价。余额下载沿用一次充值模式，按项目负责人设定的单套和每日额度扣储值。余额不足、报价不明或页面要求扫码、额外充值时，暂停该下载任务并提示原因。
4. 下载后核对两份文件均能打开，记录资源编号、卷别核验依据、下载时间、会员权益或券的实际用量、实际扣费和文件存放位置。扣费结果不明时先查下载或消费记录，再决定是否重试。

首个验证样本为[测试卷2同版原卷与解析](https://www.zxxk.com/soft/60365474.html)。该页显示原卷和解析两个附件。会员可抵扣金额、实际扣费和文件完整性以获准后的下载测试为准。

### 错因分析用量与日志

有效作答判错后会额外调用 DeepSeek 分析错因。用量归入现有批改任务，调用阶段为 `wrong_answer_diagnosis`。分析调用失败时可通过题号和异常类型定位，已确定的批改结果继续保存。

### 逐题复杂度

启动新版 Python 或 Java 前，在两端共用的 MySQL 中执行 Java 仓库的 `sql/add_question_cognitive_complexity.sql`。旧题的复杂度默认留空。整卷按每八道有题干的题发起一批 DeepSeek 分类请求，每批漏标题最多再发起一次分类。单题重跑也使用相同的补标规则。调用阶段分别记录为 `question_complexity` 和 `question_complexity_retry`，沿用已有超时和网络重试设置。

控制台的学科网统计读取现有 `t_practice_grading_source.details.reference_completion`，新增公开附件下载或读取失败事件随新批改记录生效，无需额外迁移。

启用新版批改任务前，先停止旧版 Python 批改进程并等待在途任务退出，再执行 Java 仓库的 `sql/add_grading_claim.sql`，随后启动新版进程。避免旧版批改进程与新版同时处理同一队列。回滚时先停止新版批改进程，保留新增可空字段。

`OCR_ZXXK_AUTHORIZED_ARCHIVE` 指向已授权附件归档目录。资源编号各占一个子目录，原卷命名为 `paper.pdf` 或 `paper.docx`，独立答案命名为 `answers.pdf` 或 `answers.docx`。账户结算和下载的自动化尚未接入。归档读取仅处理指定目录和符合大小限制的文件。


### OCR 服务访问边界

Python 的默认监听地址是 `127.0.0.1`。生产环境必须设置 `API_KEY_ENABLED=true` 和 `API_KEY`，否则服务拒绝启动。Java 的 `AI_RUNTIME_WORKER_API_KEY` 使用同一密钥。同机部署使用回环地址，分机或容器部署显式配置 `SERVER_HOST` 和 Java 的 `AI_RUNTIME_WORKER_URL`，并通过私有网络或防火墙仅开放给调用服务。手机和浏览器继续使用 Java 和前端入口。

网关应设置与 `MAX_REQUEST_SIZE_MB` 和 `PRACTICE_MAX_REQUEST_SIZE` 相符的请求体上限，并限制上传并发。Python 仍会在 multipart 解析期间累计实际读取的字节。共享题库沿用 `sql/alter_tables.sql` 的表结构，无需迁移。新版本指纹从已核对的原卷答案重新积累，旧记录保留。Java 和 Python 部署时同步更新，上传与重跑均先锁定机构容量。


共享题库的 `knowledge_points` JSON 可保存知识点和已核对的原卷解题步骤。同步接口和任务后台随同一版本上线。无需表结构迁移。已有知识点数组仍可读取。已停用的冲突记录维持原状态，恢复前应核对原卷。


原卷补全日志使用 `shared_answer_conflict` 记录同一轮核对发现的可信答案冲突。流程结束的 `missing_questions_unverified` 字段用于区分整卷覆盖未确认与单题参考资料缺失。两项记录无需新增配置或表迁移。


批改诊断会记录答题卡重号、定位冲突和选项内容无法映射的情况。原始作答仍可从上传原图核对。数据库沿用现有作答字段和状态，无需迁移。


批改诊断增加答题卡跨页作答边界未确认提示。后台多页答题卡需要 OCR 层返回逐页文本。部署时同时更新 Python OCR 和任务后台，无需迁移。


单题重跑身份校验失败会记录 `question_identity_mismatch`。已批改试卷保留完成状态和旧结果，本次失败消息写入练习诊断。无需迁移。


答题卡页异常会记录到批改来源诊断，引用来源为 `answer_sheet`。套餐用量固化条件变更须同时发布 Java 后端和 Python 任务后台。无新增表迁移。


套餐结算变更依赖 Java 仓库的 `sql/grade_quota_settlement.sql`。先停止 Java 和 Python worker，完成该迁移后同步重启两端。它依赖现有套餐用量表和批改来源表。保留已有扣减，按 Java 部署文档核对回滚步骤。


Python 认领任务前检查整卷结算视图，视图缺失时不会开启新的 OCR 任务。就绪探针会报告 `grading_settlement`。Java 上传、重跑和人工补判也受同一迁移前置条件保护。


停止 Python 服务时，不再启动尚未派发的新批改任务。关停窗口内未派发的认领会按练习和认领令牌退回待处理。已运行任务由原有优雅关闭时限处理。


本地识别链路也返回 `answer_page_failures`。识别反馈记录失败的答题卡页号和错误类型，无需迁移。


OCR 快照中的切片存放于配置的划定目录。更换目录后，旧快照路径不可用时系统会尝试其他候选或重新识别。无需数据库迁移。


排查批改队列无响应时，除数据库和结算视图外，检查就绪探针的 `task_scanner` 字段。探针不会调用 OCR。


扫描器必须首次成功检查队列才报告就绪。扫描失败或最近成功扫描超过 30 秒与三倍扫描间隔两者中较长的时限时，返回未就绪，不触发 OCR。


切片自动清理不会进入符号链接子目录。空批次目录同样遵守切片保留期，以免提前删除正在准备写入的目录。

### 排查上游调用失败

Python 服务日志可按练习的 `trace_id` 查找 `上游调用失败`。百度 OCR、异步切题和批改调用记录接口操作、HTTP 状态、百度错误码、错误原因和可用的请求编号 `log_id`。同一次失败后的页级日志包含页码和失败原因。上游没有返回错误码时显示 `-`，连接失败、超时和无效响应以具体原因标识。阿里云 OCR、DeepSeek、千问网页版和原卷搜索也按接口或阶段记录失败。日志只摘录有限的错误字段，处理常见凭证和 URL，避免直接记录请求正文和完整响应。

千问网页附件入口若先展开上传菜单，可用 `OCR_QWEN_WEB_UPLOAD_SELECTOR` 指定附件入口，用 `OCR_QWEN_WEB_UPLOAD_OPTION_SELECTOR` 指定菜单中的本地上传项。已有图片文件输入框时直接选图。对话页、附件选择、附件预览、发送和读取回复分别记录失败环节。同一任务的附件入口不可用时跳过后续网页请求。

跨页同号题合并升级后，整卷 OCR 缓存版本已更新。重启 Python 后，新任务和主动重跑会使用新规则。已有批改记录保留原数据。题号仍使用共享题表的整数字段，无需执行数据库迁移。

千问识别请求会等待「发送消息」按钮可用并点击。仅在本次请求出现在对话且已离开输入框时才开始等待模型回复。启动日志可区分发送按钮未就绪、点击后未确认提交和回复超时。

千问网页版批量切片转写使用阶段 `vision_regions_transcription`，批量核验使用 `vision_regions_verify`。按「千问批量切片兜底」查看页码、请求题数和核验通过题数。「千问网页确认识别请求已发送」表明请求已经进入对话。

重复页检测随 Python 批改服务更新，无需数据库迁移。批改来源诊断中的 `duplicate_page_skipped` 可用于核对跳过的页码和保留的页码。已有批改记录在整卷重跑后才重新计算。

周报复杂度统计需要同步更新 Java 和前端。它读取现有的 `t_question.cognitive_complexity`；已完成逐题复杂度迁移的数据库无需新增迁移。

考勤缺勤状态 6 沿用上课记录的状态列。同步更新 Java 和前端即可，无需迁移。历史状态 4 保留原含义。

发布个人头像功能前，在 Java 数据库执行 `sql/add_user_avatar.sql`，再同步部署 Java 和前端。迁移仅新增头像表。

机构申请回执和申请人状态查询沿用现有申请表的随机申请编号，不需要迁移。同步更新 Java 和前端。旧申请未向申请人发放回执，仍可由平台查询。

复习证据时间线和学习计划更新需要同步发布 Java 和前端，沿用既有 `t_study_review_attempt` 表，无需新增迁移。

上线教师可用时段前，执行 Java 仓库的 `sql/add_teacher_availability.sql`，随后同步部署 Java 和前端。迁移只新增独立的可用时段表，无需回填现有排课。

### 本地原卷及共享题目片段索引

先执行 Java 仓库的 `sql/add_printed_reference_index.sql`，在共享 MySQL 中创建三个索引表。索引读写由 Python 执行，Java 使用既有诊断与结果接口。Python 重启后，已核验的电子原卷会逐步进入索引。历史共享题库可运行 `python -m scripts.backfill_printed_question_fragments` 统计合格记录，再加 `--apply` 幂等补全片段。历史学生练习不会因此写入全局原卷索引。回滚代码时可以保留索引表，旧版不读取它们。

### 登录地区与试卷批改使用统计

在共享 MySQL 先执行 Java 仓库的 `sql/add_login_region_paper_usage.sql`，再发布 Java 和 Python。两端可同配 `OCR_REFERENCE_IP_REGIONS` 的 CIDR 到省份 JSON 映射。Java 记录成功登录的用户、机构、日期及命中的省份，未命中为空。精确位置与地址不经过外部查询。试卷统计查询 `v_paper_grading_usage`，仅统计启用后的整卷结果。

配置 `OCR_ZXXK_AUTHORIZED_ARCHIVE` 后，Python 会在联网查找前尝试已有授权文件，并核对同版。已归档资源可以在学科网会话不可用时复用，不需要重复下载。

公开来源的命令行访问与浏览器使用不同的代理时，可为 Python 设置 `OCR_REFERENCE_HTTP_PROXY`，例如 `http://127.0.0.1:7890`，重启后生效。该设置仅用于原卷检索和附件读取。诊断区分 DNS 解析、代理连接、连接超时、读取超时及 HTTP 状态。内置浏览器的控制超时需单独排查。

### 专用浏览器下载试卷

独立 Chrome 使用仅绑定本机的调试端口（默认 `9236`），完成登录后保持运行。安装浏览器依赖可用 `pip install -r requirements-qwen-web.txt`。选好已核验同版且同时有试题和答案的资源后，可以先读取结算报价，再明确授权提交。示例中的资源号、卷名和目录应换成本次实际值。

```bash
python -m scripts.download_zxxk https://www.zxxk.com/soft/123456.html   --title '已核验的完整卷名' --archive /opt/ailearn/zxxk-archive
```

默认只选 VIP 下载券、现金上限 0 元、最多使用 1 张券。确需使用储值时显式选择 `--method balance --max-cash 5`，授权提交才增加 `--confirm`。结算窗口必须确认同一卷名、所选支付方式和实际扣券数或储值金额。超时或结果未知时先查消费和下载记录。命令按资源号归档 ZIP、试卷和答案，并用结算记录阻止重复提交。后台可以读取同一归档目录，无需再次购买。

恢复双线路时，与 Java 和管理前端同批发布。发布前由 Java 迁移脚本 `sql/preserve_baidu_before_dual_ocr_rollout.sql` 保留旧版本实际生效的百度线路。

Python SQLAlchemy 执行日志包含 SQL 摘要、耗时和驱动行数。驱动行数可能为 -1，表示未知。千问等待失败时记录请求标识、等待秒数、读取范围和观测文字长度。日志省略作答正文和 SQL 参数。

Python 的百度鉴权、OCR、判分、百炼、DeepSeek、原卷 HTTP 下载和诊断请求记录调用编号、操作、响应状态与耗时，失败可按异常类型定位。阿里云 OCR SDK 记录公开调用的边界，SDK 内部重试由供应商库处理。路线探测（含 `route_volcengine`）会额外记录开始、通过/失败、耗时和脱敏原因，便于管理端显示“链路不通”时按同一 `trace_id` 排查。日志省略请求地址、凭证和正文。事务事件记录提交或回滚开始，实际结果仍要结合业务层日志判定。

火山引擎切题 API 支持两种鉴权：`VOLCENGINE_ACCESS_KEY` + `VOLCENGINE_SECRET_KEY`（Access Key 接入，走 TOP 网关 V4 签名，同时配置时优先）或 `VOLCENGINE_HOMEWORK_API_KEY`（API Key 接入，`Authorization: Bearer <API Key>`），两者都需配合 `VOLCENGINE_HOMEWORK_BOT_ID`；AK/SK 接入可用 `VOLCENGINE_REGION` 覆盖签名区域，默认 `cn-north-1`。修改 `.env` 后需重启 Python worker。

`ALIYUN_OCR_HTTPS_PROXY` 可为 Python 阿里云 OCR SDK 指定独立的 HTTPS 代理，默认留空。仅在本机 ClashX 的 HTTP 代理监听 7890 时，可在本地开发环境设为 `http://127.0.0.1:7890`。正式服务器应验证 OCR 域名的 DNS 和 HTTPS 连通性，并按服务器的实际出站网络决定是否填写。修改后重启 Python worker。

智能批改使用 DeepSeek 作为批改模型。部署时移除旧的 `QWEN_GRADING_MODEL` 和 `QWEN_GRADING_FALLBACK_MODEL` 配置。百炼视觉识别（仅在对应 OCR 线路启用时使用）和千问网页版识别兜底独立配置。
