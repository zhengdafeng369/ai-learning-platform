# pylint: skip-file
"""
试卷上传 + 批改结果入库脚本
==========================
功能：
    1. 检查服务是否已启动；未启动则自动拉起 main.py 并等待健康检查通过
    2. 把试卷图片（可选答题卡图片）以 multipart 形式上传到指定接口
    3. 解析接口返回的识别/批改结果，统计得分与对错数量
    4. 把本次结果写入 MySQL 的 t_practice 表
    5. 脚本结束时停止"由脚本自己拉起"的服务（--keep-server 可保留）

前提：
    - 在项目根目录下执行，使用项目虚拟环境 .venv
    - 数据库里已存在 t_practice 表（由 Java 端建表）

用法示例（PowerShell）：
    # 零参数直接跑：自动使用 uploads\e2e_test 下的试卷 + 答题卡
    .\\.venv\\Scripts\\python.exe scripts\\upload_practice.py

    # 指定学科/学生编号
    .\\.venv\\Scripts\\python.exe scripts\\upload_practice.py `
        --subject SHighSchool_Physics --student-code S001

    # 手动指定图片、服务地址，且不自动启动服务
    .\\.venv\\Scripts\\python.exe scripts\\upload_practice.py `
        --url http://10.0.0.5:8000/api/ocr/recognize `
        --no-start `
        --subject JHighSchool_Math `
        --student-code S002 `
        --paper uploads\\p1.jpg --answer uploads\\a1.jpg

图片自动发现规则（未传 --paper / --answer 时）：
    扫描 uploads\\e2e_test\\ 目录，按文件名自然排序（1、2、10 顺序正确）；
    文件名含 answer / 答题 / 答案 的归为答题卡，其余归为试卷。

参数说明：
    --subject       试卷学科编码，默认 JHighSchool_Math
    --student-code  学生编号，默认自动生成 TEST_日期_时间
    --paper         试卷图片，空格分隔多张；不传则自动发现
    --answer        答题卡图片，可选；不传则自动发现（没有就跳过）
    --url           OCR 接口地址，默认本机 /api/ocr/recognize
    --engine        OCR 引擎：仅支持 volcengine（默认）
    --no-start      不自动启动服务（要求服务已在运行）
    --keep-server   脚本结束后保留服务（默认会停止脚本拉起的服务）
    --timeout       上传请求的读取超时（秒），默认 600
"""

# ============================================================
# 标准库导入
# ============================================================
import argparse
import json
import os
import re
import signal
import subprocess
import sys
import time
from contextlib import ExitStack
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlsplit

# 第三方库：HTTP 客户端（requirements.txt 已包含 requests）
import requests


# ============================================================
# 路径准备：保证能 import app.*（脚本放在 scripts/ 子目录下）
# ============================================================
ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

# Windows 控制台强制 UTF-8，避免 emoji / 中文输出乱码
if sys.platform == "win32":
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

# 先加载 .env（与 main.py 顺序一致），再读配置
import app.core.env  # noqa: F401,E402  # 副作用导入：把 .env 写入 os.environ
from app.core.config import config  # noqa: E402


# ============================================================
# 默认值
# ============================================================
# 默认测试图片目录：未传 --paper 时自动从这里找图
DEFAULT_TEST_DIR = ROOT / "uploads" / "e2e_test"

# 接口支持的上传格式（与 config.upload.ALLOWED_EXTENSIONS 保持一致）
IMAGE_EXTS = {".jpg", ".jpeg", ".png", ".bmp", ".tiff", ".pdf"}

# 文件名含以下关键字 → 视为答题卡（其余都当试卷）
ANSWER_KEYWORDS = ("answer", "答题", "答案")


