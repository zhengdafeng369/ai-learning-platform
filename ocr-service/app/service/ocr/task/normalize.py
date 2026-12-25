# pylint: skip-file
"""
切题结果归一化（入库前执行）
============================

解决五类问题：
  1) 题号重复（多张图各自按卷面题号命名，合并后重号）
  2) 小问被当成独立题（（1）（2）应归属上一道大题）
  3) 伪题入库（图注"（第15题）"、碎片"R GAB"、大题标题"二、填空题…"被切成题）
  4) 正文里的数字（小数 0.25、科学计数 8×10³、测量值 sin26.4°）被误判成题号
  5) 题号被彩色栏目标签"🌟中考新变化🌟/🌟新素材🌟"吞掉而漏识别的大题，
     被误并进上一题

操作字段（与本项目 OCR 输出一致）：
  number  —— 卷面题号
  content —— 题干文本
  global_id / page_index / crop_path / options / formulas —— 原样保留

输出说明：
  - 带 page_region 的 Volcano / 本地切题结果保留原题号；缺号只做诊断，不补题
  - 旧文本切分路径仍会全局重编号并重排 global_id
  - 两条路径都会补齐 number_key、type 和 sub_questions 匹配结构
"""
import re

from app.service.ocr.question_text import _strip_options_from_stem
from app.service.ocr.question_matching import apply_question_structure, check_number_format
from app.core.logger import logger

# ==========================================================================
# 正则常量
# ==========================================================================

# 大题类型标题：二、填空题(每小题3分,共15分)  三、解答题(本大题共8个小题,共75分)
_RE_SECTION = re.compile(
    r'^\s*[一二三四五六七八九十]+\s*[、.．]\s*'
    r'(?:选择题|填空题|解答题|计算题|作图题|应用题|判断题)'
)

# 小问：（1）（2）（一）—— 括号内是纯阿拉伯数字或中文数字
_RE_SUB_QUESTION = re.compile(
    r'^\s*[（(]\s*([0-9]{1,2}|[一二三四五六七八九十]{1,3})\s*[)）]'
)

# 图注/标注：（第15题）（2023·河南）（多选）—— 括号内含汉字/年份/题型词
_RE_NOTE = re.compile(
    r'^\s*[（(]\s*(第.{1,4}题|20\d{2}[·\-\s]?.{0,8}|多选|单选|填空|解答|证明|阅读)\s*[)）]'
)

# 选项：A． B． ①
_RE_OPTION = re.compile(r'^\s*([A-H]|[①②③④⑤⑥])\s*[.、．]?\s*')

# 候选大题号：允许前面挂 ≤12 个"非数字字符"（兼容 🌟图标栏目标签），
#   随后是 1~3 位数字 + 分隔符（. 、 ． ) ））。
#   是否真的当作题号，再交给 _looks_like_question_no 做二次终判。
_RE_MAIN_NO = re.compile(
    r'^[^\d]{0,12}?(\d{1,3})\s*([.、．)）])\s*(.*)', re.S
)

# 宽松题号扫描（仅在严格行首解析失败时兜底）：容忍 OCR 给题号加的前导噪声
#   （如 "..1 13.如图"、被图标切脏的 "·2 9.如图"），要求"题号+分隔符+紧跟中文"，
#   据此只救被噪声挡住的真题号；坐标碎片 "50 5 5D C (第15题" 无可解析题号，
#   分隔符右侧不是中文，search 同样不命中，仍会被 _is_figure_junk 判脏丢弃。
_RE_NO_LOOSE = re.compile(
    r'(?<![.\d])(\d{1,2})\s*[.、．]\s*(?=[\u4e00-\u9fff])', re.S
)

# 配图图注（(第15题)/(第 15 题)）专用识别
_RE_FIG_NOTE = re.compile(r'第\s*\d{1,4}\s*题')

# 无题号却应独立成题的"长题干"特征词（用于救回被吞题号的大题，如第20题）
_LONG_STEM_FEATURES = (
    "综合应用", "函数关系", "函数图象", "函数图像",
    "如图", "如图(", "如图（",
)

# 有效字符数阈值：去掉空白和标点后不足此长度 → 判定为碎片
_MIN_STEM_LEN = 5


# ==========================================================================
# 基础工具函数
# ==========================================================================

