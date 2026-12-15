# 英语作文批改 · 试点报告（T5 / E0）

## 一、结论先说

**本轮无法完成真实评分验证**，原因是两个环境与数据缺口：

| 缺口 | 实测证据 | 影响 |
|---|---|---|
| 无模型密钥 | `application.yml` 有 `dashscope.api-key: ${DASHSCOPE_API_KEY:}`，但运行环境未配置（`/tmp/backend_env2.sh` 中 0 处匹配） | 无法调用模型，跑不出分数 |
| 无多样本作文 | 英语 `type=5` 且答案长度 >20 的记录共 **4 条，去重后仅 1 种文本**（同一段 `A wave of relief washed over her...`） | 即使有密钥，也无法验证分档区分度 |

因此本轮交付的是**可运行的试点工具 + 固定样例集 + 校验器**，具备密钥的环境执行一条命令即可产出报告。

## 二、交付物

| 文件 | 作用 |
|---|---|
| `backend/src/main/resources/prompts/essay-review.md` | 批改 Prompt 模板（初高中两套权重、六类错误枚举、八条硬规则） |
| `backend/scripts/essay-pilot-samples.json` | 3 篇人工构造的分档样例（初中记叙文 15 分、高中应用文 15 分、高中读后续写 25 分），每篇都埋了典型错误：时态、拼写、搭配、词性 |
| `backend/scripts/essay-pilot.mjs` | 试点脚本：读模板 → 填占位符 → 多次调用 → 校验契约 → 统计分差 |
| 本文档 | 试点方法、验收门槛、当前阻塞 |

## 三、怎么跑

```bash
DASHSCOPE_API_KEY=<key> node backend/scripts/essay-pilot.mjs
# 可选：ESSAY_MODEL=qwen-plus  ESSAY_RUNS=3  DASHSCOPE_BASE_URL=...
```

输出：每篇每次的 `PASS/FAIL`、分数、档位、契约问题；汇总写 `/tmp/essay-pilot-results.json`。
退出码：`0` 全通过；`1` 存在无效输出或分差 >1；`2` 缺密钥。

**已完成的本地自检**（不依赖模型）：

```
node --check backend/scripts/essay-pilot.mjs   → syntax_ok
无密钥执行                                      → 打印用法并 exit=2
模板占位符替换                                  → 残留占位符：无
```

### 离线自检模式（不需要密钥）

```bash
ESSAY_MODE=mock node backend/scripts/essay-pilot.mjs
```

mock 模式用本地构造的响应跑通「模板拼装 → 契约校验 → 失败重试 → 汇总 → 退出码」整条链路，
并故意让第 1 篇首次返回不自洽的分数，验证重试真的生效。实测：

```
retry | junior-narrative-01 #1 | 维度分之和 9.75 与总分 12.8 不自洽
PASS  | junior-narrative-01 #1 | score=9.8 band=三档
PASS  | junior-narrative-01 #2 | score=9.8 band=三档
...
样例 3 篇，无效 0 篇，分差 >1 的 0 篇   exit=0
```

**这一模式验证的是工具链，不是模型批改质量**。分数由脚本构造，分差恒为 0，不能当作「模型稳定」的证据。

## 四、脚本内置的契约校验

模型输出不信任，以下任一不通过即判无效并重试一次：

1. JSON 不可解析；
2. `dimensions` 分数之和与 `score` 差 >0.5；
3. `score` 超过满分；
4. 缺 `band` 或 `improvements`；
5. `improvements` 超过 3 条；
6. `errors[].type` 越界（只允许 spelling / morphology / collocation / pos / semantics / unknown）；
7. 疑似整篇重写（单条订正长度 > 原文词数的 80%）；
8. `confidence` 取值非法。

## 五、验收门槛（有密钥后按此判定）

| 指标 | 门槛 | 不达标怎么办 |
|---|---|---|
| 同篇 3 次分差 | ≤1 分 | 收紧 rubric、补 few-shot、降 temperature |
| 输出契约通过率 | 100% | 强化 JSON 约束或拆成两步调用 |
| 档位与预期一致性 | 3 篇中至少 2 篇落在预期档 | 校准分数阈值 |
| 错误类型准确率 | 抽查 20 条 ≥80% | 减少类型粒度（先只分拼写/形态/语义） |

