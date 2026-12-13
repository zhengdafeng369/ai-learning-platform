#!/bin/bash

# ============================================================================
# OCR 与批改服务 - 快速启动脚本
# ============================================================================
#
# 使用方法:
#   ./run.sh              # 启动应用
#   ./run.sh dev          # 开发模式（自动重启）
#   ./run.sh stop         # 停止占用 8000 端口的服务
#   ./run.sh install      # 安装依赖
#
# ============================================================================

set -e

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_DIR"

PORT="${SERVER_PORT:-8000}"

# 颜色定义
GREEN=$'\033[0;32m'
BLUE=$'\033[0;34m'
YELLOW=$'\033[1;33m'
NC=$'\033[0m' # No Color

# 解释器选择：优先使用装好依赖的虚拟环境，避免激活空环境导致 uvicorn 缺失
# 顺序：.venv → venv → $AIL_PYTHON → anaconda ail-py39
pick_python() {
    local candidate
    for candidate in ".venv/bin/python" "venv/bin/python" "${AIL_PYTHON:-}" \
                     "/opt/anaconda3/envs/ail-py39/bin/python"; do
        [ -n "$candidate" ] || continue
        [ -x "$candidate" ] || continue
        if "$candidate" -c "import uvicorn, fastapi" >/dev/null 2>&1; then
            PYTHON="$candidate"
            return 0
        fi
        echo -e "${YELLOW}⚠️  $candidate 缺少依赖，跳过${NC}"
    done
    return 1
}

if ! pick_python; then
    PYTHON=""
fi

# 首次启动提醒：.env 不入库，缺失时批改任务不会运行
check_env() {
    if [ ! -f .env ]; then
        echo -e "${YELLOW}⚠️  未找到 .env，批量批改任务不会启动。${NC}"
        echo -e "${YELLOW}   可执行 cp .env.example .env 后填写 DATABASE_URL、OCR 与模型密钥。${NC}"
    fi
}

require_python() {
    if [ -z "$PYTHON" ]; then
        echo -e "${YELLOW}❌ 未找到可用解释器：需要 Python 3.9 且已安装 requirements.txt${NC}"
        echo -e "${YELLOW}   先执行：python3.9 -m venv .venv && ./run.sh install${NC}"
        exit 1
    fi
}

# ============================================================================
# 启动函数
# ============================================================================
start_app() {
    require_python
    check_env
    echo -e "${BLUE}════════════════════════════════════════════════════════${NC}"
    echo -e "${GREEN}🚀 启动 OCR 与批改服务${NC}"
    echo -e "${BLUE}════════════════════════════════════════════════════════${NC}"

    "$PYTHON" main.py
}

# ============================================================================
# 开发模式启动（自动重启）
# ============================================================================
start_dev() {
    require_python
    check_env
    echo -e "${BLUE}════════════════════════════════════════════════════════${NC}"
    echo -e "${GREEN}🔧 开发模式启动 (自动重启)${NC}"
    echo -e "${BLUE}════════════════════════════════════════════════════════${NC}"

    "$PYTHON" -m pip install watchfiles 2>/dev/null || true

    "$PYTHON" -m uvicorn main:app --host "${SERVER_HOST:-127.0.0.1}" --port "$PORT" --reload
}

# ============================================================================
# 停止服务
# ============================================================================
stop_app() {
    local pids
    pids="$(lsof -ti:"${PORT}" 2>/dev/null || true)"
    if [ -z "$pids" ]; then
        echo -e "${YELLOW}端口 ${PORT} 上没有运行中的服务${NC}"
        return 0
    fi
    echo -e "${YELLOW}停止端口 ${PORT} 的进程：${pids}${NC}"
    echo "$pids" | xargs kill -TERM 2>/dev/null || true
    sleep 2
    pids="$(lsof -ti:"${PORT}" 2>/dev/null || true)"
    if [ -n "$pids" ]; then
        echo "$pids" | xargs kill -9 2>/dev/null || true
    fi
    echo -e "${GREEN}✅ 已停止${NC}"
}

# ============================================================================
# 安装依赖
# ============================================================================
install_deps() {
    echo -e "${YELLOW}📦 安装依赖项...${NC}"
    local py="${PYTHON:-${AIL_PYTHON:-/opt/anaconda3/envs/ail-py39/bin/python}}"
    if [ ! -x "$py" ]; then
        py="python3"
    fi
    if ! "$py" -c 'import sys; sys.exit(0 if sys.version_info[:2] == (3, 9) else 1)' 2>/dev/null; then
        echo -e "${YELLOW}需要 Python 3.9，当前解释器：$("$py" -V 2>&1)${NC}"
        echo -e "${YELLOW}请先创建 3.9 环境：python3.9 -m venv .venv${NC}"
        exit 1
    fi
    "$py" -m pip install -r requirements.txt
    echo -e "${GREEN}✅ 依赖安装完成${NC}"
}

# ============================================================================
# 显示帮助
# ============================================================================
show_help() {
    cat << EOF
${BLUE}════════════════════════════════════════════════════════${NC}
OCR 与批改服务 - 快速启动脚本
${BLUE}════════════════════════════════════════════════════════${NC}

用法:
    ./run.sh              启动应用
    ./run.sh dev          开发模式 (自动重启)
    ./run.sh stop         停止服务
    ./run.sh install      安装依赖
    ./run.sh help         显示此帮助信息

环境说明:
    - 应用地址: http://localhost:${PORT}
    - 健康检查: http://localhost:${PORT}/health
    - API文档: http://localhost:${PORT}/docs

常用 API 端点:
    POST   /api/ocr/recognize     - 图片OCR识别
    GET    /health                - 服务健康检查

更多信息:
    查看 README.md 了解启动与配置
    查看 doc/OCR_PIPELINE.md 了解批改流程

${BLUE}════════════════════════════════════════════════════════${NC}
EOF
}

# ============================================================================
# 主逻辑
# ============================================================================
case "${1:-}" in
    dev)
        start_dev
        ;;
    stop)
        stop_app
        ;;
    install)
        install_deps
        ;;
    help|--help|-h)
        show_help
        ;;
    *)
        start_app
        ;;
esac
