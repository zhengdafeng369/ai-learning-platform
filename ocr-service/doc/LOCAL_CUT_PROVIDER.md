# 本地切题 provider 接入约定

本地 Qwen+PaddleOCR 切题通过模块注入，主 OCR 管线不直接导入模型依赖。新增/替换本地实现时不需要改 `OCRService` 或路由代码。

## 配置

```env
OCR_CUT_ROUTE=local_first
OCR_LOCAL_CUT_MODULE=app.service.ocr.local_cut
OCR_LOCAL_CUT_TIMEOUT=40
OCR_LOCAL_CUT_MAX_INFLIGHT=2
OCR_LOCAL_CUT_MAX_QUEUE_DEPTH=4
OCR_LOCAL_CUT_FAILURE_THRESHOLD=3
OCR_LOCAL_CUT_COOLDOWN_SECONDS=60
OCR_LOCAL_CUT_FALLBACK_ON_EMPTY=true
VOLCANO_CUT_TIMEOUT=60
```

- `local_first`：本地优先；本地不可用、健康检查报告忙/不可用、并发槽满、超时、抛错、结果非法或 0 题时回落火山。
- `volcengine`：直接走火山切题，不加载本地模型；用于回滚。
- `local_only`：本地失败不回落，直接让该页进入失败页；用于本地调试。
- 连续失败达到阈值后会打开熔断，冷却期内所有页直接走火山，避免每页都等一次超时。

## 模块接口

模块必须暴露 `cut_page`：

```python
# app/service/ocr/local_cut.py
PROVIDER_NAME = "local_qwen_paddle"


def health():
    # 可选：返回可用/忙碌状态。也可用 is_available() 风格的 busy 判断。
    return {"available": True, "busy": False, "queue_depth": 0}


def cut_page(image: bytes, *, cut_type="homework_mark", timeout=40):
    # image 是原页 JPEG/PNG 字节（已按调用方处理），不要修改坐标系；
    # 返回与 volcengine_cut.cut_page 一致的结构。
    return {
        "questions": [
            {
                "number": 1,
                "type": "选择",          # 短形式或全形式均可
                "bbox": [x1, y1, x2, y2],  # 基于送进来的同一张图
                "_page_text": "1. 印刷题干…",
                "_handed_text": "A",       # 若 page_region 内有手写
                "figures": [],
            }
        ],
        # 可选：subject_type / department_type 等，缺失不影响路由。
    }
```

### 字段要求

- `questions` 必须是列表；没有返回 `questions` 视为非法结果，触发火山回落。
- 每题的 `bbox` 应基于**调用方传入的同一张图**。若本地做了去畸变/转向，必须把坐标反变换回原图，否则 `OCRService` 裁图会错位。
- `number` 是页面印刷题号；保留空值时 `normalize_questions` 会按顺序推断并标 `inferred`，但答题卡严格匹配不会信任推断题号。
- `_page_text` 放印刷题干+选项原文，`_handed_text` 放手写原文；OCRService 会把它们转为 `content` / `handwriting_text`。
- `type` 请尽量返回规范短形式（选择/填空/判断/解答/计算/…）；无法判断返回“其他/未知”，下游会按题型规则或 DeepSeek 兜底。
- 如返回的是火山原始 `{"cut_results": [...]}` 响应，路由会调用现有 `_convert_cut_result` 适配；但推荐直接返回规范化 `questions`，可避免坐标/字段歧义。
- `health()` 可选；返回 `False`、`{"available": false}` 或 `{"busy": true}`/`queue_depth >= OCR_LOCAL_CUT_MAX_QUEUE_DEPTH` 时直接走火山。没有 `health()` 时只靠并发槽、超时、异常和熔断判断。

## 接入点

1. 拍照上传原卷：`OCRService._recognize_with_seed(split_questions=True)` → `route_cut_page(..., cut_type="homework_mark", purpose="paper")`。
2. Word/PDF 图片型 PDF：`document_paper._ocr_page_text` → `route_cut_page(..., cut_type="snap_qa", purpose="document_paper")`，再交给同一个文字切分器给大题分组。
3. 单题重跑/识别反馈：`volcano_reading.read_question_volcano` → `route_cut_page(..., purpose="single_question")`。
4. 独立答题卡**不经过**本路由，继续使用 `volcengine_seed.recognize`。

路由结果会写入题目 `recognition_provider`、页级 `recognition_routes`；`route_cut_page` 返回的 `cut_provider` / `cut_route` / `cut_route_reason` 可用于排查是哪一页回落到火山以及原因。
