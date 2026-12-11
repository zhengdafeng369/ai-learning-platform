# 开发约定

- 从 [config.py](../app/core/config.py) 读取进程配置。服务商运行配置统一从 [runtime_settings.py](../app/service/ocr/runtime_settings.py) 加载。
- 使用 [logger.py](../app/core/logger.py) 中的日志器。HTTP 请求以 `X-Trace-Id` 追踪，后台任务记录 `practice_id`。并行执行时按现有方式传递日志上下文或任务标识。
- 异步入口中的阻塞文件、数据库和 OCR 操作沿用现有线程调度方式。修改扫描或工作线程时，同时检查并发上限与关闭流程。
- 批改 SQL 按任务职责维护在 `app/service/ocr/task/`。新增写入时检查事务边界、失败重试、历史数据和重复执行。
- 修改中间件时核对 [D-09](DECISIONS.md) 及 401、413、CORS 和日志行为。外部服务调用沿用各适配器的超时、错误处理和日志约定。
- 按 [AGENTS.md](../AGENTS.md) 同步文档。常规工程约定见 [代码规范](../CODE_STANDARDS.md)。
