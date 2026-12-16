package com.ai.learning.modules.practice.service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 参数化模板题生成器：按题目种类（kind）与序号（index）确定性地生成题干、选项与答案，
 * 不依赖数据库、Spring 与模型，因此可在任何线程安全调用。
 *
 * <p>边界：模板题面向「同类题」场景，只覆盖有限题型（三角形、幂运算、统计比较、平行四边形证明等），
 * 生成结果不含标准答案之外的讲解推导，也不能作为题库的已校验题源；
 * 需要讲评时应调用 AI 或已审核题库。删除/重排 kind 会改变历史题目的对应关系，需保持兼容。
 */
public final class SimilarExerciseTemplates {
    private SimilarExerciseTemplates() {}

    public record Point(String id, double x, double y) {}
    public record Shape(String type, List<Point> points, int lengthA, int lengthB, List<String> steps) {}
    public record Exercise(String stem, String hint, String answer, String explanation, Shape shape, List<String> choices, boolean written) {
        public Exercise {
            choices = choices == null ? List.of() : List.copyOf(choices);
        }

        public Exercise(String stem, String hint, String answer, String explanation, Shape shape) {
            this(stem, hint, answer, explanation, shape, List.of(), false);
        }
    }

    static Exercise variant(String kind, int index, boolean choice) {
        int a = index % 9 + 2;
        int b = (index / 3) % 7 + 3;
        int c = index % 5 + 2;
        int d = 2 + index % 4;
        switch (kind) {
            case "TRIANGLE_SIDES" -> b = a + 2 + index % 8;
            case "TRIANGLE_ANGLES", "TRIANGLE_EXTERIOR" -> {
                a = 8 + index % 16;
                b = 19 + index % 12;
            }
            case "ZERO_POWER" -> a = 4 + index % 6;
            case "STATISTICS_COMPARISON" -> a = 1 + index % 3;
            case "PARALLELOGRAM_PROOF" -> a = 2 + index % 7;
            case "RECTANGLE_TRANSLATION" -> {
                a = 3 + index % 4;
                b = 2 + (index / 4) % 5;
            }
            case "RIGHT_TRIANGLE" -> {
                int[][] sides = {{5, 12}, {8, 15}, {7, 24}, {9, 12}, {12, 16}, {10, 24}};
                var pair = sides[index % sides.length];
                a = pair[0];
                b = pair[1];
            }
        }
        return build(kind, a, b, c, d, choice);
    }

    static Exercise build(String kind, int a, int b, int c, int d, boolean singleChoice) {
        var exercise = build(kind, a, b, c, d);
        if (!singleChoice) return exercise;
        List<String> distractors = switch (kind) {
            case "TRIANGLE_SIDES" -> List.of(String.valueOf(2*a), String.valueOf(2*a+1),
                    String.valueOf(b-a), String.valueOf(a+b));
            case "TRIANGLE_ANGLES" -> List.of(String.valueOf(a+b), String.valueOf(180-b),
                    String.valueOf(a), String.valueOf(b), String.valueOf(180-a));
            case "TRIANGLE_EXTERIOR" -> List.of(String.valueOf(180-a-b), String.valueOf(Math.abs(a-b)),
                    String.valueOf(a), String.valueOf(b));
            case "SIGNED_SUM" -> List.of("-" + (a+b), String.valueOf(a+b), String.valueOf(a-b), String.valueOf(-a));
            case "RECTANGLE_TRANSLATION" -> List.of("(" + a + "," + b + ")", "(" + (-2*a) + "," + b + ")",
                    "(" + (-a) + ",0)");
            case "ZERO_POWER" -> List.of("0", String.valueOf(a), "-1");
            case "ARITHMETIC" -> List.of(String.valueOf((a+b)*c-d), String.valueOf(a+b*c+d),
                    String.valueOf(a+b+c-d), String.valueOf(a-b*c-d), String.valueOf((a+b)*(c+d)));
            case "LINEAR" -> List.of(String.valueOf(a*c+b), String.valueOf(a*c), reduced(a*c+2*b,a),
                    reduced(a*c+b,a), String.valueOf(-c));
            case "FRACTION" -> List.of(reduced(a+c,b+d), reduced(a+c,b*d), reduced(a*d+b*c,b+d),
                    reduced(a*d+b*c,b), reduced(a*d+b*c,d), reduced(a*d+b*c,b*d+1));
            case "RIGHT_TRIANGLE" -> List.of(String.valueOf(a+b), String.valueOf(a*a+b*b),
                    String.valueOf(Math.abs(a-b)), String.valueOf(Math.max(a,b)));
            case "MIDSEGMENT" -> List.of(String.valueOf(a), String.valueOf(a*2), reduced(a,4));
            case "CIRCLE" -> List.of(String.valueOf(a), String.valueOf(4*a),
                    String.valueOf(a*a), String.valueOf(a*2+1));
            default -> throw new IllegalArgumentException("该题型暂不支持生成选项");
        };
        var choices = new ArrayList<String>();
        choices.add(exercise.answer());
        for (String candidate : distractors) {
            if (choices.stream().noneMatch(choice -> matches(candidate, choice))) choices.add(candidate);
            if (choices.size() == 4) break;
        }
        if (choices.size() != 4) throw new IllegalArgumentException("未能生成四个互异的选项");
        Collections.shuffle(choices);
        return new Exercise(exercise.stem(), "请选择一个答案", exercise.answer(), exercise.explanation(), exercise.shape(), choices, false);
    }

