"""错因固定标签的统一与兜底测试。"""

from app.service.ocr.task.constants import tag_error_reason


def test_reason_gets_tag_from_error_type():
    assert tag_error_reason("把负号丢了", "计算失误") == "【计算错误】把负号丢了"
    assert tag_error_reason("混淆了导数与积分", "概念混淆") == "【概念不清】混淆了导数与积分"
    assert tag_error_reason("漏写关键步骤", "解题策略错误") == "【步骤缺失】漏写关键步骤"


def test_reason_keeps_existing_tag():
    assert tag_error_reason("【审题错误】看错了问法", "计算失误") == "【审题错误】看错了问法"


def test_blank_answer_gets_blank_tag():
    assert tag_error_reason("", "", "blank") == "【未作答】"


def test_unknown_reason_stays_untagged():
    assert tag_error_reason("整卷题干识别不足", "", "ungraded") == "整卷题干识别不足"
    assert tag_error_reason("", "", "ungraded") == ""