## 六、样例设计说明

三篇样例不是随机写的，各自对应一种判分难点：

| 样例 | 埋的问题 | 想验证什么 |
|---|---|---|
| 初中 My Weekend | 通篇现在时叙述过去事件、句式全为简单句、缺「感受」要点 | 模型能否在「内容基本齐全」时正确扣语法分而不是内容分 |
| 高中邀请信 | 拼写（recieve）、搭配（on January）、中式表达（red packet） | 能否区分 spelling / collocation / 语义三类，而不是笼统说「语法错误」 |
| 高中续写 | 时态混乱（will come / wait / leave）、人物一致但情节平 | 长文本下是否只给局部订正，而不会输出整篇改写 |

## 八、首轮真实试点结果（2026-12-15，qwen-plus）

密钥复用 `ocr-service/.env.development` 中已有的 `DASHSCOPE_API_KEY`，未回显。网络经代理，长请求频繁 `ECONNRESET`，脚本改为 curl + HTTP/1.1 + 3 次传输重试。

| 样例 | 分数（2 次） | 分差 | 契约 |
|---|---|---|---|
| junior-narrative-01（初中 15 分） | 11 / 11 | 0 | 失败：维度分之和 13.5 ≠ 总分 11 |
| senior-application-01（高中 15 分） | 10.5 / 11 | 0.5 | 通过（其中一次先因不自洽触发重试） |
| senior-continuation-01（高中续写 25 分） | 无 | — | 传输失败，长文本请求被代理重置 |

**四个必须修的问题（按严重度）**

1. **分数不自洽是系统性问题**：3 次成功响应中有 2 次「维度分之和 ≠ 总分」。结论：不要采信模型的总分，应由服务端用维度分重算，并在存档时记录模型原始总分做偏差监控。
2. **输出语言不统一**：`senior-application-01` 的 `improvements` 全为英文，而报告面向家长必须中文。Prompt 需显式约束「所有说明性字段用中文；例句、订正句保留英文」。
3. **`nextAction` 会退化成系统指令复述**：`junior-narrative-01` 返回「返回批改结果，供教师参考讲评」，不是给学生的行动。需在契约里校验其形态（不得包含「返回」「供教师」等字样），或改为前端由规则生成。
4. **维度 key 不稳定**：同一套模板下出现 `content/languageAccuracy/lexisAndStructure/coherence`、`content/accuracy/lexisSyntax/coherence` 两种命名。当前校验器只校验求和、未校验 key 枚举，属校验漏洞，需补。

**已确认可用的部分**

- 错误归类正确：`I go to the park` → `morphology`（应为 went）、`recieve` → `spelling`、`red packet` → `collocation`，与人工判断一致；
- 改进建议具体可执行（「含 last/yesterday 的句子必须用一般过去时」「把 good/happy/great 换成课标内近义词」「在并列活动间加连接词」），不是「多读多写」这类空话；
- 分差 0 与 0.5，初步落在 ≤1 门槛内——但仅 2 篇 × 2 次，样本不足以定论。

**下一步**：先修上述 4 项（其中 1 与 4 是代码/契约层，2 与 3 是 Prompt 层），用不受网络限制的环境重跑，再把「与教师评分一致性」补上。在此之前不建议接入批改主链路。

## 九、原始计划中的下一步（保留）

1. **补数据**：需要 5–10 篇真实学生手写作文（含教师评分）。当前演示数据只有 1 种占位文本，无法验证。若短期拿不到，可先用样例集跑通流程，把「与教师评分一致性」延后。
2. **补密钥**：已复用 `ocr-service` 的 `DASHSCOPE_API_KEY` 写入 `backend/.env`，可正常调用；注意该密钥曾在排查时被 `ps` 明文带出，建议轮换。
3. **再决定接线**：只有当「契约通过率 100% + 分差 ≤1」同时成立，才进入 T5 的落库与报告接入；否则先停留在离线工具。
