# OCR 与批改流程

## 当前识别链路

识别层支持本地 Qwen+PaddleOCR 与火山切题双路由：原卷切题默认本地优先，失败、拥堵或超时回落火山；独立答题卡仍保留火山 Seed。百度、阿里云、Qwen 网页版不接入主链。

- **原卷**：`recognition_router.route_cut_page` 逐页选路；本地模块已配置且可用时使用本地 Qwen+PaddleOCR，本地缺失、拥堵、超时、异常或返回 0 题时调用 `volcengine_cut.cut_page`。火山返回坐标后按原图裁切片并落盘。页级异常或切题 0 题都记入 `failed_pages`，后续重跑只补失败页。每页的 provider/route/reason 记录在 `recognition_routes`，题目上带 `recognition_provider`。
- **独立答题卡**：`volcengine_seed.recognize` 逐页调用火山 Seed 视觉识别读取学生作答；题号行统一用 `answer_card_layout.card_answer_line` 输出，交给 `answer_matching.match_answers` 按题号和整卷题号唯一性匹配。部分页失败保留成功页，全部失败才使本次答题卡识别失败。
- **题目材料补全与批改**：图形描述、缺失选项转写、卷面手写补读和题目批改使用 DeepSeek；已有的可信标准答案优先本地比较，缺答案时才调用 DeepSeek 解题。不存在其他供应商的视觉兜底。
- **Word/PDF 布置作业**：原生文字层仍由 `document_paper.parse_document` 在大题分组内规则切题；只有水印的图片型 PDF 逐页走同一个切题路由，再进入同一规则切分。两类题目都补 `number_key`、`type_source`、`sub_questions`；发布时保留试卷印刷题号，批改时的 `assignment_reference` 同时按印刷题号和题干匹配。

识别入口是 [ocr_service.py](../app/service/ocr/ocr_service.py)，本地优先路由在 [recognition_router.py](../app/service/ocr/recognition_router.py)，火山切题和 Seed 适配分别在 [volcengine_cut.py](../app/service/ocr/volcengine_cut.py)、[volcengine_seed.py](../app/service/ocr/volcengine_seed.py)。单题重跑与识别反馈的切题重读也走该路由（答题卡仍用 Seed），见 [volcano_reading.py](../app/service/ocr/volcano_reading.py)；Word/PDF 解析见 [document_paper.py](../app/service/ocr/document_paper.py)。

## 从上传到结果入库

1. Java 保存图片，写入 `t_practice` 和 `t_practice_image`。图片按类型和 `sort_order` 读取，类型 1 为试卷，类型 2 为答题卡。
2. Python 扫描器使用行锁领取待处理练习，提交处理中状态后启动后台处理。单题重跑根据 `rerun_question_id` 分流。
3. 原卷逐页走本地优先/火山兜底切题路由。切题结果转换为题目字典：`_page_text` → `content`，`_handed_text` → `handwriting_text`，`student_answer` 由 `_pick_student_answer` 按题型提取；按坐标保存原图切片，坐标为原页坐标系。切题返回的 0 题页同样进入 `failed_pages`。路由失败回落火山时，题目和页级路由都记录实际 provider 与回退原因。
4. 图表题按切题坐标补图形描述；选择题缺选项时用 DeepSeek 转写补全，补全结果仍要经过选项数量、标签和内容校验。图形、选项和手写补读失败只保留诊断，不伪造成功。
5. 有独立答题卡时，按 `answer_matching.apply_answer_card` 合并作答；题号冲突、跨页边界不确定或重号时保留 `answer_unconfirmed`，不按错误计分。卷面手写与答题卡不一致同样进入待核。题号/题型字段和小问键由 [question_matching.py](../app/service/ocr/question_matching.py) 的共享结构补齐，照片与 Word/PDF 两条来源遵守同样的 `number_key`/题型规范。
   - 英语等分层题号：文档按章节作用域栈生成 `scope_path`、`scope_key`、`question_key`；普通题仍保留原 `number_key` 兼容。
   - 答题卡有连续全局题号时按唯一裸题号兼容；分层同号只在作用域内匹配，无法唯一确定时待核。