def _valid_len(s: str) -> int:
    """统计有效字符数（去掉空白与标点）"""
    return len(re.sub(r'[\s\W_]+', '', s or ''))


def _first_line(s: str) -> str:
    """取题干首行用于正则判定（多行题干只看开头的题号特征）"""
    return (s or "").strip().split("\n", 1)[0].strip()


# ==========================================================================
# 碎片判定
# ==========================================================================

def _is_figure_junk(head: str) -> bool:
    """判定是否为图形坐标/图注碎片（如 "50 5 5D C (第15题"）。

    安全铁律：只要块开头能解析出合法大题号（_looks_like_question_no 返回非 None），
    一律判为真题，绝不丢弃 —— 从根本上杜绝把"2.今年…""5.如图…""9.如图…"
    这类带图真题当成图注误杀。仅对"无题号 + 含(第N题)图注"或"无题号 + 几乎无中文
    的坐标数字残留"这两种确定性脏块返回 True。
    """
    head = head or ""
    # 能解析出合法题号 -> 真题，永不丢弃
    if _looks_like_question_no(head):
        return False
    # 无题号且含"(第N题)"图注字样 -> 配图标注碎片
    if _RE_FIG_NOTE.search(head):
        return True
    # 无题号、几乎无中文、只有数字+零散字母且很短 -> 坐标 OCR 残留
    zh = len(re.findall(r'[\u4e00-\u9fff]', head))
    if zh <= 1 and re.search(r'\d', head) and _valid_len(head) <= 12:
        return True
    return False


# ==========================================================================
# 题号识别
# ==========================================================================

def _looks_like_question_no(head: str):
    """判断一段文本开头是否是"真正的卷面大题号"。

    返回 (题号int, 去掉题号后的剩余题干) ；不是题号返回 None。

    与裸正则的区别（针对河南中考卷校准）：
      · 选项行（A．B．①）一律不算题号；
      · 题号必须落在 1~60，0（如 0.25）一律拒；
      · 分隔符是"."且右侧紧跟数字时（小数/年份粘连），
        只有"数字前缀为空或纯符号/图标"才放行 ——
        于是 "8.2026年…"(第8题) 收下，
        而 "参考数据:sin26.4°…" "0.25 h后…" 判为正文测量值，丢弃。
    """
    if not head or _RE_OPTION.match(head):
        return None

    m = _RE_MAIN_NO.match(head)
    if m:
        num_str, sep, rest = m.group(1), m.group(2), m.group(3)
        num = int(num_str)
        if not (1 <= num <= 60):
            return None

        # "." 且右侧紧跟数字 → 疑似小数/科学计数，须看前缀
        if sep == '.' and rest[:1].isdigit():
            prefix = head[:m.start(1)]
            # 前缀为空或仅由空白/标点/图标（非字母数字）构成，才认为是真题号
            if not re.fullmatch(r'[\s\W]*', prefix or ''):
                return None

        remainder = rest.strip()
        if not remainder:
            # 题号单独成行，剩余内容取题号之后的部分
            remainder = head[m.end():].strip()
        return num, remainder

    # 严格行首解析失败 → 容忍 OCR 给题号加的前导噪声（如 "..1 13.如图"），
    #   用宽松正则再扫一次，只救被噪声挡住的真题号。坐标碎片无可解析题号，
    #   此处同样返回 None，仍交由 _is_figure_junk 判脏丢弃。
    m2 = _RE_NO_LOOSE.search(head)
    if not m2:
        return None
    num = int(m2.group(1))
    if not (1 <= num <= 60):
        return None
    prefix = head[:m2.start()]
    # 题号之前若已有≥2个汉字 → 是正文中段粘连的数字，不是题号
    if len(re.findall(r'[\u4e00-\u9fff]', prefix)) >= 2:
        return None
    remainder = head[m2.end():].strip()
    if not remainder:
        return None
    return num, remainder


# ==========================================================================
# 合并辅助函数
# ==========================================================================

