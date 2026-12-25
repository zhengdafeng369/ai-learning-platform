# ocr-service 文档索引

- [项目说明与本地启动](../README.md)
- [接口与联调](API.md)
- [OCR 与批改流程](OCR_PIPELINE.md)
- [部署与数据库迁移](DEPLOYMENT.md)
- [三端验收测试案例](TEST_CASES.md)
- [验收测试数据](TEST_DATA.md)

## 设计与开发资料

- [架构说明](ARCHITECTURE.md)
- [架构决策](DECISIONS.md)
- [开发约定](CONVENTIONS.md)
- [代码规范](../CODE_STANDARDS.md)
- [试卷复用与答案比对](<卷子模板与答案比对设计.md>)
- [数据模型与成本审计](<数据模型与成本审计建议.md>)
- [本地切题 provider 接入约定](LOCAL_CUT_PROVIDER.md)

## 教材与组卷参考

- [人教版初中数学知识点树（七至九年级）](<人教版初中数学知识点树（七至九年级）.md>)

## 供应商接口文档（离线存档）

- [火山引擎 联网问答Agent 切题API](<vendor/火山-联网问答Agent-切题API.pdf>) —— 当前生产链路 `volcengine_cut.py` 的字段来源
- [火山引擎 联网问答Agent 作业批改API](<vendor/火山-联网问答Agent-作业批改API.pdf>) —— 历史链路 `volcengine_homework.py` 的字段来源
- [火山引擎 联网问答Agent 智能体会话API](<vendor/火山-联网问答Agent-智能体会话API.pdf>) —— 会话式调用参考
