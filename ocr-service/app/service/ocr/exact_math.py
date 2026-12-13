"""Exact solutions for supported mathematics problems with a controlled syntax."""
import re
import unicodedata
from fractions import Fraction

from app.service.ocr.choice_answers import option_map


def quadratic_root_parameter(stem, options):
    value = re.sub(r"[\s$]", "", stem.replace("x²", "x^2").replace("x^{2}", "x^2"))
    value = unicodedata.normalize("NFKC", value).replace("−", "-")
    match = re.fullmatch(
        r"已知x=(-?\d+)是关于x的方程x\^2-mx=(-?\d+),?的一个根,则m的值为[。.]?", value)
    if not match or not int(match[1]):
        return None
    root, constant = map(int, match.groups())
    answer = Fraction(root ** 2 - constant, root)
    labels = [label for label, option in option_map(options).items()
              if unicodedata.normalize("NFKC", option).replace("−", "-").strip("$") == str(answer)]
    if len(labels) != 1:
        return None
    return {"complete": True, "standard_answer": labels[0],
            "solution_steps": [f"代入 x={root}，得到 ({root})²−({root})m={constant}。",
                               f"移项得 ({root})m={root ** 2 - constant}，所以 m={answer}，选 {labels[0]}。"],
            "knowledge_points": ["一元二次方程的根"]}


def even_quadratic_solution(stem, options):
    value = unicodedata.normalize("NFKC", stem.replace("x²", "x^2")).replace("−", "-")
    value = re.sub(r"[\s$]", "", value).replace("x^{2}", "x^2")
    value = value.replace(r"\mathbb{R}", "R").replace(r"\left", "").replace(r"\right", "").replace(r"\in[", "∈[")
    value = re.sub(r"\\frac\{(\d+)\}\{(\d+)\}", r"\1/\2", value)
    match = re.fullmatch(
        r"已知f\(x\)是定义域为R的偶函数,f\(x\)\+f\(x-(\d+)\)=0,且当"
        r"x∈\[(\d+(?:/\d+)?),(\d+(?:/\d+)?)\]时,?f\(x\)=x\^2\+ax\+b,则"
        r"(?:\(\)|a,b的值为)?[。.]?", value,
    )
    if not match:
        return None
    try:
        shift, left, right = map(Fraction, match.groups())
    except ZeroDivisionError:
        return None
    midpoint, zero = shift, shift * 3 / 2
    mirror = 2 * midpoint - left
    if not (0 < shift and shift / 2 <= left < midpoint < mirror <= right == zero):
        return None
    a = -2 * midpoint
    b = -(zero ** 2 + a * zero)
    labels = [label for label, text in option_map(options).items()
              if unicodedata.normalize("NFKC", text).replace("−", "-").strip("$") == f"a={a},b={b}"]
    if len(labels) != 1:
        return None
    return {
        "complete": True, "standard_answer": labels[0],
        "knowledge_points": ["函数的奇偶性", "函数的对称性", "二次函数求系数"],
        "solution_steps": [
            f"由偶性和 f(x+{shift})=−f(x)，得到 f({shift / 2})=0，再平移 {shift} 得 f({zero})=0。",
            f"由偶性和两次平移得 f({2 * shift}−x)=f(x)。取 x={left}，得到 f({left})=f({mirror})。",
            f"两点均在二次函数区间。将它们代入并相减，得到 a=−({left}+{mirror})={a}。",
            f"把 x={zero} 和 a={a} 代入 f({zero})=0，得 b={b}，对应选项 {labels[0]}。",
        ],
    }


def rhombic_frustum_solution(stem, options):
    value = re.sub(r"[\s$]", "", unicodedata.normalize("NFKC", stem))
    value = value.replace(r"60^{\circ}", "60°").replace(r"\sqrt{3}", "√3")
    match = re.fullmatch(
        r"已知棱台的上、下底面均是(?:有)?一个内角为60°的菱形,上、下底面的边长分别为"
        r"(\d+),(\d+),该棱台的高为√3,则其体积为", value,
    )
    if not match:
        return None
    upper, lower = map(int, match.groups())
    if min(upper, lower) <= 0 or upper == lower:
        return None
    total = Fraction(upper ** 2 + upper * lower + lower ** 2, 2)
    labels = _rational_options(options, total)
    if len(labels) != 1:
        return None
    return {
        "complete": True, "standard_answer": labels[0],
        "knowledge_points": ["菱形的面积", "棱台的体积"],
        "solution_steps": [
            f"菱形面积为边长的平方乘 sin60°，两底面积分别为 {upper ** 2}√3/2 和 {lower ** 2}√3/2。",
            f"由棱台体积公式 V=h(S₁+√(S₁S₂)+S₂)/3，代入 h=√3，得到 V=({upper ** 2}+{upper * lower}+{lower ** 2})/2={total}。",
            f"体积对应选项 {labels[0]}。",
        ],
    }


