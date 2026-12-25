# 系统架构

## 服务与数据边界

Java 接收用户操作，校验权限，保存图片并向共享 MySQL 写入待处理练习。Python 负责扫描待处理记录、识别和批改，写回同一数据库。Java 再读取结果供用户查看。部署时，两端须能访问数据库所记录的原图和切片路径。

Python 还提供同步识别接口，直接接收图片并返回结果，可读写同步路径使用的 `t_question_bank`。异步处理使用练习表、题目表及独立的复用索引。入口与鉴权见 [API 文档](API.md)。

```mermaid
flowchart LR
    User[学生或教师] --> Java[Java 练习接口]
    Java --> Files[共享图片与切片目录]
    Java --> DB[(共享 MySQL)]
    DB --> Scan[Python 任务扫描器]
    Scan --> Pipeline[识别与批改]
    Files --> Pipeline
    Pipeline --> Providers[OCR 与模型服务]
    Pipeline --> DB
    Pipeline --> Files
```

## Python 模块职责

| 模块 | 职责 |
| --- | --- |
| [main.py](../main.py) 与 [app.py](../app/app.py) | 加载环境、执行启动检查、装配 ASGI 应用并管理扫描器生命周期 |
| [API 路由](../app/api/routes) | 同步 OCR、健康探针、内部诊断 |
| [task/scanner.py](../app/service/ocr/task/scanner.py) | 领取待处理练习、调度并发、回收超时任务和清理过期文件 |
| [task/pipeline.py](../app/service/ocr/task/pipeline.py) 与 [task/rerun.py](../app/service/ocr/task/rerun.py) | 分别编排整卷和单题处理 |
| [ocr_service.py](../app/service/ocr/ocr_service.py) 与 [runtime_settings.py](../app/service/ocr/runtime_settings.py) | 组织页级切题、Seed 答题卡识别、切片与手写提取；原卷切题由 `recognition_router` 本地优先/火山兜底，独立答题卡固定走 Seed |
| [recognition_router.py](../app/service/ocr/recognition_router.py)、[volcengine_cut.py](../app/service/ocr/volcengine_cut.py)、[volcengine_seed.py](../app/service/ocr/volcengine_seed.py) 与 [volcano_reading.py](../app/service/ocr/volcano_reading.py) | 本地 Qwen+PaddleOCR/火山切题选路与熔断、火山/Seed 适配、单题重跑与识别反馈重读 |
| [document_paper.py](../app/service/ocr/document_paper.py) 与 [question_matching.py](../app/service/ocr/question_matching.py) | Word/PDF 大题→材料→小问切分；两条识别来源共用的题号、题型与小问键结构 |
| [deepseek_correction_service.py](../app/service/ocr/deepseek_correction_service.py) 与 [task/answer_recovery.py](../app/service/ocr/task/answer_recovery.py) | 用 DeepSeek 补全题目材料、转写作答和批改 |
| [task/normalize.py](../app/service/ocr/task/normalize.py) 与 [question_blocks.py](../app/service/ocr/question_blocks.py) | 归整题目边界、题号、选项及 OCR 碎片 |
| [task/grading.py](../app/service/ocr/task/grading.py)、[local_grading.py](../app/service/ocr/local_grading.py) 与 [scoring.py](../app/service/ocr/scoring.py) | 本地比对、复核状态、原卷分值与得分计算 |
| [task/status.py](../app/service/ocr/task/status.py)、[task/token_usage.py](../app/service/ocr/task/token_usage.py) | 题目结果提交、汇总状态及独立的用量写入 |

## 事务与并发

扫描器在同一事务中用 `FOR UPDATE SKIP LOCKED` 领取任务并置为处理中。阻塞的整卷处理交给线程，扫描器控制并发。批改事务提交后，独立提交用量统计。状态和失败处理见 [OCR 与批改流程](OCR_PIPELINE.md)。

HTTP 中间件从外到内依次为请求日志、请求体限制、CORS、API Key 鉴权。日志层可以记录后续中间件拒绝的请求。具体约定见 [架构决策](DECISIONS.md)。
