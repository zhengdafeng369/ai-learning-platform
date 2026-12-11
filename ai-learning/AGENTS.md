# 维护 ai-learning Java 后端

- 使用 JDK 17 和 Maven Wrapper。常用命令见 [README.md](README.md)。
- 变更业务接口、认证、权限、表单字段、状态或响应时，在同一个提交或 PR 更新 [API 使用指南](API_GUIDE.md)。
- 变更服务职责、租户隔离、练习批改或跨服务流程时，同步 [系统架构](doc/ARCHITECTURE.md)。涉及 Java 与 Python 共用字段时，核对两端实现和文档。
- 新增或修改配置、迁移、部署、日志及回滚步骤时，更新 [部署与迁移](doc/DEPLOYMENT.md) 或相应日志文档，注明迁移前置条件。
- 文档示例使用占位凭证和脱敏数据。提交前核对文档链接、示例、路由和字段。
