"""Local-first cut routing: success, busy/timeout fallback and circuit breaker."""
import threading
import time
import unittest

from app.service.ocr.recognition_router import CutRouteSettings, CutRouter


PAGE = b"fake-page-bytes"


def local_result(number=1, text="1. local question"):
    return {"questions": [{"number": number, "_page_text": text, "type": "选择"}]}


class FakeLocalProvider:
    PROVIDER_NAME = "local_qwen_paddle"

    def __init__(self, *, result=None, error=None, health_value=None, delay=0.0):
        self.result = result if result is not None else local_result()
        self.error = error
        self.health_value = health_value
        self.delay = delay
        self.calls = 0

    def health(self):
        return self.health_value

    def cut_page(self, image, *, cut_type="homework_mark", timeout=40):
        self.calls += 1
        if self.delay:
            time.sleep(self.delay)
        if self.error:
            raise self.error
        return self.result


class FakeVolcano:
    def __init__(self):
        self.calls = 0

    def __call__(self, image, *, cut_type="homework_mark", timeout=60):
        self.calls += 1
        return {"questions": [{"number": 9, "_page_text": "9. volcano fallback", "type": "填空"}]}


class RecognitionRouterTest(unittest.TestCase):
    def router(self, provider, volcano=None, **overrides):
        values = {
            "mode": "local_first",
            "local_module": "fake.local.provider",
            "local_timeout": 0.3,
            "local_max_inflight": 1,
            "local_max_queue_depth": 2,
            "failure_threshold": 2,
            "cooldown_seconds": 10,
            "fallback_on_empty": True,
            "volcano_timeout": 5,
        }
        values.update(overrides)
        router = CutRouter(
            settings=CutRouteSettings(**values),
            local_loader=lambda: provider,
            volcano_cut=volcano or FakeVolcano(),
        )
        self.addCleanup(router.close)
        return router

    def test_local_success_is_used_without_volcano(self):
        provider, volcano = FakeLocalProvider(), FakeVolcano()
        result = self.router(provider, volcano).cut_page(PAGE, page_index=0)
        self.assertEqual(result["cut_provider"], "local_qwen_paddle")
        self.assertEqual(result["cut_route"], "local")
        self.assertEqual(provider.calls, 1)
        self.assertEqual(volcano.calls, 0)
        self.assertEqual(result["questions"][0]["number"], 1)

    def test_health_busy_falls_back_to_volcano(self):
        provider = FakeLocalProvider(health_value={"available": True, "busy": True})
        volcano = FakeVolcano()
        result = self.router(provider, volcano).cut_page(PAGE)
        self.assertEqual(result["cut_provider"], "volcengine")
        self.assertEqual(result["cut_route"], "volcano_fallback")
        self.assertEqual(result["cut_route_reason"], "local_busy")
        self.assertEqual(provider.calls, 0)
        self.assertEqual(volcano.calls, 1)

    def test_local_error_opens_circuit_after_threshold(self):
        provider = FakeLocalProvider(error=RuntimeError("gpu busy"))
        volcano = FakeVolcano()
        router = self.router(provider, volcano)
        for _ in range(2):
            result = router.cut_page(PAGE)
            self.assertEqual(result["cut_route_reason"], "local_error")
        result = router.cut_page(PAGE)
        self.assertEqual(result["cut_route_reason"], "local_circuit_open")
        self.assertEqual(provider.calls, 2)
        self.assertEqual(volcano.calls, 3)

    def test_timeout_falls_back_and_does_not_block_forever(self):
        entered = threading.Event()

        class BlockingProvider(FakeLocalProvider):
            def cut_page(self, image, *, cut_type="homework_mark", timeout=40):
                self.calls += 1
                entered.set()
                time.sleep(0.25)
                return local_result()

        provider = BlockingProvider()
        router = self.router(provider, FakeVolcano(), local_timeout=0.05, failure_threshold=5)
        started = time.monotonic()
        result = router.cut_page(PAGE)
        self.assertLess(time.monotonic() - started, 0.22)
        self.assertTrue(entered.is_set())
        self.assertEqual(result["cut_route_reason"], "local_timeout")
        self.assertEqual(result["cut_provider"], "volcengine")

    def test_empty_local_result_falls_back(self):
        provider = FakeLocalProvider(result={"questions": []})
        result = self.router(provider, FakeVolcano()).cut_page(PAGE)
        self.assertEqual(result["cut_route_reason"], "local_empty_result")

    def test_local_only_failure_raises(self):
        router = self.router(FakeLocalProvider(health_value=False), mode="local_only")
        with self.assertRaises(RuntimeError):
            router.cut_page(PAGE)

    def test_volcengine_mode_skips_local(self):
        provider, volcano = FakeLocalProvider(), FakeVolcano()
        result = self.router(provider, volcano, mode="volcengine").cut_page(PAGE)
        self.assertEqual(result["cut_route"], "volcengine")
        self.assertEqual(provider.calls, 0)
        self.assertEqual(volcano.calls, 1)


if __name__ == "__main__":
    unittest.main()
