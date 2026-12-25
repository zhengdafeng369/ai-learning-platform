"""Local-first page-cut router with a Volcano fallback.

The local Qwen/PaddleOCR provider is intentionally kept behind a module contract
so the main OCR pipeline never imports its heavy dependencies.  A provider module
is configured with ``OCR_LOCAL_CUT_MODULE`` and must expose::

    def cut_page(image: bytes, *, cut_type="homework_mark", timeout=40) -> dict:
        ...

The returned dict is the same canonical page payload produced by
``volcengine_cut.cut_page`` (``{"questions": [...]}`` with ``_page_text`` /
``_handed_text`` etc.).  If the module is absent, the provider is busy, the call
times out or returns an invalid/empty result, the page falls back to the
Volcano cut API.  A short circuit breaker prevents every page from waiting on a
known-broken local provider.
"""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor, TimeoutError as FutureTimeoutError
from dataclasses import dataclass
import importlib
import inspect
import threading
import time
from typing import Any, Dict, Optional

from app.core.config import config
from app.core.logger import logger


_ALLOWED_MODES = {"local_first", "volcengine", "local_only"}


@dataclass(frozen=True)
class CutRouteSettings:
    mode: str = "local_first"
    local_module: str = "app.service.ocr.local_cut"
    local_timeout: float = 40.0
    local_max_inflight: int = 2
    local_max_queue_depth: int = 4
    failure_threshold: int = 3
    cooldown_seconds: float = 60.0
    fallback_on_empty: bool = True
    volcano_timeout: float = 60.0

    @classmethod
    def from_app_config(cls) -> "CutRouteSettings":
        ocr = config.ocr
        mode = str(getattr(ocr, "CUT_ROUTE", "local_first") or "local_first").strip().lower()
        if mode not in _ALLOWED_MODES:
            logger.warning("未知 OCR_CUT_ROUTE=%r，按 local_first 处理", mode)
            mode = "local_first"
        return cls(
            mode=mode,
            local_module=str(getattr(ocr, "LOCAL_CUT_MODULE", "app.service.ocr.local_cut") or "").strip(),
            local_timeout=float(getattr(ocr, "LOCAL_CUT_TIMEOUT", 40)),
            local_max_inflight=max(1, int(getattr(ocr, "LOCAL_CUT_MAX_INFLIGHT", 2))),
            local_max_queue_depth=max(0, int(getattr(ocr, "LOCAL_CUT_MAX_QUEUE_DEPTH", 4))),
            failure_threshold=max(1, int(getattr(ocr, "LOCAL_CUT_FAILURE_THRESHOLD", 3))),
            cooldown_seconds=float(getattr(ocr, "LOCAL_CUT_COOLDOWN_SECONDS", 60)),
            fallback_on_empty=bool(getattr(ocr, "LOCAL_CUT_FALLBACK_ON_EMPTY", True)),
            volcano_timeout=float(getattr(ocr, "VOLCANO_CUT_TIMEOUT", 60)),
        )


def _validate_local_result(result: Any, image: bytes) -> Dict[str, Any]:
    """Normalize a local provider response to the canonical cut_page shape."""
    if not isinstance(result, dict):
        raise ValueError("local cut returned a non-dict result")
    if result.get("success") is False:
        raise ValueError("local cut reported success=false")
    if isinstance(result.get("questions"), list):
        return result
    if isinstance(result.get("cut_results"), list):
        # Allow a provider that returns the raw EduQuestionCut payload; adapters
        # that already emit canonical questions do not pay this conversion cost.
        from app.service.ocr.volcengine_cut import _convert_cut_result
        return _convert_cut_result(result, image)
    raise ValueError("local cut result has no questions list")


