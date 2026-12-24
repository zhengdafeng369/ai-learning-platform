# Java 部署与数据库迁移

## 配置

| 配置 | 用途 |
| --- | --- |
| `SERVER_PORT` | Java HTTP 端口，默认为 8080 |
| `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` | 应用 MySQL 连接。OCR worker 使用同一个库 |
| `SPRING_REDIS_HOST`、`SPRING_REDIS_PORT`、`SPRING_REDIS_PASSWORD` | 按实际环境配置 Redis 会话及认证 |
| `JWT_SECRET`、`AES_SECRET_KEY` | 部署环境提供的签名和加密密钥 |
| `JWT_IDLE_EXPIRE` | 服务端会话闲置上限（毫秒），默认 `1800000`（30 分钟）。只有前端活跃心跳 `POST /api/auth/touch` 会续期，轮询类请求不续期；须 ≤ JWT 有效期 |
| `DEEPSEEK_API_KEY`、`DEEPSEEK_BASE_URL`、`DEEPSEEK_MODEL`、`DEEPSEEK_VISION_MODEL` | Java 非 OCR AI 功能（AI 组题、同类题、学习规划、教师拍照识题）的凭证和模型；OCR 批改不通过 Java 调用 |
| `FILE_UPLOAD_PATH` | Java 写入练习原图的目录，数据库中保存的路径必须能被 Python 读取 |
| `PRACTICE_CROP_ROOT` | Java 读取切片的根目录，与 Python `OCR_CROP_DIR` 对应 |
| `AI_RUNTIME_WORKER_URL`、`AI_RUNTIME_PROBE_TOKEN`、`AI_RUNTIME_WORKER_API_KEY` | Python 内网地址、两端共用的诊断令牌、启用 Python 全局鉴权时使用的 API Key |
| `UPLOAD_MAX_FILE_SIZE_MB` | 单张图片上限（MB），默认 5，与 ocr-service 同名；需 ≤ `UPLOAD_MAX_FILE_SIZE`（默认 20MB） |

生产凭证由部署环境注入。短信凭证及 AI 配置见 [API 使用指南](../API_GUIDE.md)。

Java 的 `local` 配置预填阿里云短信认证快速测试的签名、模板和方案。默认保持模拟短信。获准实发后，在 Java 进程环境设置 `AUTH_SMS_ENABLED=true`，并注入新的 `ALIYUN_SMS_ACCESS_KEY_ID` 和 `ALIYUN_SMS_ACCESS_KEY_SECRET` 后重启本地服务。真实发送使用已绑定的测试手机号，成功送达可能产生短信费用。

在 Java 项目根目录启动 `local` 配置时，也可从被 Git 忽略的 `.sms-local.properties` 加载上述两项密钥。将该文件权限设为仅当前用户可读写。环境变量仍可覆盖本机文件，部署环境使用进程注入。

本地可即时切换短信模式。在 Java 项目根目录执行 `touch .sms-local.enabled` 开启真实短信，执行 `rm -f .sms-local.enabled` 恢复模拟模式，无需重启。若进程设了 `AUTH_SMS_ENABLED=true`，真实短信始终开启，因此使用文件开关时保持该变量未设置或为 `false`。请在一轮验证码发送和校验完成后再切换。

## 数据库迁移

1. 记录将发布的 Java 和 Python 版本，备份并核对目标库的表、列和索引。为空库准备与发布版本匹配的基线，`init.sql` 含删除表语句，只能在隔离的空库上按需核对使用。
2. 按功能和前置依赖应用 [sql](../sql) 中的增量脚本，避免对已有列重复执行一次性 DDL。登录手机号与短信相关脚本、练习复用、用量和人工判分的部署要求见 [API 使用指南](../API_GUIDE.md)。
3. OCR 联动发布时，先具备基础练习结构，再补齐复用、成本和批改来源相关表。运行时配置执行 `add_ai_runtime_settings.sql`（会初始化或归一为火山引擎链路）；学生端三级开关需执行 `add_student_access_rule.sql`。共享库还需跟随 Python 发布版本核对 `rerun_question_id`、`figure_paths`、分值字段和权益表。
4. 在测试环境验证迁移后再发布。迁移完成后启动两端，检查应用日志及 worker 的 `/health`。

## 发布验证与回滚

用 `./mvnw clean package` 生成应用 JAR，由进程管理器使用 `java -jar <应用JAR路径>` 启动。用脱敏账号验证登录，上传脱敏试卷，查询批改状态和结果，并按发布功能验证人工判分或单题重跑。访问异常按账号及请求日志排查，后台任务按练习 ID 串联两端日志。

