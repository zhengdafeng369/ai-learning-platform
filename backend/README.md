# backend Java 业务服务端

本项目提供教育业务 API，覆盖账号与机构权限、学生和教师管理、班级排课、练习与组卷、人工判分、学情及计费。拍照批改由配套的 ocr-service Python 服务异步执行，两端共用 MySQL 和练习图片路径。

## 本地启动

依赖 JDK 17、MySQL 和 Redis。项目使用 Spring Boot 2.7.18 和 Maven Wrapper。先按 [部署与迁移](doc/DEPLOYMENT.md) 准备开发库，再在仓库根目录运行：

```bash
export SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:3306/ai_learning'
export SPRING_DATASOURCE_USERNAME='local_user'
export SPRING_DATASOURCE_PASSWORD='replace-with-local-password'
export SPRING_REDIS_HOST=127.0.0.1
# 以下两行仅用于首次生成。保存密钥并在以后启动时复用，已有库先扩容身份证密文列。
export JWT_SECRET="$(openssl rand -hex 32)"
export AES_SECRET_KEY="$(openssl rand -hex 32)"
export FILE_UPLOAD_PATH="$PWD/var/uploads"
./mvnw spring-boot:run
```

默认端口为 8080。使用开发测试账号按 [API 使用指南](API_GUIDE.md) 验证登录。完整批改联调还需启动连接同一数据库的 Python worker。

```bash
./mvnw test
./mvnw clean package
```

## 文档

| 文档 | 内容 |
| --- | --- |
| [API 使用指南](API_GUIDE.md) | 认证、练习上传、结果查询、重跑、OCR 与人工判分 |
| [系统架构](doc/ARCHITECTURE.md) | 模块职责、认证与租户、Java 和 Python 的批改链路 |
| [部署与迁移](doc/DEPLOYMENT.md) | 配置、数据库迁移、联调验证、排障与回滚 |
| [日志指南](LOGGING_GUIDE.md) | 日志配置与定位方式 |

代码变更时按 [AGENTS.md](AGENTS.md) 同步对应文档。