class CutRouter:
    """Thread-safe local-first router; one instance per process."""

    def __init__(self, settings: Optional[CutRouteSettings] = None, *,
                 local_loader=None, volcano_cut=None):
        self.settings = settings or CutRouteSettings.from_app_config()
        self._local_loader = local_loader
        self._volcano_cut = volcano_cut
        self._lock = threading.RLock()
        self._semaphore = threading.BoundedSemaphore(self.settings.local_max_inflight)
        self._executor: Optional[ThreadPoolExecutor] = None
        self._provider = None
        self._provider_loaded = False
        self._provider_error = ""
        self._failures = 0
        self._open_until = 0.0

    # ------------------------------------------------------------------
    # provider / health
    # ------------------------------------------------------------------
    def _load_provider(self):
        if self._provider_loaded:
            return self._provider
        with self._lock:
            if self._provider_loaded:
                return self._provider
            self._provider_loaded = True
            try:
                if self._local_loader is not None:
                    provider = self._local_loader()
                else:
                    if not self.settings.local_module:
                        raise ImportError("OCR_LOCAL_CUT_MODULE is empty")
                    provider = importlib.import_module(self.settings.local_module)
                if not callable(getattr(provider, "cut_page", None)):
                    raise AttributeError("provider has no cut_page()")
                self._provider = provider
                self._provider_error = ""
            except Exception as error:  # import errors are expected while the local provider is not deployed
                self._provider = None
                self._provider_error = type(error).__name__
                logger.info("本地切题 provider 不可用 module=%s error=%s",
                            self.settings.local_module, type(error).__name__)
        return self._provider

    @staticmethod
    def _health_reason(provider, max_queue_depth: int) -> Optional[str]:
        health = getattr(provider, "health", None)
        if not callable(health):
            return None
        try:
            value = health()
        except Exception:
            return "local_unavailable"
        if value is False:
            return "local_unavailable"
        if isinstance(value, dict):
            if value.get("available") is False or value.get("ready") is False:
                return "local_unavailable"
            if value.get("busy") is True:
                return "local_busy"
            try:
                queue_depth = int(value.get("queue_depth") or 0)
            except (TypeError, ValueError):
                queue_depth = 0
            if max_queue_depth and queue_depth >= max_queue_depth:
                return "local_busy"
        return None

    def _circuit_open(self) -> bool:
        with self._lock:
            return time.monotonic() < self._open_until

    def _record_failure(self) -> None:
        now = time.monotonic()
        with self._lock:
            self._failures += 1
            if self._failures >= self.settings.failure_threshold:
                self._open_until = now + self.settings.cooldown_seconds
                logger.warning("本地切题连续失败 %d 次，熔断 %.1fs",
                               self._failures, self.settings.cooldown_seconds)
                self._failures = 0

    def _record_success(self) -> None:
        with self._lock:
            self._failures = 0
            self._open_until = 0.0

    # ------------------------------------------------------------------
    # dispatch
    # ------------------------------------------------------------------
    def _get_executor(self) -> ThreadPoolExecutor:
        with self._lock:
            if self._executor is None:
                self._executor = ThreadPoolExecutor(
                    max_workers=self.settings.local_max_inflight,
                    thread_name_prefix="local-cut",
                )
            return self._executor

    @staticmethod
    def _invoke_provider(provider, image: bytes, cut_type: str, timeout: float):
        function = provider.cut_page
        kwargs = {}
        try:
            parameters = inspect.signature(function).parameters
            accepts_kwargs = any(p.kind == inspect.Parameter.VAR_KEYWORD for p in parameters.values())
            if accepts_kwargs or "cut_type" in parameters:
                kwargs["cut_type"] = cut_type
            if accepts_kwargs or "timeout" in parameters:
                kwargs["timeout"] = timeout
        except (TypeError, ValueError):
            kwargs = {"cut_type": cut_type, "timeout": timeout}
        return function(image, **kwargs)

    def _local(self, image: bytes, cut_type: str):
        """Return (result, reason, provider). result is None when local was not used."""
        if self._circuit_open():
            return None, "local_circuit_open", None
        provider = self._load_provider()
        if provider is None:
            return None, "local_unavailable", None
        health_reason = self._health_reason(provider, self.settings.local_max_queue_depth)
        if health_reason:
            return None, health_reason, provider
        if not self._semaphore.acquire(blocking=False):
            return None, "local_busy", provider

        try:
            future = self._get_executor().submit(
                self._invoke_provider, provider, image, cut_type, self.settings.local_timeout
            )
        except Exception as error:
            self._semaphore.release()
            logger.warning("本地切题提交失败 error=%s", type(error).__name__)
            return None, "local_submit_error", provider

        # A timed-out in-process callable cannot be interrupted.  Keep its slot
        # until it really ends, otherwise repeated timeouts could exhaust CPU.
        future.add_done_callback(lambda _future: self._semaphore.release())
        try:
            value = future.result(timeout=self.settings.local_timeout)
        except FutureTimeoutError:
            self._record_failure()
            logger.warning("本地切题超时 %.1fs，回落火山 page_provider=%s",
                           self.settings.local_timeout, self.settings.local_module)
            return None, "local_timeout", provider
        except Exception as error:
            self._record_failure()
            logger.warning("本地切题失败 error=%s，回落火山", type(error).__name__)
            return None, "local_error", provider

        try:
            result = _validate_local_result(value, image)
        except Exception as error:
            self._record_failure()
            logger.warning("本地切题返回无效结果 error=%s，回落火山", error)
            return None, "local_invalid_result", provider
        if self.settings.fallback_on_empty and not (result.get("questions") or []):
            self._record_failure()
            logger.warning("本地切题返回 0 题，回落火山")
            return None, "local_empty_result", provider
        self._record_success()
        return result, None, provider

    def _volcano(self, image: bytes, cut_type: str) -> Dict[str, Any]:
        if self._volcano_cut is None:
            from app.service.ocr import volcengine_cut
            self._volcano_cut = volcengine_cut.cut_page
        return self._volcano_cut(image, cut_type=cut_type, timeout=self.settings.volcano_timeout)

    @staticmethod
    def _provider_name(provider, local_module: str) -> str:
        for attribute in ("PROVIDER_NAME", "NAME"):
            value = getattr(provider, attribute, None)
            if isinstance(value, str) and value.strip():
                return value.strip()
        name = getattr(provider, "provider_name", None)
        if callable(name):
            try:
                value = name()
                if isinstance(value, str) and value.strip():
                    return value.strip()
            except Exception:
                pass
        return local_module or "local"

    @staticmethod
    def _tag(result: Dict[str, Any], *, provider: str, route: str,
             reason: Optional[str] = None, page_index=None, purpose: str = "paper") -> Dict[str, Any]:
        tagged = dict(result or {})
        tagged["cut_provider"] = provider
        tagged["cut_route"] = route
        tagged["cut_route_reason"] = reason
        tagged["cut_purpose"] = purpose
        if page_index is not None:
            tagged["cut_page_index"] = page_index
        return tagged

    def cut_page(self, image: bytes, *, cut_type: str = "homework_mark",
                 page_index=None, purpose: str = "paper") -> Dict[str, Any]:
        """Cut one page: local first when allowed, then Volcano fallback."""
        mode = self.settings.mode
        if mode == "volcengine":
            result = self._volcano(image, cut_type)
            return self._tag(result, provider="volcengine", route="volcengine",
                             page_index=page_index, purpose=purpose)

        result, reason, provider = self._local(image, cut_type)
        if result is not None:
            provider_name = self._provider_name(provider, self.settings.local_module)
            logger.info("本地切题成功 provider=%s page=%s purpose=%s questions=%d",
                        provider_name, page_index, purpose, len(result.get("questions") or []))
            return self._tag(result, provider=provider_name, route="local",
                             page_index=page_index, purpose=purpose)

        if mode == "local_only":
            raise RuntimeError("local cut unavailable: %s" % reason)

        logger.info("切题路由回落火山 reason=%s page=%s purpose=%s cut_type=%s",
                    reason, page_index, purpose, cut_type)
        result = self._volcano(image, cut_type)
        return self._tag(result, provider="volcengine", route="volcano_fallback",
                         reason=reason, page_index=page_index, purpose=purpose)

    def close(self) -> None:
        with self._lock:
            executor, self._executor = self._executor, None
        if executor is not None:
            executor.shutdown(wait=False, cancel_futures=True)


_DEFAULT_ROUTER: Optional[CutRouter] = None
_DEFAULT_LOCK = threading.Lock()


def get_cut_router() -> CutRouter:
    global _DEFAULT_ROUTER
    if _DEFAULT_ROUTER is None:
        with _DEFAULT_LOCK:
            if _DEFAULT_ROUTER is None:
                _DEFAULT_ROUTER = CutRouter()
    return _DEFAULT_ROUTER


def reset_cut_router() -> None:
    """Close and clear the process router; intended for tests and reloads."""
    global _DEFAULT_ROUTER
    with _DEFAULT_LOCK:
        router, _DEFAULT_ROUTER = _DEFAULT_ROUTER, None
    if router is not None:
        router.close()


def route_cut_page(image: bytes, *, cut_type: str = "homework_mark",
                   page_index=None, purpose: str = "paper") -> Dict[str, Any]:
    return get_cut_router().cut_page(
        image, cut_type=cut_type, page_index=page_index, purpose=purpose
    )
