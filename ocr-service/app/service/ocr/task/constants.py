from app.core.config import config

# ============================================================================
# 任务参数（统一从 app.core.config 读取，值在 .env 中维护）
# ============================================================================
SCAN_INTERVAL = config.task.SCAN_INTERVAL
MAX_CONCURRENT_TASKS = config.task.MAX_CONCURRENT_TASKS
MAX_RETRY_COUNT = config.task.MAX_RETRY_COUNT
PROCESSING_TIMEOUT_MINUTES = config.task.PROCESSING_TIMEOUT_MINUTES

# ============================================================================
# 学科映射（唯一来源在 config.ocr，此处保留原有名字供 pipeline 等导入）
# ============================================================================
# 需要检测图形的学科（阿里云 OCR 完整枚举值）
FIGURE_SUBJECTS = set(config.ocr.FIGURE_SUBJECTS)

# 别名 / 中文 / 小写 → 完整学科编码
MAP_SUBJECT = config.ocr.SUBJECT_ALIAS_MAP

# 完整学科编码 → 阿里云短名
MAP_SUBJECT_SHORT = config.ocr.SUBJECT_SHORT_MAP

# 标准学科编码 -> 中文名（阿里要求的标准格式，权威源）
SUBJECT_CN_NAME = {
    "PrimarySchool_Math": "小学数学", "PrimarySchool_Chinese": "小学语文", "PrimarySchool_English": "小学英语",
    "JHighSchool_Math": "初中数学", "SHighSchool_Math": "高中数学",
    "JHighSchool_Physics": "初中物理", "SHighSchool_Physics": "高中物理",
    "JHighSchool_Chemistry": "初中化学", "SHighSchool_Chemistry": "高中化学",
    "JHighSchool_Biology": "初中生物", "SHighSchool_Biology": "高中生物",
    "JHighSchool_Chinese": "初中语文", "SHighSchool_Chinese": "高中语文",
    "JHighSchool_English": "初中英语", "SHighSchool_English": "高中英语",
    "JHighSchool_History": "初中历史", "SHighSchool_History": "高中历史",
    "JHighSchool_Geography": "初中地理", "SHighSchool_Geography": "高中地理",
    "JHighSchool_Politics": "初中政治", "SHighSchool_Politics": "高中政治",
}


class TaskStatus:
    PENDING = 0
    PROCESSING = 1
    COMPLETED = 2
    FAILED = 3


def map_question_type(type_str: str) -> int:
    mapping = {
        "单选": 1, "单选题": 1, "选择题": 1, "选择": 1,
        "多选": 2, "多选题": 2,
        "判断": 3, "判断题": 3,
        "填空": 4, "填空题": 4,
    }
    return mapping.get(type_str, 5)


def map_error_type(error_str: str):
    if not error_str or error_str == "完全正确":
        return None
    mapping = {
        "概念混淆": 1, "知识缺失": 1, "知识点错误": 1,
        "计算失误": 2, "粗心": 2,
        "审题不清": 3,
        "未作答": 4, "时间不足": 4,
        "解题策略错误": 5, "其他": 5,
    }
    return mapping.get(error_str, 5)


# 错因固定标签：批改结果写在 error_reason 开头，学情报告按标签归类展示。
ERROR_REASON_TAGS = ("计算错误", "概念不清", "步骤缺失", "审题错误", "未作答")
REASON_TAG_BY_ERROR_TYPE = {
    "概念混淆": "概念不清", "知识缺失": "概念不清", "知识点错误": "概念不清",
    "计算失误": "计算错误", "粗心": "计算错误",
    "审题不清": "审题错误",
    "解题策略错误": "步骤缺失", "步骤缺失": "步骤缺失",
    "未作答": "未作答",
}


def tag_error_reason(reason: str, error_type: str = "", grade_status: str = "") -> str:
    """确保错因以固定标签开头；已带标签或无法归类时保持原文。"""
    text_value = (reason or "").strip()
    if not text_value:
        return "【未作答】" if grade_status == "blank" or error_type == "未作答" else ""
    if any(text_value.startswith("【%s】" % tag) for tag in ERROR_REASON_TAGS):
        return text_value
    tag = REASON_TAG_BY_ERROR_TYPE.get((error_type or "").strip(), "")
    if not tag and grade_status == "blank":
        tag = "未作答"
    return "【%s】%s" % (tag, text_value) if tag else text_value



# 阿里云 OCR 接口要求的 Subject 枚举值（严格区分大小写，首字母必须大写）
# 由 MAP_SUBJECT + MAP_SUBJECT_SHORT 自动生成，避免重复维护
def _build_aliyun_subject_map() -> dict:
    m = {}
    for code, short in MAP_SUBJECT_SHORT.items():
        provider_code = code if code.startswith("PrimarySchool_") else short
        m[code] = provider_code
        m[code.lower()] = provider_code
    for alias, code in MAP_SUBJECT.items():
        m[alias] = m.get(code, code)
        m[alias.lower()] = m[alias]
    return m


ALIYUN_SUBJECT_MAP = _build_aliyun_subject_map()
