# 项目总览
单仓库 ai-learning-platform，包含三个子项目，各自独立构建，源码互不 import，跨端只走 HTTP 接口。

## backend —— Java 业务服务端
- Maven 构建（有 mvnw 用 ./mvnw），默认端口 8080
- 只改本目录，不引用 Node/Python 源码

## admin-web —— Vue 前端/管理后台
- npm 管理依赖，启动 npm run dev
- 只改本目录

## ocr-service —— Python OCR 与批改服务
- 虚拟环境 .venv（已忽略），依赖见 requirements.txt
- 模型文件不入库，路径走 .env
- 切片默认输出到本目录的 outputs/crops，供 backend 读取
- 只改本目录

## 通用约定
- 改动跨两个以上子项目时，先列清单再动手
- 接口变更同步更新 docs/api/
- 构建产物、模型文件、.env 一律不提交