回滚前确认旧应用兼容已迁移的表结构和配置。涉及批改写入时，先暂停受影响的任务处理。若必须回退数据库，按事先验证的恢复方案处理，并评估发布窗口内新增的练习、账号及计费数据。

### 平台收费默认方案

部署收费管理默认方案前执行 [add_billing_defaults.sql](../sql/add_billing_defaults.sql)。脚本仅创建平台设置表，重复执行安全。发布前请在超级管理员收费管理页核对各对象的价格、额度和现有试用期。回退应用版本时可保留该表。

上线独立教师邀请码前运行 `sql/add_independent_teacher_invites.sql`，创建独立教师邀请码与名册表。脚本不迁移已有账号或学生归属。

部署 AI 成本核算服务状态面板前执行 `sql/add_ai_provider_probe.sql`。Java 和批改服务需要配置同一 `AI_RUNTIME_PROBE_TOKEN`；启用批改 HTTP 鉴权时，Java 端同时配置 `AI_RUNTIME_WORKER_API_KEY`。页面上的测试图探测按需触发。

上线注册来源前，备份数据库并在已有合作注册表的实例上执行 `sql/add_registration_source.sql`，再更新 Java 和前端。迁移仅回填能通过已审核申请确认的机构及管理员，其他历史记录保留为空。回滚应用可保留新增字段。


火山引擎 OCR 与 DeepSeek 批改同批部署 Java、Python 和管理前端。运行 `sql/add_question_lookup_indexes.sql` 前确认现有练习复用和人工判分迁移已应用。Python 可在发布后分批回填新版题库指纹。回滚保留新增普通索引，旧格式题库指纹需按发布前的索引备份恢复。


识别反馈上线前执行 [add_question_recognition_feedback.sql](../sql/add_question_recognition_feedback.sql)，再同批发布 Java、Python 与管理前端。回滚时可保留新增表。

整卷 multipart 请求总大小默认 100 MB，可设置 `PRACTICE_MAX_REQUEST_SIZE`。反向代理的请求体上限需同步。 超限返回 HTTP 413。Java 根据容器报告区分单张文件和整批请求超限，并在日志记录命中的上限。原卷检索状态沿用批改来源表，无需新增迁移。

布置作业的 PDF/Word 解析走 `POST /api/practice/assignments/parse-document`，单文件上限 20 MB，由 `UPLOAD_MAX_FILE_SIZE`（默认 `20MB`）配置 Spring multipart 的单文件上限，Java 侧另有 20 MB 业务校验。图片上限由 `UPLOAD_MAX_FILE_SIZE_MB`（默认 5，对应 `upload.max-image-mb`）控制，与 ocr-service 同名同值；改大时前端 `paperImageRules.maxMb` 和扫描仪压缩阈值需一起调整，且不要超过 multipart 单文件上限，否则图片会先被容器拒绝。

发布定向搜卷前先执行 `sql/add_practice_upload_origin.sql`。若前端是本机可信反向代理，可显式启用 `practice.trust-local-upload-proxy` 并确保代理覆盖 `X-AiLearn-Upload-IP`。共享库中的历史练习无需回填 IP。

逐题复杂度随 Java 和 Python 同批发布。启动新版服务前先对共享 MySQL 执行 `sql/add_question_cognitive_complexity.sql`。已有逐题结果可继续读取，新批改写入 `t_question.cognitive_complexity`。

### 机构容量

启动新版 Java 前，在现有业务库执行 `sql/add_institution_ai_usage.sql`。学生、教师和原图用量沿用现有数据。机构月度 AI 计数从功能启用后开始累积，每月使用独立记录，按上海时区切换，无需清零任务。

启用跨设备复习进度前，在共享开发或正式数据库执行 `sql/add_study_review_attempt.sql`。历史浏览器数据仅在持有旧记录的浏览器展示，机构报告统计功能启用后写入服务端的复习记录。

错题集复习状态机上线前执行 `sql/add_mistake_review_state.sql`，创建错题状态表与复习事件流水。脚本只新增表，不回填历史数据；回滚应用版本时可保留两张表。错题入库改为后台对账后，历史错题由对账任务按 `pending` 补登记，无需另做数据迁移。对账默认每 5 分钟一轮，由 `practice.mistake-reconcile-interval-ms`（默认 `300000`）控制；窗口由 `practice.mistake-reconcile-window-minutes` 控制，默认 `0` 为每轮全量对账，填正数时实际取 `max(配置值, 2×间隔, 60 分钟)`，因此调大间隔也不会漏账。`practice.mistake-reconcile-enabled`（默认 `true`）关闭后不再后台对账，只剩学生打开错题集时的懒登记，此时历史错题要等学生访问才进状态表。对账依赖 `PracticeSocketConfig` 上已有的 `@EnableScheduling`，多实例部署会各自调度，重复执行幂等。补历史数据可用同一条 SQL 加时间下界分批回填。