def _merge_into_current(current: dict, q: dict, content: str):
    """将新块的内容（文本、选项、公式、手写答案）合并进当前大题。"""
    current["content"] = (current.get("content") or "") + "\n" + content

    current.setdefault("figure_paths", []).extend(q.get("figure_paths") or [])

    # 合并选项（兼容 dict 格式 {"A": "text"} 和 list 格式 ["A. text", ...]）
    if q.get("options"):
        opts = q["options"]
        if isinstance(opts, dict):
            # dict 转 list：[{"label": "A", "text": "..."}]
            opts_list = [{"label": k, "text": str(v)} for k, v in opts.items()]
        elif isinstance(opts, list):
            opts_list = opts
        else:
            opts_list = []
        # current["options"] 可能已经是 dict，需要先转 list
        cur_opts = current.get("options")
        if isinstance(cur_opts, dict):
            cur_list = [{"label": k, "text": str(v)} for k, v in cur_opts.items()]
            current["options"] = cur_list + opts_list
        elif isinstance(cur_opts, list):
            cur_opts.extend(opts_list)
        else:
            current["options"] = opts_list

    # 合并公式
    if q.get("formulas"):
        current.setdefault("formulas", []).extend(q["formulas"])

    # 合并手写答案
    if q.get("student_answer"):
        sa = current.get("student_answer") or ""
        current["student_answer"] = (sa + "\n" + q["student_answer"]).strip()


# ==========================================================================
# 主入口
# ==========================================================================

