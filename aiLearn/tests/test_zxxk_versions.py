import unittest
from decimal import Decimal

from bs4 import BeautifulSoup

from app.service.ocr.task.zxxk_versions import cheapest_edition, read_edition


class ZxxkVersionTests(unittest.TestCase):
    def test_only_verified_complete_editions_with_known_prices_are_ranked(self):
        url = "https://www.zxxk.com/soft/123.html"

        def edition(html, verified=True):
            return dict(read_edition(BeautifulSoup(html, "html.parser"), url), verified=verified)

        editions = {
            "paper": edition("<h1>原卷版</h1><button>¥1原价下载</button>"),
            "unknown_total": edition(
                "<h1>含答案</h1><div>共2份附件</div><button>¥2原价下载</button>"
            ),
            "unverified": edition("<h1>含答案</h1><button>免费下载</button>", verified=False),
            "analysis": edition("<h1>含答案解析</h1><button>¥4原价下载</button>"),
            "basic": edition(
                '<h1>试题+参考答案</h1><button>¥ 4.00 原价下载</button>'
                '<a href="/soft/456.html?from=related">精品解析版</a>'
                '<a href="https://example.org/soft/456.html">文字版</a>'
            ),
        }
        self.assertEqual(cheapest_edition(editions)[0], "basic")
        self.assertEqual(editions["basic"]["price"], Decimal("4.00"))
        self.assertEqual(editions["basic"]["related"], ["https://www.zxxk.com/soft/456.html"])
        self.assertIsNone(editions["unknown_total"]["price"])