    /**
     * 按题型与四个整型参数确定性地构造一道模板题（题干、提示、答案、解析与可选图形）。
     * <p>
     * 纯函数，无副作用，不访问数据库与模型。生成的题只能用于「同类题」场景，不能当作已校验题库题源。
     *
     * @param kind 题型编码，必须是本类已支持的 kind（如 TRIANGLE_SIDES、LINEAR）
     * @param a    第一个参数，取值 1–30
     * @param b    第二个参数，取值 1–30
     * @param c    第三个参数，取值 1–30
     * @param d    第四个参数，取值 1–30
     * @return 不含选项、非书面题的模板题实例
     * @throws IllegalArgumentException 参数越界、题型未支持，或该题型的参数组合不成立（如两条边未由短到长）
     */
    public static Exercise build(String kind, int a, int b, int c, int d) {
        if (a < 1 || a > 30 || b < 1 || b > 30 || c < 1 || c > 30 || d < 1 || d > 30)
            throw new IllegalArgumentException("出题参数超出范围");
        return switch (kind) {
            case "TRIANGLE_SIDES" -> {
                if (a >= b) throw new IllegalArgumentException("两条已知边须由短到长");
                yield new Exercise("一个三角形的两条边分别长 " + a + " cm 和 " + b
                        + " cm。若第三条边的长度是整数厘米，它有多少种可能的取值？",
                        "请输入取值个数", String.valueOf(2*a-1),
                        "设第三边长为 $x$ cm。由三角形三边关系，$" + (b-a) + "<x<" + (a+b)
                                + "$，开区间内有 " + (2*a-1) + " 个整数。", null);
            }
            case "TRIANGLE_ANGLES" -> new Exercise("一个三角形的两个内角分别为 " + a + "° 和 " + b + "°，第三个内角是多少度？",
                    "请输入度数", String.valueOf(180-a-b),
                    "三角形的内角和为 180°，第三个内角为 180° − " + a + "° − " + b + "° = " + (180-a-b) + "°。", null);
            case "TRIANGLE_EXTERIOR" -> new Exercise("一个三角形的某个外角与两个内角不相邻，这两个内角分别为 "
                    + a + "° 和 " + b + "°。这个外角是多少度？", "请输入度数", String.valueOf(a+b),
                    "三角形的一个外角等于与它不相邻的两个内角之和，因此外角为 "
                            + a + "° + " + b + "° = " + (a+b) + "°。", null);
            case "SIGNED_SUM" -> {
                if (a > 12 || b > 12 || a == b) throw new IllegalArgumentException("气温参数无效");
                yield new Exercise("某地早晨的气温是 $" + (-a) + "^\\circ\\mathrm{C}$，中午比早晨升高了 $"
                        + b + "^\\circ\\mathrm{C}$。中午的气温是多少？", "请输入气温数值（摄氏度）",
                        String.valueOf(b-a), "升高用正数表示，计算 $(" + (-a) + ")+" + b + "=" + (b-a) + "$。", null);
            }
            case "ZERO_POWER" -> {
                if (a < 4 || a > 9) throw new IllegalArgumentException("零指数幂参数无效");
                yield new Exercise("计算 $(" + a + "-\\pi)^0$。", "请输入计算结果", "1",
                        "因为 $" + a + "-\\pi\\ne 0$，根据非零数的零次幂等于 1，得 $(" + a + "-\\pi)^0=1$。", null);
            }
            case "RECTANGLE_TRANSLATION" -> {
                if (a < 3 || a > 6 || b < 2 || b > 6) throw new IllegalArgumentException("矩形参数无效");
                yield new Exercise("如图，矩形 $OABC$ 的边 $OC$ 在 $x$ 轴正半轴上，边 $OA$ 在 $y$ 轴正半轴上。"
                        + "对角线 $OB$、$AC$ 交于点 $P$，$OA=" + b + "$，$OC=" + (2*a)
                        + "$。将矩形向左平移，使点 $P$ 的对应点落在 $y$ 轴上，求点 $A$ 的对应点坐标。",
                        "请输入坐标，如 (-1,2)", "(" + (-a) + "," + b + ")",
                        "矩形两条对角线互相平分，因此 $P$ 的横坐标为 $" + (2*a) + "\\div2=" + a
                                + "$。将 $P$ 移到 $y$ 轴需向左平移 $" + a + "$ 个单位，$A$ 的对应点坐标为 $(" + (-a) + "," + b + ")$。",
                        new Shape("rectangle", List.of(new Point("O",0,0),new Point("A",0,b),
                                new Point("B",2*a,b),new Point("C",2*a,0)), 2*a,b,
                                List.of("以原点和坐标轴为基准画矩形。","连接两条对角线，交点记为 P。","沿水平方向拖动矩形，观察交点和各顶点的变化。")));
            }
            case "STATISTICS_COMPARISON" -> statistics(a);
            case "PARALLELOGRAM_PROOF" -> {
                if (a < 2 || a > 8) throw new IllegalArgumentException("平行四边形参数无效");
                yield new Exercise(
                    "如图，在平行四边形 $JKLM$ 中，点 $N$ 在边 $KL$ 上，连接 $JN$。"
                    + "（1）用无刻度直尺和圆规在平行四边形内作射线 $LP$，使 $\\angle MLP=\\angle KJN$，"
                    + "记射线 $LP$ 与边 $JM$ 的交点为 $P$，保留作图痕迹。"
                    + "（2）比较 $KN$ 与 $MP$ 的长度，并写出证明。",
                    "", "KN = MP",
                    "复制 $\\angle KJN$，以 $L$ 为顶点、$LM$ 为一边取平行四边形内的射线。"
                    + "由平行四边形性质，$JK=LM$，$\\angle JKN=\\angle LMP$；"
                    + "由作图，$\\angle KJN=\\angle MLP$。根据角边角，"
                    + "$\\triangle JKN\\cong\\triangle LMP$，所以 $KN=MP$。",
                    new Shape("parallelogram", List.of(new Point("J",0,4),new Point("K",6,4),
                            new Point("L",8,0),new Point("M",2,0),new Point("N",6+a/5.0,4-2*a/5.0)),
                            8,4,List.of()));
            }
            case "LINEAR_WORD" -> {
                int total = a+b;
                yield new Exercise("两段彩带合计 " + total + " 厘米。第一段长度的 2 倍比第二段长度的 3 倍"
                        + (2*a >= 3*b ? "多 " : "少 ") + Math.abs(2*a-3*b) + " 厘米。"
                        + "求两段彩带各长多少厘米，请写出列方程和求解过程。", "", a + " 厘米、" + b + " 厘米",
                        "设第一段长 $x$ 厘米，第二段长 $(" + total + "-x)$ 厘米。列方程 $2x-3("
                                + total + "-x)=" + (2*a-3*b) + "$，解得 $x=" + a + "$，所以第二段长 $"
                                + b + "$ 厘米。", null);
            }
            case "ARITHMETIC" -> new Exercise("计算 $" + a + "+" + b + "\\times " + c + "-" + d + "$。",
                    "请输入计算结果", String.valueOf(a+b*c-d),
                    "先计算乘法 $" + b + "\\times " + c + "=" + (b*c)
                            + "$，再计算 $" + a + "+" + (b*c) + "-" + d + "=" + (a+b*c-d) + "$。", null);
            case "LINEAR" -> new Exercise("解方程 $" + a + "x+" + b + "=" + (a*c+b) + "$。",
                    "请输入 x 的值", String.valueOf(c),
                    "两边同时减去 $" + b + "$，再同时除以 $" + a + "$，得 $x=" + c + "$。", null);
            case "FRACTION" -> new Exercise("计算 $\\frac{" + a + "}{" + b + "}+\\frac{" + c + "}{" + d + "}$。",
                    "可输入整数、小数或分数，如 3/4", reduced(a*d+b*c,b*d),
                    "先通分，得 $\\frac{" + (a*d+b*c) + "}{" + (b*d) + "}$，再约分。", null);
            case "RIGHT_TRIANGLE" -> {
                int sum = a*a+b*b, hypotenuse = (int) Math.sqrt(sum);
                if (a < 2 || b < 2 || hypotenuse*hypotenuse != sum) throw new IllegalArgumentException("直角三角形参数无效");
                yield new Exercise("如图，$\\angle BAC=90^\\circ$，$AB=" + a + "$，$AC=" + b + "$，求 $BC$。",
                        "请输入 BC 的长度", String.valueOf(hypotenuse),
                        "由勾股定理，$BC^2=AB^2+AC^2=" + sum + "$，所以 $BC=" + hypotenuse + "$。",
                        new Shape("right", List.of(new Point("A",0,0),new Point("B",a,0),new Point("C",0,b)),
                                a,b,List.of("在 A 点作两条垂直射线。","截取 AB 和 AC。","连接 BC。")));
            }
            case "MIDSEGMENT" -> new Exercise(
                    "如图，$D$、$E$ 分别为 $AB$、$AC$ 的中点，$BC=" + a + "$，求 $DE$。",
                    "请输入 DE 的长度", reduced(a,2),
                    "由三角形中位线定理，$DE\\parallel BC$，且 $DE=\\frac{BC}{2}=\\frac{" + a + "}{2}$。",
                    new Shape("midsegment", List.of(new Point("A",a*0.35,a*0.70),new Point("B",0,0),new Point("C",a,0)),
                            a,0,List.of("画三角形 ABC。","取 AB 的中点 D 和 AC 的中点 E。","连接 DE，DE 与 BC 平行。")));
            case "CIRCLE" -> new Exercise("如图，圆 $O$ 的半径为 $" + a + "$。若周长写成 $k\\pi$，求 $k$。",
                    "请输入 π 前面的系数", String.valueOf(2*a),
                    "圆的周长为 $2\\pi r= " + (2*a) + "\\pi$，所以 $k=" + (2*a) + "$。",
                    new Shape("circle", List.of(new Point("O",0,0),new Point("A",a,0)),
                            a,0,List.of("确定圆心 O。","以给定半径作圆。","连接圆心 O 与圆上一点 A。")));
            default -> throw new IllegalArgumentException("暂不支持此题型");
        };
    }

