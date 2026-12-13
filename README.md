# ai-learning-platform

AI 试卷识别与批改平台。单仓库包含三个子项目：Java 业务服务端、Vue 前端/管理后台、Python OCR 与批改服务。三者独立构建、源码互不 import，跨端只走 HTTP 接口并共用 MySQL。

## 目录结构

| 目录 | 角色 | 技术栈 | 默认端口 |
| --- | --- | --- | --- |
| [backend](backend/) | 业务 API、认证与权限、组卷练习、判分、学情、计费 | Java 17 / Spring Boot 2.7 / Maven | 8080 |
| [admin-web](admin-web/) | 教师、学生、机构管理员的 Web 端 | Vue 3 / TypeScript / Element Plus / Vite | 5174（本地联调用 5175） |
| [ocr-service](ocr-service/) | 试卷切题、作答识别、批改执行与切片输出 | Python 3.9 / FastAPI | 8000 |

## 运行链路

```
浏览器 → admin-web ──/api 代理──→ backend ──→ MySQL
                                     ↑
                       轮询任务状态  │  共享 t_practice / t_question / t_student_answer
                                     │
                              ocr-service ──→ outputs/crops（题目切片）
```

- Java 与 Python 之间没有 HTTP 调用，通过共享库的练习状态交接：Java 建单（status=0）→ Python 扫描抢占（status=1）→ 切题与批改写回题目、作答 → 完成（status=2/3）。
- 切片默认写在 `ocr-service/outputs/crops`，backend 按 `practice.crop-root` 读取，默认值 `../ocr-service/outputs/crops`，可用环境变量 `PRACTICE_CROP_ROOT` 覆盖为绝对路径。

## 环境要求

- JDK 17、Maven（使用仓库内的 `./mvnw`）
- Node.js 20.19 或更新版本
- Python 3.9（`ocr-service/requirements.txt` 锁定依赖）
- MySQL 8、Redis（backend 依赖）

## 启动顺序

### 1. 基础服务

先启动 MySQL 与 Redis，并按 [backend 部署文档](backend/doc/DEPLOYMENT.md) 准备 `ai_learning` 库。

### 2. backend（8080）

```bash
cd backend
set -a && . ./.env && set +a        # 加载数据库、JWT_SECRET 等配置
./mvnw spring-boot:run
```

- `JWT_SECRET` 必须为至少 64 字节的非默认值，缺失会启动失败。
- 也可以打包运行：`./mvnw -DskipTests package && java -jar target/ai-learning-0.0.1-SNAPSHOT.jar`。
- 验证：`curl -fsS http://127.0.0.1:8080/api/auth/registration-sms-required`。

### 3. ocr-service（8000）

```bash
cd ocr-service
# 运行时固定 Python 3.9（本机为 conda 环境 ail-py39），不要用默认 python3
/opt/anaconda3/envs/ail-py39/bin/python -m venv .venv && source .venv/bin/activate
python -m pip install -r requirements.txt
test -f .env || cp .env.example .env   # 配置 DATABASE_URL、百度 OCR、DeepSeek 等
python main.py
```

- 验证：`curl -fsS http://127.0.0.1:8000/health`，返回 `status: ready` 表示数据库、任务扫描、OCR 路由正常。
- 依赖同一份 MySQL；未配置数据库时只能验证 HTTP 路由，后台批改任务不会运行。

### 4. admin-web（5174）

```bash
cd admin-web
npm ci
npm run dev
```

- 打开 `http://localhost:5174`，`/api` 与 WebSocket 由 Vite 代理到 `http://127.0.0.1:8080`，需先启动 backend。
- 手机联调：`npm run dev -- --host <Mac 局域网 IP> --port 5175 --strictPort`。
- 注意 Vite 只监听 localhost，访问用 `http://localhost:5174`，不要用 `127.0.0.1`。

## 一键启动脚本

仓库根目录提供 [scripts/dev.sh](scripts/dev.sh)，按 MySQL → backend → ocr-service → admin-web 的顺序拉起三端：

```bash
./scripts/dev.sh start              # 启动三端（默认 admin-web 端口 5174）
ADMIN_PORT=5175 ./scripts/dev.sh start
./scripts/dev.sh status             # 检查三端健康状态
./scripts/dev.sh stop               # 停止三端
```

各端也可单独启动：

| 子项目 | 脚本 | 说明 |
| --- | --- | --- |
| backend | `./start-local.sh` | 加载 `.env` 后启动，缺少 `.env` 会直接退出 |
| ocr-service | `./run.sh [dev\|stop\|install]` | 自动选择已装依赖的 3.9 解释器，`dev` 为热重载模式 |
| admin-web | `npm run dev` | 无独立脚本，端口由 Vite 参数控制 |

## 端口一览

| 端口 | 服务 |
| --- | --- |
| 8080 | backend API |
| 5174 / 5175 | admin-web 开发服务器 |
| 8000 | ocr-service |
| 3306 | MySQL（backend 与 ocr-service 共用） |

## 开发约定

- 三个子项目源码互不引用，跨端只走 HTTP；改动跨两个以上子项目时先列清单。
- 接口变更同步更新对应文档：backend 看 [API 使用指南](backend/API_GUIDE.md)，ocr-service 看 [API](ocr-service/doc/API.md)。
- 每个子项目的约定见各自的 `AGENTS.md`，仓库级规则见 [project_rules](.trae/rules/project_rules.md)。
- 构建产物（`target/`、`dist/`、`node_modules/`）、模型文件、`.env` 一律不提交。

## 各端文档

| 子项目 | 文档 |
| --- | --- |
| backend | [README](backend/README.md)、[API 使用指南](backend/API_GUIDE.md)、[系统架构](backend/doc/ARCHITECTURE.md)、[部署与迁移](backend/doc/DEPLOYMENT.md) |
| admin-web | [README](admin-web/README.md) |
| ocr-service | [README](ocr-service/README.md)、[API](ocr-service/doc/API.md)、[OCR 与批改流程](ocr-service/doc/OCR_PIPELINE.md)、[部署与迁移](ocr-service/doc/DEPLOYMENT.md) |
