# ocr-service Python OCR 与批改服务

ocr-service 接收试卷和答题卡图片，识别题目及学生作答，并生成批改结果。Java 服务负责练习上传、结果查询和重跑请求；Python 服务从共享 MySQL 领取任务并写回结果。Python 也提供直接上传图片、同步返回结果的接口。

## 本地启动

在仓库根目录使用与当前锁定依赖兼容的 Python 解释器。使用本地 OCR 时，安装前确认 `paddlepaddle==2.6.2` 支持所用的操作系统、CPU 架构和 Python 版本。

```bash
# 运行时固定 Python 3.9（本机为 conda 环境 ail-py39），用默认 python3（3.12）会装不上锁定依赖
/opt/anaconda3/envs/ail-py39/bin/python -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
test -f .env || cp .env.example .env
```

在 `.env` 中设置 `ENV=development`。联调批改任务时，将 `DATABASE_URL` 指向已迁移的开发 MySQL，配置百度 OCR 应用的 `BAIDU_OCR_API_KEY` 与 `BAIDU_OCR_SECRET_KEY`。批改另需配置 `DEEPSEEK_API_KEY` 和账户可用的 `DEEPSEEK_MODEL`。首次联调前，按部署手册核对共享表结构与图片路径。

```bash
python main.py
curl -fsS http://127.0.0.1:8000/health
```

跑测试：

```bash
source .venv/bin/activate
python -m pip install pytest      # 测试运行器不在 requirements.txt 里
pytest                            # 由 pytest.ini 指定 testpaths=tests 与 pythonpath=.
```

注意别用系统或 conda base 的 `pytest`（Python 3.12）：那里的解释器没有 `fitz`、`paddleocr` 等锁定依赖，会报 `No module named 'fitz'`。

在仓库根目录也可以直接跑 `ocr-service/.venv/bin/pytest`：根目录 `pytest.ini` 已把收集范围限定为 `ocr-service/tests` 并补上 `pythonpath`。该文件不切换解释器，仍需用 venv 里的 Python 3.9。

默认监听 `127.0.0.1:8000`，开发环境可通过 `/docs` 查看请求字段。仅验证 HTTP 路由时，可用 `ENV=development OVERRIDE_ENV_SPECIFIC=false DATABASE_URL=sqlite:// python main.py` 启动。SQLite 模式会跳过后台任务扫描。

依赖中的 PyMuPDF 用于在整卷批改前读取公开原版 PDF。DOCX 使用 Python 标准库解析。启用方式见 [部署文档](doc/DEPLOYMENT.md#试卷参考资料自动补全)。

用一张脱敏试卷调用 [API 文档](doc/API.md) 中的同步识别示例，核对 `success`、`questions` 和 `correction_status`。验证整卷任务时，通过 Java 上传并查询练习结果。

## 千问网页版 OCR 兜底

在 Python 服务环境安装可选依赖，并在同一台机器启动专用 Chrome。

```bash
python -m pip install -r requirements-qwen-web.txt
python -m scripts.start_qwen_web_browser
```

首次在专用窗口登录千问，保留浏览器运行，再重启 Python 服务加载代码。主 OCR 失败时，后台会通过该网页会话上传需要恢复的原图或题目切片。配置和排障见 [部署文档](doc/DEPLOYMENT.md)。

## 文档

| 文档 | 内容 |
| --- | --- |
| [API](doc/API.md) | Python 同步接口和 Java 练习接口 |
| [OCR 与批改流程](doc/OCR_PIPELINE.md) | 数据流、题库复用、任务状态和重跑行为 |
| [部署与数据库迁移](doc/DEPLOYMENT.md) | 环境变量、迁移顺序、上线验证、排障和回滚 |
| [文档索引](doc/README.md) | 架构、开发约定和设计资料 |

涉及接口、批改流程、配置或数据库的变更，在同一个提交或 PR 中同步相应文档。对应关系见 [AGENTS.md](AGENTS.md)。


在管理端「系统管理 → AI 运行设置」测试百度主线路。在批改结果中打开「人工判分」，可将千问网页版返回的结构化复核结果导入草稿，并对照原图确认后保存。

存量题库索引可先进行只读预检，再于发布窗口重建。

```bash
python -m scripts.backfill_question_lookup
python -m scripts.backfill_question_lookup --apply
```

学科网专用浏览器下载命令、会员券与储值配置见 [部署与数据库迁移](doc/DEPLOYMENT.md#专用浏览器下载试卷)。
