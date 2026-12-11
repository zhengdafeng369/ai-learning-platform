#!/bin/bash
# retest.sh - 一键重启测试脚本（支持全量模式 / 复用模式）

set -euo pipefail

PORT="8000"
MAIN="main.py"
CROP_DIR="/Users/ph/PycharmProjects/aiLearn/outputs/crops"
LOG_DIR="./logs"

DB_HOST="127.0.0.1"
DB_PORT="3306"
DB_USER="root"
DB_PASS="root"
DB_NAME="ai_learning"

# ==========================================
# 🌟 参数解析说明
# 用法: ./retest.sh [PRACTICE_ID] [MODE]
#
# MODE 可选值：
#   full      (默认) 全量首测模式：清空题库，重新调用大模型生成标准答案
#   reuse     复用题库模式：保留题库标准答案，仅清空学生作答记录（测试极速批改）
#   no-reset  跳过数据库重置，直接重启服务
# ==========================================
PRACTICE_ID="${1:-2123371586424733698}"
MODE="${2:-full}" # 默认全量首测

RESET_DB="1"
if [ "${MODE}" = "no-reset" ]; then
    RESET_DB="0"
    MODE="no-reset"
elif [ "${MODE}" != "reuse" ]; then
    MODE="full" # 防呆，传错都按 full 处理
fi

cd "$(dirname "$0")"
mkdir -p "${LOG_DIR}"
LOG_FILE="${LOG_DIR}/retest_$(date +%Y%m%d_%H%M%S).log"

info() { printf '\033[1;34m[INFO]\033[0m %s\n' "$*"; }
ok()   { printf '\033[1;32m[ OK ]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[WARN]\033[0m %s\n' "$*"; }
fail() { printf '\033[1;31m[FAIL]\033[0m %s\n' "$*"; exit 1; }

# ========== 步骤 1：检查 MySQL ==========
info "步骤 1/5：检查 MySQL 是否运行"
if mysqladmin ping -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" --silent >/dev/null 2>&1; then
    ok "MySQL 已在运行"
else
    warn "MySQL 未运行，尝试启动..."
    if command -v mysql.server >/dev/null 2>&1; then
        mysql.server start || fail "mysql.server 启动失败"
    elif [ -x "/usr/local/mysql/support-files/mysql.server" ]; then
        sudo /usr/local/mysql/support-files/mysql.server start || fail "官方路径启动失败"
    elif command -v brew >/dev/null 2>&1; then
        brew services start mysql || fail "brew 启动失败"
    else
        fail "找不到 mysql.server 或 brew，请手动启动 MySQL"
    fi

    i=1
    while [ "$i" -le 20 ]; do
        if mysqladmin ping -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" --silent >/dev/null 2>&1; then
            ok "MySQL 启动成功"
            break
        fi
        sleep 1
        i=$((i+1))
    done
    [ "$i" -le 20 ] || fail "MySQL 启动超时"
fi

if ! mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" "${DB_NAME}" -e "SELECT 1" >/dev/null 2>&1; then
    fail "无法连接数据库 ${DB_NAME}"
fi
ok "数据库 ${DB_NAME} 连接正常"

