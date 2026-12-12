"""切题API分层重试机制本地测试。

按分层处理原则覆盖：
1. 正常 JSON → 一次成功
2. Content-Length 不一致（真截断）→ TruncatedResponseError → 重试
3. HTML 错误页 → RuntimeError（不重试）
4. body 完整但非法 JSON → RuntimeError（不重试）
5. ConnectionError / Timeout → 重试
6. 连续截断 → 最终抛 TruncatedResponseError
"""
from __future__ import annotations

import json
from unittest.mock import patch, MagicMock

import pytest
import requests

from app.service.ocr import volcengine_cut
from app.service.ocr.volcengine_cut import TruncatedResponseError


def _make_ok_body() -> dict:
    return {
        "ResponseMetadata": {"RequestId": "x"},
        "Result": {
            "subject_type": 5,
            "department_type": 3,
            "orientation": 0,
            "cut_results": [
                {
                    "cut_points": [
                        {"x": 10, "y": 20}, {"x": 100, "y": 20},
                        {"x": 100, "y": 200}, {"x": 10, "y": 200},
                    ],
                    "question_type": "1",
                    "ocr_result": {"page_text": "1. 下列物质中属于电解质的是\nA. 铜 B. 蔗糖"},
                }
            ],
        },
    }


def _make_response(body=None, raw_bytes=None, headers=None, status_code=200):
    """构造 mock Response。

    body: 合法 JSON dict → 设置 .content 和 .json()
    raw_bytes: 原始字节 → 设置 .content，.json() 抛 ValueError
    headers: 响应头（含 Content-Length）
    """
    resp = MagicMock()
    resp.status_code = status_code
    if body is not None:
        raw = json.dumps(body).encode("utf-8")
        resp.content = raw
        resp.json = MagicMock(return_value=body)
    elif raw_bytes is not None:
        resp.content = raw_bytes
        resp.json = MagicMock(side_effect=ValueError("Expecting value"))
    else:
        resp.content = b""
        resp.json = MagicMock(side_effect=ValueError("empty"))
    resp.headers = headers or {}
    return resp


_FAKE_JPEG = (
    b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00"
    b"\xff\xdb\x00C\x00\x08\x06\x06\x07\x06\x05\x08\x07\x07\x07\t\t\x08\n\x0c"
    b"\x14\x0d\x0c\x0b\x0b\x0c\x19\x12\x13\x0f\x14\x1d\x1a\x1f\x1e\x1d\x1a\x1c"
    b"\x1c $.'\".\x1c\x1c(7),01444\x1f'9=82<.342\xff\xc0\x00\x0b\x08\x00\x01"
    b"\x00\x01\x01\x01\x11\x00\xff\xc4\x00\x14\x00\x01\x00\x00\x00\x00\x00"
    b"\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x08\xff\xc4\x00\x14\x10\x01\x00"
    b"\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\xff\xda\x00\x08"
    b"\x01\x01\x00\x00?\x00\x7b\xff\xd9"
)


class TestNormalSuccess:
    @patch.object(volcengine_cut.requests, "post")
    def test_normal_json_succeeds_first_try(self, mock_post):
        body = _make_ok_body()
        raw = json.dumps(body).encode()
        mock_post.return_value = _make_response(
            body=body, headers={"Content-Length": str(len(raw))}
        )
        result = volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 1
        assert len(result["questions"]) == 1
        assert result["questions"][0]["type"] == "选择"