6. 先按原卷指纹、公开来源和本地同版参考补齐缺失题目、题干、选项和标准答案；只有可信的原卷证据才能补齐。缺失或无法核验的材料保留待复核诊断。已布置的 Word/PDF 作业发布时保存 `exercise.number`（印刷题号），`assignment_reference` 优先用它匹配，再回退到题干相似度；题号偏移仍只作候选并待核。
7. 卷面作答不确定时，用 DeepSeek 对已定位切片做有界补读；只在原图与题号能够核对时回填。未核实、证据冲突或没有切片的作答保持待核。
8. 逐题批改后，在同一个事务中写入逐题结果、整卷汇总和最终状态。已有可信标准答案直接比对，缺答案时由 DeepSeek 解题并判定。异常回滚并按策略重试；token 用量旁路写入，统计失败不回滚已完成的批改。

主流程见 [pipeline.py](../app/service/ocr/task/pipeline.py)，扫描领取见 [scanner.py](../app/service/ocr/task/scanner.py)，状态汇总见 [status.py](../app/service/ocr/task/status.py)，批改入口见 [grading.py](../app/service/ocr/task/grading.py)。

## 状态、分数与重跑

- 状态：`0` 待处理、`1` 处理中、`2` 已完成、`3` 失败。部分页识别失败时保留已成功题目并记录 `failed_pages`。
- 确认空白计为 `blank`；作答无法确认或材料不足以判分时为 `ungraded`，不按错误强行判分。所有题目都 `ungraded` 时批改状态为失败但保留逐题详情。
- 单题重跑会从原卷页用本地优先/火山兜底切题重新提取目标印刷题号，再用 DeepSeek 批改；无法确认题目身份或作答时保留原结果并记录诊断。历史已存切片仍按原行锁和事务约束更新。
- 识别反馈沿用练习任务队列，前三次由切题路由重读题目，并在有独立答题卡时用火山 Seed 重读答题卡，再用 DeepSeek 批改；第三次只检查照片质量，之后返回 `retake_photo` 或 `undetermined`。结果值包括 `volcengine_updated`、`retake_photo`、`undetermined`。练习行锁和题目版本保证同一版本只受理一次。
- 识别反馈、单题重跑和人工判分都会追加 `t_practice_grading_source`。整卷保存 `full_ocr`，单题重跑保存 `question_rerun`，人工判分保存 `manual_review`。

## 配置与运维

- `ocr-service/app/service/ocr/runtime_settings.py` 的业务运行时链路仍固定为 `volcengine`（旧库不采纳其他供应商值）；识别层的本地/火山切题选路由 `OCR_CUT_ROUTE` 控制，属于基础设施配置。管理端 `/api/saas/ai-runtime` 仅返回 `paperProvider=volcengine`，`/prices` 已删除，`/test/{operation}` 仅接受 `route_volcengine`。
- 切题路由：`OCR_CUT_ROUTE=local_first`（默认）/ `volcengine` / `local_only`；本地模块用 `OCR_LOCAL_CUT_MODULE`（默认 `app.service.ocr.local_cut`），并配置超时、并发、队列深度、失败阈值、熔断冷却和本地空结果是否回落。`OCR_LOCAL_CUT_MODULE` 不存在时直接回落火山。完整变量见 [部署文档](DEPLOYMENT.md) 和 [环境变量示例](../.env.example)。
- 火山凭证：`VOLCENGINE_ACCESS_KEY` + `VOLCENGINE_SECRET_KEY`，或 `VOLCENGINE_HOMEWORK_API_KEY`（AK/SK 优先）；`VOLCANO_CUT_TIMEOUT` 控制回落调用超时。Seed 凭证：`VOLCENGINE_ARK_API_KEY` 和可选 `VOLCENGINE_SEED_MODEL`。DeepSeek：`DEEPSEEK_API_KEY`、`DEEPSEEK_MODEL` 等见 [部署文档](DEPLOYMENT.md)。
- 本地 provider 接口约定：模块需暴露 `cut_page(image, *, cut_type="homework_mark", timeout=40)`，返回与 `volcengine_cut.cut_page` 相同的 `{"questions": [...]}`，可另提供 `health()` 返回 `{available, busy, queue_depth}` 和 `PROVIDER_NAME`。实现说明见 [LOCAL_CUT_PROVIDER.md](LOCAL_CUT_PROVIDER.md)。
- 切片目录由 `OCR_CROP_DIR` 指定，Java 的 `PRACTICE_CROP_ROOT` 必须指向同一目录。
- 管理端测试切题会在 `POST /internal/ai-runtime/test/route_volcengine` 启动一次真实火山切题调用并产生费用；不执行 Seed 答题卡识别。没有其他供应商的价格或单项探测入口。
- 火山切题或 Seed 失败时，界面显示脱敏后的中文提示，上游堆栈与请求体只留在后台日志，不写入对外错误信息。