共享 MySQL 升级需执行 `sql/add_grading_claim.sql`，新增字段由 Python 批改扫描器使用。先结束旧版扫描器和在途任务，避免两代任务认领逻辑并行。


### Python 批改服务联动

同机部署时 `AI_RUNTIME_WORKER_URL` 使用 `http://127.0.0.1:8000`。生产部署把 `AI_RUNTIME_WORKER_API_KEY` 配置为与 Python `API_KEY` 相同的服务密钥。分机部署仅通过私有地址访问 Python 服务。上传与重跑加锁顺序同步调整，无需 Java 数据库迁移。


### 签名密钥与身份证迁移

Java 启动前设置独立、随机且稳定的 `JWT_SECRET` 和 `AES_SECRET_KEY`，分别至少 64 字节和 32 字节。所有 Java 实例使用相同配置。默认和空 JWT 密钥拒绝启动，启用新密钥后旧会话需要重新登录。

已有库先备份并执行 [身份证密文列扩容](../sql/widen_id_card_ciphertext.sql)。部署新版本后，在停止旧版本写入的条件下，先对单实例启用 `AES_MIGRATE_LEGACY=true`，按主键分批迁移。迁移成功后关掉该开关。迁移期间支持两种密文查询，同地址的并发写入通过条件更新保护。旧版本不能读取新密文，回滚需使用迁移前备份并核对迁移后写入的数据。备份中的旧密文仍需按敏感数据管理。保管新密钥，避免直接替换导致已有密文无法读取。

批改套餐用量使用 `t_package_usage.state` 判断成功扣减，Java 和 Python 需要同步发布。已有 `DONE` 记录原样保留。实时通知每 5 秒读取同一访问范围一次，每至多约 15 秒复核会话、权限和套餐。REST 鉴权按每次请求执行。


### 批改额度结算迁移

暂停 Java 服务和 Python 批改任务后，先确认套餐用量表和批改来源表已迁移，再执行 [批改额度结算迁移](../sql/grade_quota_settlement.sql)。它释放已经结束的旧预留记录，并建立 Java 和 Python 使用的整卷结算视图。随后同时部署两端。保留既有 `DONE` 记录，旧记录缺少整卷覆盖证据时不会新增扣减。旧程序仍在运行时不要切换。回滚应用前先暂停任务并核对新增 `RELEASED` 记录，避免旧程序重新计入已释放额度。

MyBatis 默认关闭 SQL 参数与结果日志。检查并限制历史日志访问。身份证迁移结束时记录成功、无法解密和并发变更数量，坏密文行跳过，日志中仅写内部核对标识。根据已有保留规则处理历史日志和异常记录。


额度结算迁移先建立视图，再释放已结束任务的旧预留。视图不可用时，Java 上传、重跑和结算返回服务尚未就绪，Python 暂停认领。恢复两端服务前核对 Python 就绪探针的 `grading_settlement`。


登录会话 Redis 键使用 JWT 的 SHA-256 摘要，TTL 与 JWT 有效期配置一致。旧格式继续读取到原 TTL 到期。退出与修改密码均清理两种键。Java 集群应同步升级，旧实例不能读取新签发令牌的摘要会话键。回滚到旧应用后，新格式会话需要重新登录。轮换 Redis 备份和日志时按现有敏感数据规则处理仍可能包含旧格式会话的历史数据。


登录与请求追踪使用 Servlet 的远端地址。若通过反向代理部署，应在受信代理和容器层统一重写并解释转发头，禁止外部请求绕过代理访问内部端口。未配置可信代理时日志会显示直接连接方的地址。


批改实时连接握手时先检查会话，再查套餐和权限。临时数据访问故障使用 WebSocket 服务器错误关闭码，前端按退避间隔重连。真实的会话或权限拒绝仍使用策略拒绝关闭码。


OCR 切片目录可通过部署路径的符号链接指向真实目录。历史相对切片路径同时识别配置目录和真实目录的前缀，最终文件必须解析到该切片根目录内。

本地启动和发布包统一使用 JJWT 0.11.5 的 API、实现和 Jackson 模块。启动类路径中应移除旧版 `jjwt-0.9.1.jar`，避免登录签发和读取令牌时出现方法链接错误。