def _rational_options(options, total):
    labels = []
    for label, option in option_map(options).items():
        raw = option.strip("$")
        fraction = re.fullmatch(r"\\frac\{(\d+)\}\{(\d+)\}", raw)
        if fraction:
            raw = "/".join(fraction.groups())
        try:
            if Fraction(raw) == total:
                labels.append(label)
        except (ValueError, ZeroDivisionError):
            continue
    return labels


def second_quadrant_double_angle_solution(stem, options):
    value = re.sub(r"[\s$]", "", unicodedata.normalize("NFKC", stem)).replace(",", "")
    value = value.replace(r"\alpha", "α").replace(r"\sin", "sin").replace(r"\cos", "cos")
    value = value.replace(r"\frac{1+sinα}{2-cosα}", "(1+sinα)/(2-cosα)")
    match = re.fullmatch(
        r"已知α为第二象限角(\d+)sin2αcosα=(\d+)sinαcos2α则\(1\+sinα\)/\(2-cosα\)=",
        value,
    )
    if not match:
        return None
    first, second = map(int, match.groups())
    if not 0 < first < second:
        return None
    cosine_squared = Fraction(second, 2 * (second - first))
    sine_squared = 1 - cosine_squared
    # For this exact relation the numerator is half the denominator.
    if sine_squared <= 0 or cosine_squared != 4 * sine_squared:
        return None
    labels = _rational_options(options, Fraction(1, 2))
    if len(labels) != 1:
        return None
    return {
        "complete": True, "standard_answer": labels[0],
        "knowledge_points": ["三角函数的倍角公式", "同角三角函数的基本关系"],
        "solution_steps": [
            f"展开 sin 2α 和 cos 2α。第二象限 sin α > 0，约去 sin α 后得 {2 * first}cos²α = {second}(2cos²α−1)。",
            f"所以 cos²α = {cosine_squared}，sin²α = {sine_squared}。由第二象限的符号可知 cos α = −2sin α。",
            f"代入后分母 2−cos α = 2(1+sin α)，所求比值为 1/2，对应选项 {labels[0]}。",
        ],
    }


def parabola_equilateral_choices(stem, options):
    """Verify a printed family of parabola/line propositions using exact arithmetic."""
    def compact(value):
        value = unicodedata.normalize("NFKC", value.replace("²", "^2")).replace("−", "-")
        value = re.sub(r"[\s$]", "", value)
        value = value.replace("^{2}", "^2").replace(r"\triangle", "△")
        value = re.sub(r"\\sqrt\{(\d+)\}", r"√\1", value)
        return re.sub(r"\\frac\{([^{}]+)\}\{(\d+)\}", r"\1/\2", value)

    match = re.fullmatch(
        r"已知抛物线E:y\^2=(\d+)x,斜率为k\(k>0\)的直线l经过点\(-(\d+),0\),"
        r"等边三角形ABC的顶点A在E上,顶点B,C均在l上[.,。]下列结论正确的有",
        compact(stem),
    )
    if not match or len(options) != 4:
        return None
    p, d = Fraction(int(match[1]), 4), int(match[2])
    if p <= 0 or d <= 0:
        return None
    verified = {}
    seen = set()
    for option in options:
        label, value = option["label"], compact(option["text"]).rstrip("。.")
        if found := re.fullmatch(r"E的准线方程为x=-(\d+)", value):
            kind = "directrix"
            valid = int(found[1]) == p
        elif found := re.fullmatch(r"若l与E没有公共点,则k>√(\d+)", value):
            kind = "discriminant"
            valid = int(found[1]) == p / d
        elif value == "若l与E的唯一公共点为B,则E的焦点在直线AB上":
            kind = "tangent"
            valid = False
        elif found := re.fullmatch(r"若k=(\d+),则△?ABC(?:的)?面积的最小值(?:为|是|=)?√3/(\d+)", value):
            kind = "area"
            slope, denominator = int(found[1]), int(found[2])
            if not slope or not denominator:
                return None
            gap = slope * d - p / slope
            if gap <= 0:
                return None
            coefficient = gap ** 2 / (3 * (slope ** 2 + 1))
            valid = coefficient == Fraction(1, denominator)
        else:
            return None
        if kind in seen:
            return None
        seen.add(kind)
        verified[label] = valid
    answer = "".join(sorted(label for label, valid in verified.items() if valid))
    if not answer or len(verified) != 4:
        return None
    return {
        "standard_answer": answer,
        "solution_steps": [
            f"写成 y²=4px，得 p={p}，准线为 x=−{p}。",
            f"联立 y=k(x+{d}) 和抛物线。判别式小于零等价于 k²>{p/d}。",
            "相切时令 A 为原点、B 为切点。AB 经过原点且斜率非零，焦点在 x 轴正半轴，所以 AB 不经过焦点。",
            f"设 A=(y²/(4p),y)。代入选项给出的 k，配方可得点到直线的最小距离为 ({gap})/√{1+slope**2}。"
            f"它是等边三角形的高，最小面积为高的平方除以 √3，即 {coefficient}√3。",
            f"与本卷取值相符的选项为 {answer}。",
        ],
        "knowledge_points": [{"name": "抛物线的标准方程"}, {"name": "点到直线的距离"}],
    }



