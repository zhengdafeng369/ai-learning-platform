"""Deduplicated platform notices for confirmed provider disruptions."""
from sqlalchemy import text

from app.core.logger import logger

_ALERTS = {
    "baidu_ocr_unavailable": (
        "AI 服务告警｜百度 OCR 调用异常",
        "百度 OCR 调用或探测失败。请在 AI 成本核算查看最近探测结果并检查百度凭证、配额和账号余额，恢复后用测试图验证。",
    ),
    "aliyun_ocr_unavailable": (
        "AI 服务告警｜阿里云 OCR 调用异常",
        "阿里云 OCR 调用或探测失败。请在 AI 成本核算查看最近探测结果，恢复后用测试图验证。",
    ),

    "aliyun_ocr_expired": (
        "AI 服务告警｜阿里云 OCR 服务已过期",
        "阿里云 OCR 拒绝了识别请求。请在阿里云控制台检查 OCR 服务状态和资源包，恢复后先用测试图验证切题，再重新批改失败试卷。",
    ),
    "dashscope_arrearage": (
        "AI 服务告警｜百炼账号欠费受限",
        "百炼返回 Arrearage，视觉模型调用不可用。请到阿里云「费用与成本」检查欠费和可用额度，恢复服务后先用测试图验证。",
    ),
    "dashscope_auth": (
        "AI 服务告警｜百炼鉴权异常",
        "百炼返回鉴权或权限错误。请检查 API Key、工作空间及模型授权。",
    ),
    "dashscope_unavailable": (
        "AI 服务告警｜百炼调用异常",
        "百炼调用出现限流、超时或服务端错误。请检查调用额度和服务状态。",
    ),
}


def notify_provider_issue(issue: str) -> bool:
    """Store one notice per issue every six hours, including across worker processes."""
    from app.db.database import engine

    if engine.dialect.name != "mysql":
        return False
    title, body = _ALERTS[issue]
    lock = "ailearn:ai-notice:" + issue
    try:
        with engine.connect() as connection:
            if connection.execute(text("SELECT GET_LOCK(:lock, 0)"), {"lock": lock}).scalar() != 1:
                return False
            try:
                result = connection.execute(text("""
                    INSERT INTO t_system_notice (scope_id, audience, title, body)
                    SELECT 0, 'SUPER_ADMIN', :title, :body
                    WHERE NOT EXISTS (
                        SELECT 1 FROM t_system_notice
                        WHERE scope_id=0 AND audience='SUPER_ADMIN' AND title=:title
                          AND created_at >= NOW() - INTERVAL 6 HOUR
                    )
                    """), {"title": title, "body": body})
                connection.commit()
                return result.rowcount == 1
            finally:
                connection.execute(text("SELECT RELEASE_LOCK(:lock)"), {"lock": lock})
    except Exception as error:
        logger.warning("AI 服务告警写入失败，issue=%s，errorType=%s", issue, type(error).__name__)
        return False