发布超级管理员修改逐题判定前，先执行 `sql/allow_manual_verdict_without_score.sql`。它允许不录入分值的人工判定写入审计表。

发布控制台的试卷来源网站区块前执行 `sql/add_paper_source_account.sql`。新环境的注册状态默认待确认。账号注册状态不改变 Python 的来源检索规则。学科网现有授权文件归档仍由 Python 的 `OCR_ZXXK_AUTHORIZED_ARCHIVE` 配置。

发布个人头像及教师可用时段前，执行 [add_user_avatar.sql](../sql/add_user_avatar.sql) 与 [add_teacher_availability.sql](../sql/add_teacher_availability.sql)，再同步部署 Java 和前端。

本地原卷及共享题目候选检索在共享 MySQL 中执行 [add_printed_reference_index.sql](../sql/add_printed_reference_index.sql)。迁移应先于 Python 新版本启用。Java 继续使用既有原卷来源和结果接口，无接口或权限迁移。

执行 [add_login_region_paper_usage.sql](../sql/add_login_region_paper_usage.sql) 后部署登录地区和试卷使用统计。Java 与 Python 可同配 `OCR_REFERENCE_IP_REGIONS`，地区推断基于可信服务入口的客户端地址及本地网段配置。只记录省份，不对外公开登录地区。

发布科目开放功能前执行 `sql/add_practice_subject_open.sql`，然后由超级管理员在「学科运行设置」开启所需的学段和科目。

### OCR 固定火山引擎

此版本已删除百度、阿里云、Qwen 网页版和本地 PaddleOCR 链路。发布前执行 [add_ai_runtime_settings.sql](../sql/add_ai_runtime_settings.sql)，将数据库中的 OCR 配置归一并核对为 `volcengine`。同步发布 Java、Python 和管理端，并核对 Java 与 Python 的诊断令牌一致。回滚到旧版本前需先恢复旧版数据库字段和对应供应商凭证；新版不会写回旧供应商字段。

### 基础知识点目录导入

先完成 `t_knowledge_point.grade` 和 [知识点目录迁移](../sql/add_knowledge_directory.sql)，再用 MySQL 8.0 客户端在目标业务库执行 [基础知识点种子](../sql/seed_knowledge_curriculum.sql)。脚本按学科、年级和主题添加基础知识点，复用匹配的共享知识点并保留原目录关联。导入可重复执行，建议在没有批改和知识点目录写入任务时执行。管理页重新进入后即可读取最新目录。

### 逐题知识点证据

在启动包含新版知识点匹配的 Python worker 前，先执行 [知识点别名迁移](../sql/add_knowledge_point_alias.sql)，并确认已执行知识点目录迁移。Java 与 Python 继续共用 `t_student_answer.knowledge_points`，旧 JSON 仍可读。新增条目保存 `knowledge_id`、`original_name`、`subquestion`、`outcome`、`evidence` 和 `application_complexity`。别名表初始为空。

### 管理端短信开关

发布前执行 [短信运行设置迁移](../sql/add_sms_runtime_settings.sql)，再启动新版 Java。超级管理员在「系统管理 → 学科运行设置 → 短信验证码」管理。首次保存前，以环境变量和本地开发配置决定模式。保存后数据库设置优先，无需重启。关闭时，个人和机构仍可注册，注册手机号保持未验证。手机绑定和短信找回密码暂停。只有从未保存过管理设置的本地开发环境可以使用原模拟模式。

### 试卷考试时间

发布新 Java 服务前，执行 [考试时间迁移](../sql/add_practice_exam_time.sql)。该迁移为练习增加可空的北京时间字段。Python 继续写入原有的批改完成时间，Java 学情统计在考试时间缺失时使用该完成时间。

MyBatis 执行日志记录 Mapper 操作、耗时、返回或影响行数及失败类型。普通操作使用 DEBUG，慢查询和失败使用 WARN。日志省略 SQL 参数和结果行内容。Spring 管理的 JdbcTemplate 另由切面记录操作、SQL 摘要、耗时与结果类型或数量。控制器返回标准响应时同时记录业务码，便于与 HTTP 状态区分。

Java 调用 Python OCR 诊断接口时记录方法、诊断路由、响应状态、耗时和失败类型，沿用 Java 请求 traceId。

Java 的 DeepSeek 客户端（DeepSeekApiClient）OkHttp 拦截器记录调用编号、方法、HTTP 状态、耗时和异常类型。上游非成功响应的正文不进入日志或异常提示。
