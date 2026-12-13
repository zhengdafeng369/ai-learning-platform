#!/bin/bash
# 本地三端一键启动 / 停止 / 状态检查
# 用法:
#   ./scripts/dev.sh start    启动 backend(8080)、ocr-service(8000)、admin-web(5174)
#   ./scripts/dev.sh stop     停止三端
#   ./scripts/dev.sh status   查看运行状态
# 可用环境变量覆盖端口：ADMIN_PORT=5175 ./scripts/dev.sh start

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG_DIR="$ROOT/logs"
mkdir -p "$LOG_DIR"

BACKEND_PORT=8080
OCR_PORT=8000
ADMIN_PORT="${ADMIN_PORT:-5174}"

info() { printf '\033[1;34m[INFO]\033[0m %s\n' "$*"; }
ok()   { printf '\033[1;32m[ OK ]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[WARN]\033[0m %s\n' "$*"; }

port_busy() { lsof -ti:"$1" >/dev/null 2>&1; }

kill_port() {
    local pids
    pids="$(lsof -ti:"$1" 2>/dev/null || true)"
    [ -z "$pids" ] && return 0
    echo "$pids" | xargs kill -TERM 2>/dev/null || true
    sleep 2
    pids="$(lsof -ti:"$1" 2>/dev/null || true)"
    [ -n "$pids" ] && echo "$pids" | xargs kill -9 2>/dev/null || true
    ok "端口 $1 已停止"
}

wait_http() {
    local url="$1" name="$2" i
    for i in $(seq 1 40); do
        if curl -fsS -o /dev/null --max-time 2 "$url" 2>/dev/null; then
            ok "$name 就绪：$url"
            return 0
        fi
        sleep 2
    done
    warn "$name 在 80 秒内未就绪，查看日志：$LOG_DIR"
    return 1
}

start() {
    if ! port_busy 3306; then
        warn "MySQL 3306 未监听，backend 与 ocr-service 可能启动失败"
    fi

    if port_busy "$BACKEND_PORT"; then
        info "backend 已在运行（$BACKEND_PORT）"
    else
        info "启动 backend..."
        nohup "$ROOT/backend/start-local.sh" > "$LOG_DIR/backend.log" 2>&1 &
    fi

    if port_busy "$OCR_PORT"; then
        info "ocr-service 已在运行（$OCR_PORT）"
    else
        info "启动 ocr-service..."
        nohup "$ROOT/ocr-service/run.sh" > "$LOG_DIR/ocr-service.log" 2>&1 &
    fi

    if port_busy "$ADMIN_PORT"; then
        info "admin-web 已在运行（$ADMIN_PORT）"
    else
        info "启动 admin-web..."
        ( cd "$ROOT/admin-web" && nohup npm run dev -- --port "$ADMIN_PORT" > "$LOG_DIR/admin-web.log" 2>&1 & )
    fi

    wait_http "http://127.0.0.1:$BACKEND_PORT/api/auth/registration-sms-required" "backend"
    wait_http "http://127.0.0.1:$OCR_PORT/health" "ocr-service"
    wait_http "http://localhost:$ADMIN_PORT/" "admin-web"
    echo
    echo "访问地址："
    echo "  管理端      http://localhost:$ADMIN_PORT"
    echo "  后端 API    http://127.0.0.1:$BACKEND_PORT"
    echo "  OCR 服务    http://127.0.0.1:$OCR_PORT/health"
    echo "日志目录：$LOG_DIR"
}

stop() {
    kill_port "$BACKEND_PORT"
    kill_port "$OCR_PORT"
    kill_port "$ADMIN_PORT"
    pkill -f "python.*main.py" 2>/dev/null || true
}

status() {
    local label url code
    for label in "backend|http://127.0.0.1:$BACKEND_PORT/api/auth/registration-sms-required" \
                 "ocr-service|http://127.0.0.1:$OCR_PORT/health" \
                 "admin-web|http://localhost:$ADMIN_PORT/"; do
        url="${label#*|}"
        label="${label%%|*}"
        code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 "$url" 2>/dev/null || true)"
        [ -z "$code" ] && code=000
        if [ "$code" = "200" ]; then ok "$label $code  $url"; else warn "$label $code  $url"; fi
    done
    port_busy 3306 && ok "MySQL 3306 监听中" || warn "MySQL 3306 未监听"
}

case "${1:-start}" in
    start) start ;;
    stop) stop ;;
    status) status ;;
    *)
        echo "用法: $0 {start|stop|status}"
        exit 1
        ;;
esac