class TestTruncationDetection:
    @patch.object(volcengine_cut.requests, "post")
    def test_content_length_mismatch_triggers_retry(self, mock_post):
        """Content-Length 声明 N 字节但实际只有 50 字节 → TruncatedResponseError → 重试成功。"""
        full_body = json.dumps(_make_ok_body()).encode()
        truncated_raw = full_body[:50]  # 只取前 50 字节，远小于完整长度

        # 截断响应：.content 只有 50 字节，.json() 也会失败
        truncated_resp = MagicMock()
        truncated_resp.status_code = 200
        truncated_resp.content = truncated_raw
        truncated_resp.json = MagicMock(side_effect=ValueError("Expecting value"))
        truncated_resp.headers = {"Content-Length": str(len(full_body))}

        ok_raw = json.dumps(_make_ok_body()).encode()
        ok_resp = MagicMock()
        ok_resp.status_code = 200
        ok_resp.content = ok_raw
        ok_resp.json = MagicMock(return_value=_make_ok_body())
        ok_resp.headers = {"Content-Length": str(len(ok_raw))}

        mock_post.side_effect = [truncated_resp, ok_resp]
        result = volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 2  # 第一次截断 + 第二次成功
        assert len(result["questions"]) == 1

    @patch.object(volcengine_cut.requests, "post")
    def test_no_content_length_but_json_fails_treated_as_truncated(self, mock_post):
        """无 Content-Length 但 .json() 抛错 → 视为可能截断，重试。"""
        truncated_raw = b'{"ResponseMetadata":{"RequestId":"x"},"Result":{"cut_results":[{"cut_points":[{"x":10,'
        mock_post.side_effect = [
            _make_response(raw_bytes=truncated_raw, headers={}),  # 无 Content-Length
            _make_response(body=_make_ok_body()),
        ]
        result = volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 2

    @patch.object(volcengine_cut.requests, "post")
    def test_consecutive_truncation_raises_final_error(self, mock_post):
        """连续截断 3 次 → 最终抛 TruncatedResponseError。"""
        truncated_raw = b'{"ResponseMetadata":'
        full_raw = b'{"ResponseMetadata":{"RequestId":"x"}}'  # 任意长度
        mock_post.side_effect = [
            _make_response(raw_bytes=truncated_raw, headers={"Content-Length": str(len(full_raw))}),
        ] * 3
        with pytest.raises(TruncatedResponseError):
            volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 3


class TestNonRetryableErrors:
    @patch.object(volcengine_cut.requests, "post")
    def test_html_error_page_not_retried(self, mock_post):
        """HTML 错误页（网关返回）→ RuntimeError，不重试。"""
        html_raw = b"<!DOCTYPE html><html><body>502 Bad Gateway</body></html>"
        mock_post.return_value = _make_response(
            raw_bytes=html_raw, status_code=502, headers={"Content-Length": str(len(html_raw))}
        )
        with pytest.raises(RuntimeError, match="非JSON错误页"):
            volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 1  # 不重试

    @patch.object(volcengine_cut.requests, "post")
    def test_body_complete_but_invalid_json_not_retried(self, mock_post):
        """Content-Length 一致但 JSON 非法 → 服务端问题，不重试。"""
        # body 完整但不是合法 JSON（比如被服务端截断成 "partial"）
        invalid_raw = b'{"key": "value", broken'  # 语法错误
        mock_post.return_value = _make_response(
            raw_bytes=invalid_raw, headers={"Content-Length": str(len(invalid_raw))}
        )
        with pytest.raises(RuntimeError, match="非法JSON"):
            volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 1


class TestNetworkRetry:
    @patch.object(volcengine_cut.requests, "post")
    def test_connection_error_retries_then_succeeds(self, mock_post):
        mock_post.side_effect = [
            requests.ConnectionError("reset by peer"),
            _make_response(body=_make_ok_body()),
        ]
        result = volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 2
        assert len(result["questions"]) == 1

    @patch.object(volcengine_cut.requests, "post")
    def test_timeout_retries_then_succeeds(self, mock_post):
        mock_post.side_effect = [
            requests.Timeout("read timeout"),
            _make_response(body=_make_ok_body()),
        ]
        result = volcengine_cut.cut_page(_FAKE_JPEG, timeout=5, max_retries=2)
        assert mock_post.call_count == 2