def normalize_questions(raw_questions: list) -> list:
    """对切题结果做归一化。

    处理步骤：
      1. 丢大题标题（二、填空题…）
      2. 丢图注/来源标注（（第15题）（2023·河南））
      3. 丢图形坐标/图注碎片（"50 5 5D C (第15题"）
      4. 小问合并到当前大题
      5. 真大题号 → 开新题
      6. 选项 → 归入当前题
      7. 无题号长题干独立成题（救回被图标吞掉题号的大题）
      8. 其余 → 续题（跨页/被切断的题干、解答过程、学生手写）
      9. 全局重编号 + global_id 同步重排

    :param raw_questions: OCR 返回的题目列表，每项为 dict，
                          至少含 number / content / global_id / page_index / crop_path
    :return: 归一化后的题目列表，number 全局唯一连续，global_id 同步重排保证唯一
    """
    if not raw_questions:
        return []

    # These entries already have an authoritative printed number and region.
    # Legacy text merging would allow material to cross those boundaries.
    if all("page_region" in question for question in raw_questions):
        result = []
        for idx, question in enumerate(raw_questions, start=1):
            # Seed 切题可能漏标题号（number 为空串），用列表序号兜底，避免 int('') 崩溃
            raw_num = str(question.get("number") or "").strip()
            number = int(raw_num) if raw_num.isdecimal() else idx
            source = "printed" if raw_num.isdecimal() else "inferred"
            result.append(dict(question, number=number, number_source=source))
        for question in result:
            # 题号匹配与题型匹配共用同一结构；小问不拆行，只建立 14-1/14-2 键。
            apply_question_structure(question, type_source="ocr_api")
        check_number_format(result)
        return result

    merged = []  # 最终结果
    current = None  # 当前正在累积的大题

    def flush() -> None:
        nonlocal current
        if current is None:
            return
        if _valid_len(current.get("content", "")) >= _MIN_STEM_LEN:
            options = current.get("options") or []
            if options:
                stem, embedded = _strip_options_from_stem(current["content"])
                if embedded:
                    by_label = {opt["label"]: opt for opt in embedded}
                    by_label.update((opt["label"], opt) for opt in options)
                    current["content"] = stem
                    current["options"] = [by_label[label] for label in sorted(by_label)]
            merged.append(current)
        else:
            logger.info("🗑️ 丢弃碎片切块: %r", (current.get("content") or "")[:30])
        current = None

    def _open_new(q, num=None, content=None):
        """以 q 为模板开一道新大题，去掉题干里的行首题号/图标。"""
        nonlocal current
        current = dict(q)  # 保留 crop_path/position/options 等原字段
        current["sub_questions"] = []
        if num is not None:
            current["raw_no"] = num
        if content is not None:
            current["content"] = content

    for q in raw_questions:
        if q.get("unlinked_continuation"):
            continue
        content = (q.get("content") or "").strip()
        if not content:
            continue

        if q.get("page_qualified_number"):
            flush()
            merged.append(q)
            continue

        head = _first_line(content)

        # ① 大题类型标题（二、填空题…） → 直接丢，绝不占题号
        if _RE_SECTION.match(head):
            logger.info("🗑️ 丢弃大题标题: %r", head[:30])
            continue

        # 补号块来自通用 OCR 的行首题号和坐标；题号已从正文去掉。
        # 原图补录的题干也会去掉题号，两类块都保留已确认的独立题号。
        if (q.get("recovered") or q.get("printed_material_recovered")) and not q.get("number_adjusted"):
            number = str(q.get("original_number") or q.get("number") or "").strip()
            if number.isdecimal() and 1 <= int(number) <= 100:
                flush()
                _open_new(q, num=int(number), content=content)
                continue

        # ② 图注/来源标注 → 直接丢
        if _RE_NOTE.match(head):
            logger.info("🗑️ 丢弃图注/标注: %r", head[:30])
            continue

        # 换页时结构化 OCR 有时将印刷题号排到行中，独立页题号顺序明确时仍保留新题。
        next_number = str(q.get("original_number") or q.get("number") or "")
        previous_number = str((current or {}).get("raw_no") or (current or {}).get("original_number") or "")
        if (current is not None and next_number.isdecimal() and previous_number.isdecimal()
                and int(next_number) == int(previous_number) + 1 and not q.get("number_adjusted")
                and q.get("page_index", 0) > current.get("page_index", 0)
                and not _looks_like_question_no(head)
                and _valid_len(content) >= _MIN_STEM_LEN):
            flush()
            _open_new(q, num=int(next_number), content=content)
            continue

        # ②b 图形坐标/图注碎片 → 整块丢弃
        if _is_figure_junk(head):
            logger.info("🗑️ 丢弃图形/图注碎片: %r", head[:30])
            continue

        # ③ 小问 → 挂到当前大题下
        if _RE_SUB_QUESTION.match(head) and current is not None:
            current.setdefault("sub_questions", []).append(head)
            _merge_into_current(current, q, content)  # 使用统一合并逻辑
            logger.info("🔗 小问合并进第%s题: %r",
                        current.get("number") or current.get("raw_no"), head[:20])
            continue

        # ④ 真大题号 → 开新题（题干去掉行首题号/图标，避免入库残留 "14."）
        parsed = _looks_like_question_no(head)
        if parsed:
            num, remainder = parsed
            flush()
            _, _, tail = content.partition("\n")
            new_content = "\n".join(part for part in (remainder, tail.strip()) if part) or content
            _open_new(q, num=num, content=new_content)
            continue

        # ⑤ 选项 → 归入当前题
        m_opt = _RE_OPTION.match(head)
        if m_opt and current is not None:
            label = m_opt.group(1)
            # text 从头之后开始取，并清除最前面的标点
            text = head[m_opt.end():].lstrip('.、． )）')
            current.setdefault("options", []).append({"label": label, "text": text})
            current["content"] = (current.get("content") or "") + "\n" + content
            continue

        # ⑥ 无题号但篇幅很长的独立大题特征块 → 强制独立成新题
        is_long_independent = (
                current is not None
                and _valid_len(content) > 40
                and any(kw in head for kw in _LONG_STEM_FEATURES)
        )
        if is_long_independent:
            logger.info("🆕 无题号长题干独立成题（疑被图标吞题号）: %r", head[:30])
            flush()
            _open_new(q, num=None, content=content)
            continue

        # ⑦ 其余 → 续题（跨页/被切断的题干、解答过程、学生手写）
        if current is not None:
            _merge_into_current(current, q, content)  # 使用统一合并逻辑，防止答案丢失
        # current 为 None 说明是卷头/姓名栏，忽略

    flush()

    # ⑧ 全局重编号
    for i, q in enumerate(merged, start=1):
        if q.get("page_qualified_number"):
            continue
        page_idx = q.get("page_index", 0) or 0
        q["number"] = i
        q["global_id"] = "p%d_q%d" % (page_idx, i)
        if q.get("number_adjusted"):
            q["number_source"] = "adjusted"
        elif q.get("raw_no") or q.get("original_number"):
            q.setdefault("number_source", "printed")
        else:
            q["number_source"] = "inferred"

    for question in merged:
        apply_question_structure(question, type_source="ocr_api")
    check_number_format(merged)
    logger.info("🧹 切题归一化: %d → %d 题（合并小问/丢弃标题、图注与碎片后）",
                len(raw_questions), len(merged))
    return merged