# ========== 步骤 2：执行 SQL 重置逻辑 ==========
if [ "${RESET_DB}" = "1" ]; then
    info "步骤 2/5：执行 SQL 重置逻辑（针对 id=${PRACTICE_ID}，模式=${MODE}）"

    # 先备份
    BACKUP_FILE="${LOG_DIR}/${DB_NAME}_backup_$(date +%Y%m%d_%H%M%S).sql"
    if mysqldump -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" --single-transaction "${DB_NAME}" > "${BACKUP_FILE}" 2>/dev/null; then
        ok "数据库已备份 -> ${BACKUP_FILE}"
    else
        fail "备份失败，已中止"
    fi

    # 1) 重置 t_practice 表的状态
    info "1) 重置 t_practice 表状态..."

    # 如果是复用模式，设定 graded_before = 1
    if [ "${MODE}" = "reuse" ]; then
        GRADED_VAL=1
    else
        GRADED_VAL=0
    fi

    mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" "${DB_NAME}" -e "
        UPDATE t_practice
        SET status = 0, retry_count = 0, error_msg = NULL,
            correct_count = 0, wrong_count = 0, blank_count = 0,
            student_score = NULL, graded_before = ${GRADED_VAL}, update_time = NOW()
        WHERE id = ${PRACTICE_ID};
    " 2>/dev/null || fail "重置 t_practice 状态失败"
    ok "t_practice 状态已重置 (graded_before=${GRADED_VAL})"

    # 2) 清理旧数据
    if [ "${MODE}" = "reuse" ]; then
        info "2) 当前为复用模式，保留 t_question 标准答案，仅删除旧的学生答题记录..."
        mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" "${DB_NAME}" -e "
            DELETE FROM t_student_answer WHERE exam_activity_id = ${PRACTICE_ID};
        " 2>/dev/null || fail "删除旧学生答题记录失败"
        ok "旧的学生答题记录已清除，题库标准答案已保留"
    else
        info "2) 当前为全量首测模式，删除旧的题目和答案..."
        mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" "${DB_NAME}" -e "
            DELETE FROM t_student_answer WHERE exam_activity_id = ${PRACTICE_ID};
            DELETE FROM t_question WHERE exam_activity_id = ${PRACTICE_ID};
        " 2>/dev/null || fail "删除旧数据失败"
        ok "旧题目和答案已删除"
    fi

    # 3) 确认图片还在
    info "3) 确认图片路径..."
    IMAGE_INFO="$(mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -p"${DB_PASS}" -N -B -e "
        SELECT CONCAT(image_type, ': ', file_path) FROM t_practice_image
        WHERE practice_id = ${PRACTICE_ID};
    " 2>/dev/null || true)"

    if [ -n "${IMAGE_INFO}" ]; then
        ok "图片路径确认："
        echo "${IMAGE_INFO}" | while read -r line; do
            echo "  - ${line}"
        done
    else
        warn "未找到图片记录，请检查 t_practice_image 表"
    fi

    if [ -d "${CROP_DIR}" ]; then
        ok "切片目录已保留：${CROP_DIR}"
    else
        mkdir -p "${CROP_DIR}"
        warn "切片目录不存在，已创建"
    fi

    find ./app -name "__pycache__" -type d -prune -exec rm -rf {} + 2>/dev/null || true
    ok "已清理 __pycache__"
else
    info "步骤 2/5：跳过数据重置"
fi

# ========== 步骤 3：语法编译校验 ==========
info "步骤 3/5：语法编译校验"
if python -m compileall -q ./app/; then
    ok "编译通过"
else
    fail "编译失败，已中止"
fi

if python -c "import app.core.config" 2>/dev/null; then
    ok "配置模块可导入"
else
    warn "config 导入失败，继续尝试启动"
fi

# ========== 步骤 4：停止旧服务 ==========
info "步骤 4/5：停止占用 ${PORT} 端口的旧进程"
PIDS="$(lsof -ti:"${PORT}" 2>/dev/null || true)"
if [ -n "${PIDS}" ]; then
    echo "${PIDS}" | xargs kill -TERM 2>/dev/null || true
    sleep 3
    PIDS="$(lsof -ti:"${PORT}" 2>/dev/null || true)"
    if [ -n "${PIDS}" ]; then
        warn "强制结束：${PIDS}"
        echo "${PIDS}" | xargs kill -9 2>/dev/null || true
        sleep 1
    fi
    ok "旧进程已停止"
else
    info "没有运行中的进程"
fi
pkill -f "python.*${MAIN}" 2>/dev/null || true
sleep 1

# ========== 步骤 5：启动新服务 ==========
info "步骤 5/5：启动服务（日志：${LOG_FILE}）"

export PYTHONUNBUFFERED=1
nohup python -u "${MAIN}" > "${LOG_FILE}" 2>&1 &
NEW_PID=$!

i=1
while [ "$i" -le 30 ]; do
    if lsof -ti:"${PORT}" >/dev/null 2>&1; then
        ok "服务已启动，PID=${NEW_PID}"
        break
    fi
    sleep 1
    i=$((i+1))
done
[ "$i" -le 30 ] || fail "30秒内端口未就绪，查看：tail -50 ${LOG_FILE}"

sleep 2
if ps -p "${NEW_PID}" > /dev/null; then
    ok "进程存活，可以上传试卷测试"
    echo "----------------------------------------"
    echo "当前测试模式: ${MODE}"
    echo "实时看日志（推荐）： tail -f ${LOG_FILE}"
    echo "只看关键行： tail -f ${LOG_FILE} | grep -E 'cost|批改|入库|失败|超时|token|裁判'"
    echo "退出实时查看：按 Ctrl + C"
    echo "----------------------------------------"
else
    fail "进程已退出，最后30行日志："
    tail -30 "${LOG_FILE}"
fi