    private static Exercise statistics(int variant) {
        if (variant > 3) throw new IllegalArgumentException("统计题方案无效");
        int offset = variant - 1;
        int[] first = {4, 5, 5, 5, 5, 6, 6, 6, 8, 10};
        int[] second = {3, 4, 4, 5, 5, 6, 7, 8, 8, 10};
        int mean = 6 - offset;
        String median = (5 - offset) + ".5";
        int mode = 5 - offset;
        String varianceFirst = variance(first, 6);
        String varianceSecond = variance(second, 6);
        return new Exercise("科技社团用甲、乙两台机器人各完成 10 轮投篮测试，每轮投篮 10 次。"
                + "以下是每轮投中的次数（已按从小到大排列）。\n"
                + "甲：" + scores(first, offset) + "。\n乙：" + scores(second, offset) + "。\n"
                + "（1）求甲的中位数和众数，并用 >、= 或 < 比较甲、乙投中次数的方差。\n"
                + "（2）如果平均投中次数相同，优先选择发挥更稳定的机器人。你推荐哪一台？请写出理由。",
                "", "甲的中位数为 " + median + "，众数为 " + mode + "，甲的方差 < 乙的方差，推荐甲。",
                "甲按顺序的第 5、6 个数据为 " + mode + " 和 " + mean + "，中位数为 " + median
                + "；" + mode + " 出现 4 次，最多，所以是众数。两组平均数都是 " + mean
                + "，分别用各项与平均数的差的平方之和除以 10，得到甲的方差为 " + varianceFirst
                + "，乙的方差为 " + varianceSecond + "。甲的方差较小，发挥更稳定，推荐甲。", null);
    }