# ============================================================
# 参数解析
# ============================================================
def parse_args() -> argparse.Namespace:
    """解析命令行参数"""
    default_url = "http://127.0.0.1:%d/api/ocr/recognize" % config.server.PORT

    parser = argparse.ArgumentParser(
        description="启动服务 → 上传试卷图片 → 结果写入 t_practice",
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    parser.add_argument("--subject", default="JHighSchool_Math",
                        help="试卷学科编码，默认 JHighSchool_Math")
    parser.add_argument("--student-code", default=None,
                        help="学生编号，默认自动生成 TEST_日期_时间")
    parser.add_argument("--paper", nargs="*", default=None,
                        help="试卷图片路径，可多个（空格分隔）；不传则自动发现")
    parser.add_argument("--answer", nargs="*", default=None,
                        help="答题卡图片路径，可选；不传则自动发现（没有就跳过）")
    parser.add_argument("--url", default=default_url,
                        help="OCR 接口地址，默认 %s" % default_url)
    parser.add_argument("--engine", default="volcengine", choices=["volcengine"],
                        help="OCR 引擎，仅支持 volcengine")
    parser.add_argument("--no-start", action="store_true",
                        help="不自动启动服务（要求服务已在运行）")
    parser.add_argument("--keep-server", action="store_true",
                        help="脚本结束后保留服务")
    parser.add_argument("--start-timeout", type=int, default=90,
                        help="等待服务启动的超时时间（秒），默认 90")
    parser.add_argument("--timeout", type=int, default=600,
                        help="上传请求读取超时（秒），默认 600")
    return parser.parse_args()


# ============================================================
# 服务生命周期
# ============================================================
def _base_url(url: str) -> str:
    """从接口地址中取出协议+主机端口，例如 http://127.0.0.1:8000"""
    parts = urlsplit(url)
    return "%s://%s" % (parts.scheme, parts.netloc)


def _server_alive(base: str, timeout: float = 2.0) -> bool:
    """探活：/health/live 返回 200 视为已启动"""
    try:
        resp = requests.get("%s/health/live" % base, timeout=timeout)
        return resp.status_code == 200
    except requests.RequestException:
        return False


def _start_server() -> subprocess.Popen:
    """
    拉起服务进程（不继承输出重定向，日志直接打印在当前终端）

    通过 SERVER_RELOAD=false 关闭热重载：
    带 reload 时 uvicorn 会再 fork 一个子进程，脚本难以干净地停止。
    """
    env = os.environ.copy()
    env["SERVER_RELOAD"] = "false"

    print("🚀 服务未运行，正在启动 main.py ...")
    return subprocess.Popen(
        [sys.executable, str(ROOT / "main.py")],
        cwd=str(ROOT),
        env=env,
    )


def _wait_until_ready(proc: subprocess.Popen, base: str, timeout: int) -> None:
    """轮询健康检查，直到服务就绪或超时/进程退出"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        # 启动过程中进程已退出（端口占用、配置错误等）→ 立即失败
        if proc.poll() is not None:
            raise RuntimeError("服务启动失败，进程已退出（退出码 %s）" % proc.returncode)
        if _server_alive(base):
            print("✅ 服务已就绪：%s" % base)
            return
        time.sleep(1)
    raise RuntimeError("等待服务启动超时（%d 秒）" % timeout)


def _stop_server(proc: subprocess.Popen) -> None:
    """停止由脚本拉起的服务进程"""
    if proc.poll() is not None:
        return
    print("🛑 正在停止服务 ...")
    try:
        if sys.platform == "win32":
            # Windows 下 terminate 不保证子进程退出，直接 kill
            proc.kill()
        else:
            proc.send_signal(signal.SIGTERM)
        proc.wait(timeout=15)
    except Exception:
        pass


# ============================================================
# 测试图片自动发现
# ============================================================
def _natural_key(path: Path):
    """自然排序键：让 2.jpg 排在 10.jpg 前面（按数字大小，而不是字符串）"""
    return [int(t) if t.isdigit() else t.lower() for t in re.split(r"(\d+)", path.name)]


def _discover_images(directory: Path) -> Tuple[List[Path], List[Path]]:
    """
    扫描目录，按文件名区分试卷与答题卡

    Args:
        directory: 待扫描目录（默认 uploads/e2e_test）

    Returns:
        (试卷列表, 答题卡列表)，均已按自然顺序排序
    """
    if not directory.is_dir():
        return [], []

    files = [
        p for p in directory.iterdir()
        if p.is_file() and p.suffix.lower() in IMAGE_EXTS
    ]
    files.sort(key=_natural_key)

    papers: List[Path] = []
    answers: List[Path] = []
    for p in files:
        name = p.name.lower()
        if any(k in name for k in ANSWER_KEYWORDS):
            answers.append(p)
        else:
            papers.append(p)
    return papers, answers


# ============================================================
# 上传
# ============================================================
def _check_files(paths: List[str], label: str) -> List[Path]:
    """检查本地文件是否存在，返回 Path 列表"""
    result = []
    for raw in paths:
        p = Path(raw)
        if not p.is_file():
            raise FileNotFoundError("%s不存在: %s" % (label, p))
        result.append(p)
    return result


def _upload(args: argparse.Namespace,
            papers: List[Path],
            answers: List[Path]) -> Dict[str, Any]:
    """
    调用 OCR 接口上传图片

    Returns:
        接口返回的 JSON（含 questions / question_summary / correction_status 等）
    """
    print("📤 上传试卷 %d 张%s → %s" % (
        len(papers),
        "，答题卡 %d 张" % len(answers) if answers else "",
        args.url,
    ))

    # ExitStack：确保所有文件句柄在请求结束后关闭
    with ExitStack() as stack:
        files = []
        for p in papers:
            files.append(("paper_files",
                          (p.name, stack.enter_context(p.open("rb")), "application/octet-stream")))
        for p in answers:
            files.append(("answer_files",
                          (p.name, stack.enter_context(p.open("rb")), "application/octet-stream")))

        resp = requests.post(
            args.url,
            data={"subject": args.subject, "engine": args.engine},
            files=files,
            timeout=(10, args.timeout),
        )

    if resp.status_code != 200:
        # 统一打印接口错误信息，便于定位（400 参数/文件问题，500 服务端异常）
        try:
            detail = resp.json()
        except ValueError:
            detail = resp.text
        raise RuntimeError("接口返回 %d：%s" % (resp.status_code, detail))

    payload = resp.json()
    if not payload.get("success"):
        # OCR 未成功但接口 200：仍继续返回，由调用方决定是否入库
        print("⚠️ 接口 success=false，仍将记录本次结果")
    return payload


# ============================================================
# 统计
# ============================================================
def _calc_stats(payload: Dict[str, Any]) -> Dict[str, Any]:
    """Summarize results using the same awarded points as the grading service."""
    questions = payload.get("questions") or []
    correct = wrong = blank = 0
    points = []

    for q in questions:
        is_correct = q.get("is_correct")
        if is_correct is True or is_correct == "true":
            correct += 1
        elif is_correct is False or is_correct == "false":
            wrong += 1
        else:
            blank += 1

        if q.get("score") is None:
            continue
        value = q.get("student_score")
        if value is None and q.get("error_type") == "未作答":
            value = 0
        if value is not None:
            points.append(float(value))

    return {
        "total": len(questions),
        "correct": correct,
        "wrong": wrong,
        "blank": blank,
        "score": round(sum(points), 2) if questions and len(points) == len(questions) else None,
    }


# ============================================================
# 入库
# ============================================================
def _save_practice(args: argparse.Namespace,
                   payload: Dict[str, Any],
                   stats: Dict[str, Any]) -> int:
    """
    把本次识别/批改结果写入 t_practice

    字段说明：
        status        2 = 已完成（TaskStatus.COMPLETED）
        graded_before 0 = 本脚本只写汇总，未向 t_question 存标准答案，
                         置 0 可避免任务侧误判为"复用题库模式"
        error_msg     批改跳过/失败时记录原因，成功为 NULL

    Returns:
        新插入记录的 id
    """
    # 延迟导入：避免数据库不可用时连"只上传不入库"都无法执行
    from sqlalchemy import text
    from app.db.database import engine

    correction_status = payload.get("correction_status") or "unknown"
    error_msg = None
    if correction_status != "success":
        error_msg = (payload.get("correction_message") or "批改未完成")[:500]

    params = {
        "status": 2,
        "subject": payload.get("subject") or args.subject,
        "student_code": args.student_code,
        "student_score": stats["score"],
        "correct_count": stats["correct"],
        "wrong_count": stats["wrong"],
        "blank_count": stats["blank"],
        "graded_before": 0,
        "error_msg": error_msg,
    }

    sql = text("""
        INSERT INTO t_practice
            (status, subject, student_code, student_score,
             correct_count, wrong_count, blank_count,
             graded_before, error_msg, finish_time)
        VALUES
            (:status, :subject, :student_code, :student_score,
             :correct_count, :wrong_count, :blank_count,
             :graded_before, :error_msg, NOW())
    """)

    with engine.begin() as conn:
        result = conn.execute(sql, params)
        practice_id = int(result.lastrowid)

    print("🗄️ 已写入 t_practice: id=%d" % practice_id)
    return practice_id


# ============================================================
# 主流程
# ============================================================
def main() -> int:
    args = parse_args()

    # ---------------- 0. 确定要上传的图片 ----------------
    paper_paths = args.paper
    answer_paths = args.answer

    # 未指定试卷 → 自动扫描默认测试目录
    if not paper_paths:
        auto_papers, auto_answers = _discover_images(DEFAULT_TEST_DIR)
        if not auto_papers:
            print("❌ 未指定 --paper，且 %s 下没有可用图片" % DEFAULT_TEST_DIR)
            print("   请把试卷图片放到该目录，或用 --paper 显式指定")
            return 2
        paper_paths = [str(p) for p in auto_papers]
        if answer_paths is None:
            answer_paths = [str(p) for p in auto_answers]
        print("📂 自动发现图片：%s（试卷 %d 张，答题卡 %d 张）" % (
            DEFAULT_TEST_DIR, len(auto_papers), len(auto_answers)))

    # 显式传了试卷但没传 --answer → 视为没有答题卡
    if answer_paths is None:
        answer_paths = []

    # 学生编号不传时按时间生成，避免同一学生编号反复覆盖统计
    if not args.student_code:
        args.student_code = "TEST_" + datetime.now().strftime("%Y%m%d_%H%M%S")

    try:
        papers = _check_files(paper_paths, "试卷图片")
        answers = _check_files(answer_paths, "答题卡图片")
    except FileNotFoundError as exc:
        print("❌ %s" % exc)
        return 2

    print("🎯 学科: %s | 学生编号: %s" % (args.subject, args.student_code))

    base = _base_url(args.url)
    server_proc: Optional[subprocess.Popen] = None

    try:
        # ---------------- 1. 确保服务可用 ----------------
        if _server_alive(base):
            print("ℹ️ 检测到服务已在运行：%s" % base)
        elif args.no_start:
            print("❌ 服务未运行，且指定了 --no-start")
            return 3
        else:
            server_proc = _start_server()
            _wait_until_ready(server_proc, base, args.start_timeout)

        # ---------------- 2. 上传图片 ----------------
        payload = _upload(args, papers, answers)

        # ---------------- 3. 统计并入库 ----------------
        stats = _calc_stats(payload)
        practice_id = _save_practice(args, payload, stats)

        # ---------------- 4. 输出摘要 ----------------
        summary = {
            "practice_id": practice_id,
            "student_code": args.student_code,
            "subject": payload.get("subject"),
            "engine": payload.get("engine"),
            "correction_status": payload.get("correction_status"),
            "correction_message": payload.get("correction_message"),
            "question_total": stats["total"],
            "correct": stats["correct"],
            "wrong": stats["wrong"],
            "blank": stats["blank"],
            "student_score": stats["score"],
            "processing_time": payload.get("processing_time"),
            "paper_count": payload.get("paper_count"),
            "answer_count": payload.get("answer_count"),
        }
        print("\n📋 执行结果：")
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        return 0

    except Exception as exc:
        print("❌ 执行失败：%s" % exc)
        return 1
    finally:
        # 只停止由本脚本拉起的服务；别人启动的实例保持不动
        if server_proc is not None and not args.keep_server:
            _stop_server(server_proc)


if __name__ == "__main__":
    raise SystemExit(main())