def verify_numeric_fill(stem, answer):
    value = re.sub(r"[\s$]", "", unicodedata.normalize("NFKC", stem))
    value = re.sub(r"(?<!\d)\.|\.(?!\d)", "", value)
    value = value.replace(r"\{", "").replace(r"\}", "")
    value = re.sub(r"_\{(\w+)\}", r"_\1", value)
    if found := re.fullmatch(
            r"记S_n为等差数列a_n的前n项和若a_1=(-?\d+),a_(\d+)=(-?\d+),则S_(\d+)=", value):
        first, index, term, count = map(int, found.groups())
        if index <= 1 or count <= 0:
            return None
        difference = Fraction(term - first, index - 1)
        total = count * (2 * first + (count - 1) * difference) / 2
        expected = str(total)
        steps = [f"公差 d=({term}−({first}))/({index}−1)={difference}。",
                 f"S_{count}={count}×[2×({first})+({count}−1)×({difference})]/2={total}。"]
        point = "等差数列前 n 项和"
    elif found := re.fullmatch(
            r"若函数f\(x\)=2\^\{?x\}?\+2\^\{(\d+)-x\}-m有两个零点,则m的取值范围是", value):
        exponent = int(found[1])
        if exponent % 2 or exponent > 20:
            return None
        threshold = 2 ** (1 + exponent // 2)
        expected = f"({threshold},+∞)"
        steps = [f"令 t=2^x>0，零点方程等价于 t²−mt+{2**exponent}=0。",
                 f"两个不同正根要求 m>0 且判别式大于零，故 m>{threshold}。"]
        point = "指数函数零点"
    else:
        return _inscribed_triangle_area(value, answer)
    if re.sub(r"\s+", "", unicodedata.normalize("NFKC", answer)).strip("$") != expected:
        return None
    return {"standard_answer": expected, "solution_steps": steps, "knowledge_points": [{"name": point}]}


def _inscribed_triangle_area(stem, answer):
    stem = re.sub(r"\\sqrt\{(\d+)\}", r"√\1", stem)
    stem = stem.replace(r"\pi", "π").replace(r"\triangle", "△")
    match = re.fullmatch(
        r"已知球O的体积为4√3π,A,B,C,D四点均在球O的球面上,△ABC为等边三角形,"
        r"DA=DB=DC=√([1-9]\d?),则△ABC的面积为", stem)
    if not match:
        return None
    d2 = int(match[1])
    radius_squared = d2 - Fraction(d2 ** 2, 12)
    if radius_squared <= 0:
        return None
    coefficient = 3 * radius_squared / 4
    mark = re.sub(r"[\s$]", "", unicodedata.normalize("NFKC", answer))
    mark = re.sub(r"\\sqrt\{3\}", "√3", mark)
    written = re.fullmatch(r"\\frac\{(\d*)√3\}\{([1-9]\d*)\}|(\d*)√3(?:/([1-9]\d*))?", mark)
    if not written:
        return None
    numerator, denominator = written.group(1, 2) if written[1] is not None else written.group(3, 4)
    if Fraction(int(numerator or 1), int(denominator or 1)) != coefficient:
        return None
    numerator = "" if coefficient.numerator == 1 else str(coefficient.numerator)
    denominator = f"/{coefficient.denominator}" if coefficient.denominator != 1 else ""
    return {
        "standard_answer": f"{numerator}√3{denominator}",
        "solution_steps": [
            "由球的体积公式得球半径 R=√3。D 到三个顶点等距，球心 O 和 D 都在过 △ABC 外心且垂直于其平面的直线上。",
            f"设 D 到平面 ABC 的距离为 h，△ABC 的外接圆半径为 r。由 h²+r²={d2} 和 (R−h)²+r²=R²，得 2Rh={d2}。",
            f"代回得 r²={radius_squared}。等边三角形边长为 √3r，面积为 3√3r²/4，即 {numerator}√3{denominator}。",
        ],
        "knowledge_points": [{"name": "球的体积"}, {"name": "等边三角形面积"}],
    }