    private static String scores(int[] values, int offset) {
        return java.util.Arrays.stream(values).mapToObj(value -> Integer.toString(value - offset))
                .collect(java.util.stream.Collectors.joining("，"));
    }

    private static String variance(int[] values, int mean) {
        int sum = java.util.Arrays.stream(values).map(value -> (value - mean) * (value - mean)).sum();
        return BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(values.length)).toPlainString();
    }

    private static String reduced(int numerator, int denominator) {
        int gcd = BigInteger.valueOf(numerator).gcd(BigInteger.valueOf(denominator)).intValueExact();
        return denominator == gcd ? String.valueOf(numerator/gcd) : (numerator/gcd) + "/" + (denominator/gcd);
    }

    /** 文本选项按文字比较，数值与坐标还可识别等价表达。 */
    static boolean equivalentOptions(String left, String right) {
        if (normalizeAnswerText(left).equals(normalizeAnswerText(right))) return true;
        try {
            return matches(left, right);
        } catch (IllegalArgumentException | IndexOutOfBoundsException | ArithmeticException unsupported) {
            return false;
        }
    }

    static boolean matchesFillAnswer(String submitted, String expected) {
        try {
            matches(expected, expected);
        } catch (IllegalArgumentException | IndexOutOfBoundsException | ArithmeticException unsupported) {
            return normalizeAnswerText(submitted).equals(normalizeAnswerText(expected));
        }
        return matches(submitted, expected);
    }

    private static String normalizeAnswerText(String value) {
        return java.text.Normalizer.normalize(value.strip(), java.text.Normalizer.Form.NFKC)
                .replaceAll("\\s+", " ");
    }

    /**
     * 判断学生提交的答案与标准答案是否等价（用于填空题/解答题按值比对）。
     * <p>
     * 纯函数、无副作用。坐标形式要求两个整数，允许全角括号/逗号、unicode 负号与多余空白；
     * 数值形式按平方后的精确值比较，因此支持分数、小数与根式（如 √3、3/4、1.5）互判。
     *
     * @param submitted 学生提交的原文
     * @param answer    标准答案（形如 {@code (-1,2)} 或数值/根式/分数）
     * @return true 表示等价
     * @throws IllegalArgumentException 提交内容无法按坐标或数值解析时抛出，调用方应转成业务提示
     */
    public static boolean matches(String submitted, String answer) {
        if (answer.startsWith("(")) {
            String value = submitted.strip().replace('（','(').replace('）',')').replace('，',',')
                    .replace('−','-').replaceAll("\\s+", "");
            if (!value.matches("\\(?[+-]?[0-9]{1,12},[+-]?[0-9]{1,12}\\)?")
                    || value.startsWith("(") != value.endsWith(")"))
                throw new IllegalArgumentException("请输入两个整数坐标，例如 (-1,2)");
            String[] actual = value.replace("(", "").replace(")", "").split(",");
            String[] expected = answer.substring(1, answer.length()-1).split(",");
            return Long.parseLong(actual[0]) == Long.parseLong(expected[0])
                    && Long.parseLong(actual[1]) == Long.parseLong(expected[1]);
        }
        var actual = exactNumber(submitted);
        var expected = exactNumber(answer);
        return actual.sign() == expected.sign() && actual.squareNumerator().multiply(expected.squareDenominator())
                .compareTo(expected.squareNumerator().multiply(actual.squareDenominator())) == 0;
    }

    private static final Pattern RADICAL = Pattern.compile("([+-]?)([0-9]{0,9})√(?:([0-9]{1,9})|\\(([0-9]{1,9})\\))");
    private record ExactNumber(int sign, BigDecimal squareNumerator, BigDecimal squareDenominator) {}

    private static ExactNumber exactNumber(String value) {
        String normalized = value.strip().replace('−','-').replace('／','/').replace('（','(').replace('）',')')
                .replaceAll("\\s+", "").replace("sqrt(", "√(").replace("根号", "√");
        var radical = RADICAL.matcher(normalized);
        if (radical.matches()) {
            var coefficient = new BigDecimal(radical.group(2).isEmpty() ? "1" : radical.group(2));
            var radicand = new BigDecimal(radical.group(3) == null ? radical.group(4) : radical.group(3));
            var square = coefficient.pow(2).multiply(radicand);
            return new ExactNumber(radical.group(1).equals("-") ? -square.signum() : square.signum(), square, BigDecimal.ONE);
        }
        var fraction = parse(normalized);
        return new ExactNumber(fraction.numerator().signum(), fraction.numerator().pow(2), fraction.denominator().pow(2));
    }

    private record Fraction(BigDecimal numerator, BigDecimal denominator) {}

    private static Fraction parse(String value) {
        if (!value.matches("[+-]?([0-9]{1,12}(\\.[0-9]{1,12})?|\\.[0-9]{1,12})(/[0-9]{1,12})?"))
            throw new IllegalArgumentException("请填写有效的整数、小数、分数或根式（如 √3）");
        String[] parts = value.split("/");
        var numerator = new BigDecimal(parts[0]);
        if (parts.length == 1) return new Fraction(numerator, BigDecimal.ONE);
        var denominator = new BigDecimal(parts[1]);
        if (denominator.signum() == 0) throw new IllegalArgumentException("分母不能为零");
        return new Fraction(numerator, denominator);
    }
}
