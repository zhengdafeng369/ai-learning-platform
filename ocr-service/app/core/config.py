# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
应用配置模块
===========
功能：
    - 定义应用的全局配置参数
    - 支持多环境配置（开发/测试/生产）
    - 从环境变量读取敏感信息

【环境变量加载顺序】
1. main.py 第一行 `import app.core.env` → 触发 .env 文件加载
2. env.py 先加载 `.env`，再根据 ENV 加载 `.env.{ENV}`
3. 然后才 `from app.core.config import config` → 此时所有环境变量已就绪

【设计原则】
- 敏感信息（密钥、密码）必须从环境变量读取，不硬编码
- 环境判断（IS_PRODUCTION 等）在 import 时确定
- 生产环境缺少关键配置会直接报错（fail fast）

【与 database.py 的约定】
`DatabaseConfig.DATABASE_URL` 的读取优先级与 `app/db/database.py` 保持一致：
    DATABASE_URL > 环境特定 URL > 默认值
"""

# ============================================================
# 标准库导入
# ============================================================
import os
from pathlib import Path
from typing import Any, Dict, List


# ============================================================================
# 环境识别
# ============================================================================

class Environment:
    """环境类型常量"""
    DEVELOPMENT = "development"
    TESTING = "testing"
    PRODUCTION = "production"


# 从环境变量读取当前运行环境，默认为开发环境
ENV = os.getenv("ENV", Environment.DEVELOPMENT)

# DEBUG 模式开关
DEBUG = os.getenv("DEBUG", "False").lower() == "true"

# 环境判断标志
IS_TESTING = ENV == Environment.TESTING
IS_DEVELOPMENT = ENV == Environment.DEVELOPMENT
IS_PRODUCTION = ENV == Environment.PRODUCTION

# 临时文件清理开关：开发/测试保留临时文件方便调试
CLEANUP_TEMP_FILES = os.getenv("CLEANUP_TEMP_FILES", "false").lower() == "true"


# ============================================================================
# 安全配置
# ============================================================================

# 开发环境默认密钥（仅用于本地调试，生产环境必须用环境变量）
_DEFAULT_SECRET_KEY = "VWWh27PKoPiiaS8RY-S-F6PUbUhHF8eA7W8cHF6A1AU"

if IS_PRODUCTION:
    SECRET_KEY = os.getenv("SECRET_KEY")
    if not SECRET_KEY:
        raise ValueError("生产环境必须设置 SECRET_KEY 环境变量")
else:
    SECRET_KEY = os.getenv("SECRET_KEY", _DEFAULT_SECRET_KEY)

# 是否正在使用默认密钥（健康检查时据此告警）
IS_DEFAULT_SECRET_KEY = SECRET_KEY == _DEFAULT_SECRET_KEY

# JWT 加密算法
ALGORITHM = "HS256"

# Token 过期时间（分钟）：测试环境用 5 分钟，方便验证过期逻辑
ACCESS_TOKEN_EXPIRE_MINUTES = 5 if IS_TESTING else 60 * 24


# ============================================================================
# 数据库配置
# ============================================================================

class DatabaseConfig:
    """
    数据库配置

    【为什么用 @property】
    DATABASE_URL 需要在环境变量加载后才读取。
    如果用普通类属性，会在 import config 时立即执行，
    那时 .env.dev 还没加载，读到的是默认值。

    【与 database.py 的优先级对齐（重要）】
    database.py 的读取顺序：
        DATABASE_URL > DEV_DATABASE_URL > 硬编码默认
    本类必须保持一致，否则会出现"配置读 A 库、引擎连 B 库"的隐患。

    """

    if IS_TESTING:
        _URL_ENV = "TEST_DATABASE_URL"
        _DEFAULT_URL = "sqlite:///./test.db?check_same_thread=False"
    elif IS_DEVELOPMENT:
        _URL_ENV = "DEV_DATABASE_URL"
        _DEFAULT_URL = "mysql+pymysql://root:root@127.0.0.1:3306/ai_learning"
    else:
        _URL_ENV = "DATABASE_URL"
        _DEFAULT_URL = None

    # ----------------------------------------------------------
    # 引擎 / 连接池参数（database.py 使用，默认值保持改造前行为）
    # ----------------------------------------------------------
    # 取连接前先 ping，自动剔除失效连接
    POOL_PRE_PING = os.getenv("DB_POOL_PRE_PING", "true").lower() == "true"

    # 连接回收时间（秒）：1 小时，避免 MySQL 服务端主动断开
    POOL_RECYCLE = int(os.getenv("DB_POOL_RECYCLE", "3600"))

    # 是否打印 SQL（调试用，默认关闭）
    ECHO = os.getenv("DB_ECHO", "false").lower() == "true"

    # 开发/测试环境引擎创建失败时的 SQLite 兜底地址
    FALLBACK_SQLITE_URL = os.getenv("FALLBACK_SQLITE_URL", "sqlite:///./dev_fallback.db")

    @property
    def DATABASE_URL(self) -> str:
        """
        获取数据库连接 URL

        读取优先级（与 database.py 一致）：
            1. DATABASE_URL（任何环境都优先）
            2. 环境特定 URL（TEST_DATABASE_URL / DEV_DATABASE_URL）
            3. 环境默认值（生产环境无默认值，必须配置）
        """
        url = (
            os.getenv("DATABASE_URL")
            or os.getenv(self._URL_ENV)
            or self._DEFAULT_URL
        )
        if not url and IS_PRODUCTION:
            raise ValueError("生产环境必须设置 DATABASE_URL 环境变量")
        return url


# ============================================================================
# 文件上传配置
# ============================================================================

class UploadConfig:
    """
    文件上传配置

    【为什么图片扩展名单独抽 IMAGE_EXTENSIONS】
    file_util 和 OCR 上传接口均按图片白名单校验。
    两者共用同一份图片白名单，避免出现"file_util 支持 gif、ocr_api 不支持"的漂移。
    """

    # 上传目录：支持环境变量覆盖，默认按环境区分
    _DEFAULT_DIR = "test_uploads" if IS_TESTING else "uploads"
    UPLOAD_DIR = Path(os.getenv("UPLOAD_DIR", _DEFAULT_DIR))

    # 允许上传的图片类型（带点，小写）
    IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".gif", ".tiff", ".webp"}

    # 上传总白名单（图片 + PDF）
    ALLOWED_EXTENSIONS = IMAGE_EXTENSIONS | {".pdf"}

    # 单个文件最大大小（字节）：默认 5MB，可用 UPLOAD_MAX_FILE_SIZE_MB 覆盖
    MAX_FILE_SIZE = int(float(os.getenv("UPLOAD_MAX_FILE_SIZE_MB", "5")) * 1024 * 1024)

    # 整个请求体的大小上限（MB）
    MAX_REQUEST_SIZE_MB = int(os.getenv("MAX_REQUEST_SIZE_MB", "100"))

    # 流式读取上传文件的分块大小（字节），默认 1MB
    READ_CHUNK_SIZE = int(os.getenv("UPLOAD_READ_CHUNK_BYTES", str(1024 * 1024)))

    # 确保目录存在（import 时执行，失败会在启动阶段暴露）
    UPLOAD_DIR.mkdir(parents=True, exist_ok=True)


# ============================================================================
# OCR 配置
# ============================================================================

class OCRConfig:
    """OCR 识别配置（控制 PaddleOCR 本地引擎的行为）"""

    if IS_TESTING:
        USE_ANGLE_CLS = False
        LANG = "en"
        DET_DB_THRESH = 0.5
        SHOW_LOG = False
    else:
        USE_ANGLE_CLS = True
        LANG = "ch"
        DET_DB_THRESH = 0.3
        SHOW_LOG = DEBUG

    # GPU 加速（默认关闭，Mac 用 CPU）
    USE_GPU = os.getenv("USE_GPU", "False").lower() == "true"

    # 识别超时（秒）
    TIMEOUT = 30 if IS_PRODUCTION else 60

    # 本地 PaddleOCR 的 CPU 线程数
    # 线程数过高（默认 10）在大图上容易触发原生崩溃（APPCRASH），4 较稳
    CPU_THREADS = int(os.getenv("OCR_CPU_THREADS", "4"))

    # 本地引擎单页子进程超时（秒）：超时即跳过该页，避免整卷卡死
    LOCAL_PAGE_TIMEOUT = int(os.getenv("OCR_LOCAL_PAGE_TIMEOUT", "300"))

    # ----------------------------------------------------------
    # 图像 / 切题调参（原硬编码在 ocr_service.py，默认值保持不变）
    # ----------------------------------------------------------
    # 单张图片最大像素数（超过则等比例缩小，防止 cv2.imread OOM）
    MAX_IMAGE_PIXELS = int(os.getenv("OCR_MAX_IMAGE_PIXELS", "20000000"))

    # 阿里云多页并发数（OCR QPS 通常 10+，3 并发安全）
    MAX_CONCURRENT_PAPERS = int(os.getenv("OCR_MAX_CONCURRENT_PAPERS", "3"))

    # 本地引擎预处理图片 / 裁剪子图的临时目录
    TEMP_DIR = os.getenv("OCR_TEMP_DIR", "temp_processed")

    # 切题时一道题的最小高度（像素）
    MIN_QUESTION_HEIGHT = int(os.getenv("OCR_MIN_QUESTION_HEIGHT", "60"))

    # 单张图片最多切分的题目数量
    MAX_QUESTIONS = int(os.getenv("OCR_MAX_QUESTIONS", "50"))

    # 选择题裁剪外扩：比例 / 最小像素 / 顶部额外像素
    PAD_RATIO_CHOICE = float(os.getenv("OCR_PAD_RATIO_CHOICE", "0.03"))
    PAD_MIN_CHOICE = int(os.getenv("OCR_PAD_MIN_CHOICE", "12"))
    PAD_TOP_EXTRA_CHOICE = int(os.getenv("OCR_PAD_TOP_EXTRA_CHOICE", "0"))

    # 解答题裁剪外扩：比例 / 最小像素 / 顶部额外像素
    PAD_RATIO_SUBJECTIVE = float(os.getenv("OCR_PAD_RATIO_SUBJECTIVE", "0.06"))
    PAD_MIN_SUBJECTIVE = int(os.getenv("OCR_PAD_MIN_SUBJECTIVE", "25"))
    PAD_TOP_EXTRA_SUBJECTIVE = int(os.getenv("OCR_PAD_TOP_EXTRA_SUBJECTIVE", "30"))

    # 小切片上采样：短边阈值 / 目标短边
    MIN_CROP_SIDE = int(os.getenv("OCR_MIN_CROP_SIDE", "360"))
    UPSCALE_TARGET = int(os.getenv("OCR_UPSCALE_TARGET", "900"))

    # content 短于此长度触发视觉兜底
    SHORT_CONTENT_LEN = int(os.getenv("OCR_SHORT_CONTENT_LEN", "40"))

    # 灰度：主观题是否直接采用切题API的 handed_lines 全文作为学生作答。
    # 关闭时主观题作答仍由独立答题卡或视觉兜底提供，避免图表刻度被误当成答案。
    HANDWRITING_FULL_ANSWER = os.getenv("OCR_HANDWRITING_FULL_ANSWER", "false").lower() in ("1", "true", "yes")

    # 裁剪图"有墨迹"判定阈值
    CROP_MIN_INK_RATIO = float(os.getenv("OCR_CROP_MIN_INK_RATIO", "0.005"))

    # ----------------------------------------------------------
    # 学科映射（唯一来源，合并 ocr_api / task.constants / paper_cut 三处重复）
    # ----------------------------------------------------------
    # 需要检测图形的学科（阿里云 OCR 完整枚举值）
    FIGURE_SUBJECTS = {
        "PrimarySchool_Math", "JHighSchool_Math", "SHighSchool_Math",
        "JHighSchool_Physics", "SHighSchool_Physics",
        "JHighSchool_Chemistry", "SHighSchool_Chemistry",
        "JHighSchool_Biology", "SHighSchool_Biology",
        "JHighSchool_Geography", "SHighSchool_Geography",
    }

    # 完整学科编码 → 阿里云短名（严格首字母大写）
    SUBJECT_SHORT_MAP = {
        "PrimarySchool_Math": "Math", "PrimarySchool_Chinese": "Chinese", "PrimarySchool_English": "English",
        "JHighSchool_Math": "Math", "SHighSchool_Math": "Math",
        "JHighSchool_Physics": "Physics", "SHighSchool_Physics": "Physics",
        "JHighSchool_Chemistry": "Chemistry", "SHighSchool_Chemistry": "Chemistry",
        "JHighSchool_Biology": "Biology", "SHighSchool_Biology": "Biology",
        "JHighSchool_Chinese": "Chinese", "SHighSchool_Chinese": "Chinese",
        "JHighSchool_English": "English", "SHighSchool_English": "English",
        "JHighSchool_History": "History", "SHighSchool_History": "History",
        "JHighSchool_Geography": "Geography", "SHighSchool_Geography": "Geography",
        "JHighSchool_Politics": "Politics", "SHighSchool_Politics": "Politics",
    }

    # 别名 / 中文 / 小写 → 完整学科编码（默认落到初中编码）
    SUBJECT_ALIAS_MAP = {
        "小学数学": "PrimarySchool_Math", "小学语文": "PrimarySchool_Chinese", "小学英语": "PrimarySchool_English",
        "math": "JHighSchool_Math", "数学": "JHighSchool_Math",
        "physics": "JHighSchool_Physics", "物理": "JHighSchool_Physics",
        "chemistry": "JHighSchool_Chemistry", "化学": "JHighSchool_Chemistry",
        "biology": "JHighSchool_Biology", "生物": "JHighSchool_Biology",
        "chinese": "JHighSchool_Chinese", "语文": "JHighSchool_Chinese",
        "english": "JHighSchool_English", "英语": "JHighSchool_English",
        "history": "JHighSchool_History", "历史": "JHighSchool_History",
        "geography": "JHighSchool_Geography", "地理": "JHighSchool_Geography",
        "politics": "JHighSchool_Politics", "政治": "JHighSchool_Politics",
    }


# ============================================================================
# 日志配置
# ============================================================================

class LogConfig:
    """
    日志配置（唯一来源，logger.py 从这里读取）

    【默认级别为什么是 INFO】
    改造前 logger.py 硬编码 INFO，这里保持一致，避免开发环境突然刷 DEBUG 日志。
    需要排查问题时在 .env 设置 LOG_LEVEL=DEBUG 即可。
    """

    # 日志级别：WARNING / INFO / DEBUG / ERROR
    LEVEL = os.getenv("LOG_LEVEL", "WARNING" if IS_TESTING else "INFO")

    # 日志格式：时间 [trace_id] - 模块名 - 级别 - 消息
    FORMAT = os.getenv(
        "LOG_FORMAT",
        "%(asctime)s [%(trace_id)s] - %(name)s - %(levelname)s - %(message)s",
    )

    # 时间格式
    DATE_FORMAT = "%Y-%m-%d %H:%M:%S"

    # 日志目录 / 文件（按日期轮转）
    LOG_DIR = os.getenv("LOG_DIR", "logs")
    LOG_FILE = os.getenv("LOG_FILE") or os.path.join(LOG_DIR, "app.log")

    # 保留的历史日志文件数量（每天一个）
    BACKUP_COUNT = int(os.getenv("LOG_BACKUP_COUNT", "7"))

    # 降到 DEBUG 时需要压回 WARNING 的第三方高频 logger
    NOISY_LOGGERS = [
        "urllib3",
        "requests",
        "matplotlib",
        "PIL",
        "asyncio",
        "sqlalchemy.engine",
    ]


# ============================================================================
# API 配置
# ============================================================================

class APIConfig:
    """API 配置"""

    API_PREFIX = "/api"

    # --------------------------------------------------------------------------
    # CORS 允许来源
    # --------------------------------------------------------------------------
    if IS_PRODUCTION:
        # 生产环境必须显式配置，逗号分隔
        _origins_raw = os.getenv("ALLOWED_ORIGINS", "")
        ALLOWED_ORIGINS: List[str] = [
            o.strip() for o in _origins_raw.split(",") if o.strip()
        ]
    else:
        # 开发/测试允许所有来源，方便前端调试
        ALLOWED_ORIGINS: List[str] = ["*"]

    # --------------------------------------------------------------------------
    # 限流配置（尚未实现，预留）
    # --------------------------------------------------------------------------
    RATE_LIMIT_ENABLED = not IS_TESTING
    if IS_PRODUCTION:
        RATE_LIMIT = "100/hour"
    elif IS_DEVELOPMENT:
        RATE_LIMIT = "1000/hour"
    else:
        RATE_LIMIT = "10000/hour"

    # --------------------------------------------------------------------------
    # 全局 API Key 鉴权（由 AuthMiddleware 使用）
    #
    # 工作原理：
    #   1. main.py 注册 AuthMiddleware（BaseHTTPMiddleware）
    #   2. 每个请求先过中间件，校验 Header 里的 X-API-Key
    #   3. 白名单路径（/health、/docs 等）不受限制
    #
    # 启用方式：
    #   在 .env 中设置：
    #     API_KEY_ENABLED=true
    #     API_KEY=<你的密钥，建议用 openssl rand -hex 32 生成>
    # --------------------------------------------------------------------------
    API_KEY_ENABLED = os.getenv("API_KEY_ENABLED", "false").lower() == "true"
    API_KEY = os.getenv("API_KEY", "")

    # --------------------------------------------------------------------------
    # 公开路径白名单（AuthMiddleware 放行，RequestLogMiddleware 不记录）
    # 合并了改造前 auth.py 与 request_log.py 两份高度重复的白名单
    # --------------------------------------------------------------------------
    PUBLIC_PATHS = {
        "/",
        "/health",
        "/docs",
        "/redoc",
        "/openapi.json",
        "/favicon.ico",
    }

    # 公开路径前缀（静态文件、文档子路径）
    PUBLIC_PATH_PREFIXES = (
        "/static/",
        "/docs/",
        "/redoc/",
    )

    # 请求日志跳过路径（健康检查等，避免刷屏）
    REQUEST_LOG_SKIP_PATHS = PUBLIC_PATHS | {
        "/health/live",
        "/health/ready",
    }

    # trace_id 随机串长度（未透传 X-Request-Id 时生成）
    TRACE_ID_LENGTH = int(os.getenv("TRACE_ID_LENGTH", "12"))


# ============================================================================
# 阿里云配置
# ============================================================================

class AlibabaCloudConfig:
    """
    阿里云相关配置

    包含：
    1. AccessKey（AK/SK）→ 阿里云 OCR 服务
    2. DashScope API Key → 通义千问视觉模型
    3. 各服务的端点地址和模型名（可配置，方便切换区域/模型）
    4. OCR 切片保存目录
    """

    # ----------------------------------------------------------
    # 密钥
    # ----------------------------------------------------------
    # OCR 服务的 AK（获取地址：https://ram.console.aliyun.com/manage/ak）
    ACCESS_KEY_ID = os.getenv("ALIBABA_CLOUD_ACCESS_KEY_ID", "")
    ACCESS_KEY_SECRET = os.getenv("ALIBABA_CLOUD_ACCESS_KEY_SECRET", "")

    # 通义千问视觉模型的 API Key（https://dashscope.console.aliyun.com/apiKey）
    DASHSCOPE_API_KEY = os.getenv("DASHSCOPE_API_KEY", "")

    # ----------------------------------------------------------
    # 服务端点
    # ----------------------------------------------------------
    # OCR 服务端点
    # 华东1-杭州：ocr-api.cn-hangzhou.aliyuncs.com
    # 其他区域：见 https://help.aliyun.com/zh/ocr/support/endpoints
    OCR_ENDPOINT = os.getenv(
        "ALIBABA_CLOUD_OCR_ENDPOINT",
        "ocr-api.cn-hangzhou.aliyuncs.com",
    )

    # DashScope OpenAI 兼容端点（用于视觉模型调用）
    DASHSCOPE_BASE_URL = os.getenv(
        "DASHSCOPE_BASE_URL",
        "https://dashscope.aliyuncs.com/compatible-mode/v1",
    )

    # ----------------------------------------------------------
    # 视觉模型
    # ----------------------------------------------------------
    # 视觉模型名
    # 可选：qwen-vl-max-latest（最新版，推荐）
    #       qwen-vl-plus（便宜但精度略低）
    #       qwen2.5-vl-72b-instruct（更强但更贵）
    # 完整列表：https://help.aliyun.com/zh/model-studio/models
    VISION_MODEL = os.getenv("DASHSCOPE_VISION_MODEL", "qwen-vl-max-latest")

    # ----------------------------------------------------------
    # 切片存储
    # ----------------------------------------------------------
    # OCR 切片保存目录（按试卷文件名分文件夹）
    OCR_CROP_DIR = os.getenv("OCR_CROP_DIR", "outputs/crops")

class AliyunLLMConfig:
    """阿里云 DashScope 文本大模型配置（用于 OCR 结果纠错增强）"""

    # DashScope 原生文本生成 endpoint（非 OpenAI 兼容模式）
    ENDPOINT = os.getenv(
        "ALIYUN_LLM_ENDPOINT",
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation",
    )

    # 模型名称（qwen-turbo / qwen-plus / qwen-max 等）
    MODEL = os.getenv("ALIYUN_LLM_MODEL", "qwen-turbo")

    # 请求超时（秒）
    TIMEOUT = int(os.getenv("ALIYUN_LLM_TIMEOUT", "60"))


# ============================================================================
# 定时任务扫描器配置
# ============================================================================

class DeepSeekConfig:
    """DeepSeek 大模型配置（用于错题批改）"""

    API_KEY = os.getenv("DEEPSEEK_API_KEY", "")
    BASE_URL = os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com")
    MODEL = os.getenv("DEEPSEEK_MODEL", "deepseek-chat")
    VISION_MODEL = os.getenv("DEEPSEEK_VISION_MODEL", "deepseek-flash").strip()

    # 并发批改线程数（太高容易触发 429）
    MAX_CONCURRENT_CORRECTIONS = int(os.getenv("DEEPSEEK_MAX_CONCURRENT", "5"))

    # 单次 API 调用超时（秒）
    API_TIMEOUT = int(os.getenv("DEEPSEEK_API_TIMEOUT", "60"))

    # 最大重试次数（不含首次尝试）
    MAX_API_RETRIES = int(os.getenv("DEEPSEEK_MAX_RETRIES", "2"))

    # 基础 max_tokens（输出被截断时翻倍重试，最大到 MAX_TOKENS_CAP）
    BASE_MAX_TOKENS = int(os.getenv("DEEPSEEK_BASE_MAX_TOKENS", "2048"))
    MAX_TOKENS_CAP = int(os.getenv("DEEPSEEK_MAX_TOKENS_CAP", "8192"))


# ============================================================================
# UmiOCR 配置
# ============================================================================


class TaskConfig:
    """OCR 异步任务扫描器配置"""

    # 扫描间隔（秒）
    SCAN_INTERVAL = int(os.getenv("TASK_SCAN_INTERVAL", "10"))

    # 同时处理的任务数
    MAX_CONCURRENT_TASKS = int(os.getenv("MAX_CONCURRENT_TASKS", "2"))

    # 最大重试次数
    MAX_RETRY_COUNT = int(os.getenv("MAX_RETRY_COUNT", "3"))

    # 任务处理超时（分钟）
    PROCESSING_TIMEOUT_MINUTES = int(os.getenv("PROCESSING_TIMEOUT_MINUTES", "30"))

    # ----------------------------------------------------------
    # 过期文件清理
    # ----------------------------------------------------------
    # 启动后延迟多久开始首次清理（秒）
    CLEANUP_START_DELAY_SECONDS = int(os.getenv("CLEANUP_START_DELAY_SECONDS", "60"))

    # 清理周期（小时）
    CLEANUP_INTERVAL_HOURS = int(os.getenv("CLEANUP_INTERVAL_HOURS", "24"))

    # 上传目录 / 临时目录的保留天数
    FILE_CLEANUP_RETENTION_DAYS = int(os.getenv("FILE_CLEANUP_RETENTION_DAYS", "7"))

    # 裁剪图子目录的保留天数
    CROP_CLEANUP_RETENTION_DAYS = int(os.getenv("CROP_CLEANUP_RETENTION_DAYS", "30"))


# ============================================================================
# 服务启动配置
# ============================================================================

class ServerConfig:
    """uvicorn 启动参数"""

    # 监听地址：0.0.0.0 表示所有网卡
    HOST = os.getenv("SERVER_HOST", "127.0.0.1")

    # 监听端口
    PORT = int(os.getenv("SERVER_PORT", "8000"))

    # 热重载：留空时开发环境自动开启（与改造前一致），非空时按布尔值解析
    _RELOAD_ENV = os.getenv("SERVER_RELOAD", "").strip().lower()
    RELOAD = (
        IS_DEVELOPMENT
        if not _RELOAD_ENV
        else _RELOAD_ENV in ("1", "true", "yes", "on")
    )

    # 日志级别：留空时 DEBUG=true 用 debug，否则 info
    LOG_LEVEL = os.getenv("SERVER_LOG_LEVEL") or ("debug" if DEBUG else "info")


# ============================================================================
# 统一配置类
# ============================================================================

class Config:
    """
    统一配置类

    用法：
        from app.core.config import config
        config.database.DATABASE_URL    # 数据库 URL（property，触发 getter）
        config.upload.UPLOAD_DIR        # 上传目录
        config.OCR_ENGINE               # 当前 OCR 引擎

    【为什么子配置都是实例化（带括号）】
    含 @property 的类（如 DatabaseConfig）必须实例化，
    否则通过类访问 property 返回的是 property 对象本身而不是值。
    """

    # 环境信息
    ENV = ENV
    DEBUG = DEBUG
    IS_TESTING = IS_TESTING
    IS_DEVELOPMENT = IS_DEVELOPMENT
    IS_PRODUCTION = IS_PRODUCTION
    CLEANUP_TEMP_FILES = CLEANUP_TEMP_FILES

    # OCR 引擎选择（唯一来源）
    OCR_ENGINE = os.getenv("OCR_ENGINE", "baidu")

    # 安全配置
    SECRET_KEY = SECRET_KEY
    IS_DEFAULT_SECRET_KEY = IS_DEFAULT_SECRET_KEY
    ALGORITHM = ALGORITHM
    ACCESS_TOKEN_EXPIRE_MINUTES = ACCESS_TOKEN_EXPIRE_MINUTES

    # 子配置（全部实例化，确保 property 能正常触发）
    database = DatabaseConfig()
    upload = UploadConfig()
    ocr = OCRConfig()
    log = LogConfig()
    api = APIConfig()
    alibaba_cloud = AlibabaCloudConfig()
    aliyun_llm = AliyunLLMConfig()
    deepseek = DeepSeekConfig()
    task = TaskConfig()
    server = ServerConfig()

    @classmethod
    def get_info(cls) -> Dict[str, Any]:
        """
        获取配置摘要（用于调试和健康检查）

        只返回非敏感信息。数据库只显示协议名（mysql/sqlite）。
        """
        try:
            db_url = cls.database.DATABASE_URL
            db_type = db_url.split("://")[0] if db_url else None
        except Exception as e:
            db_type = "unknown(%s)" % e

        return {
            "environment": cls.ENV,
            "debug": cls.DEBUG,
            "ocr_engine": cls.OCR_ENGINE,
            "cleanup_temp_files": cls.CLEANUP_TEMP_FILES,
            "database": db_type,
            "upload_dir": str(cls.upload.UPLOAD_DIR),
            "ocr_lang": cls.ocr.LANG,
            "rate_limit_enabled": cls.api.RATE_LIMIT_ENABLED,
            "cors_origins_count": len(cls.api.ALLOWED_ORIGINS),
            "aliyun_ocr_configured": bool(cls.alibaba_cloud.ACCESS_KEY_ID),
            "aliyun_vision_configured": bool(cls.alibaba_cloud.DASHSCOPE_API_KEY),
            "is_default_secret_key": cls.IS_DEFAULT_SECRET_KEY,
            "api_key_enabled": cls.api.API_KEY_ENABLED,
        }


# ============================================================================
# 全局配置实例
# ============================================================================
config = Config()