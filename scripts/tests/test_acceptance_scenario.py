"""核验重放断言对时间精度的处理，不放宽业务字段或有意义的时间差异。"""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from acceptance_scenario import Scenario


class AcceptanceAssertionTest(unittest.TestCase):
    """仅容许 PostgreSQL 时间表示差异，状态、身份及历史均保持严格比较。"""

    def setUp(self):
        """使用不发送任何请求的断言上下文。"""
        self.scenario = Scenario("http://127.0.0.1:1/api/v1", {"assertions": 0})

    def test_roundtrip_precision_and_timezone_are_canonical(self):
        """纳秒写入的微秒舍入与等价时区可视作同一时间。"""
        original = {"createdAt": "2026-12-27T12:00:00.123456789+08:00", "resultStatus": "CREATED"}
        stored = {"createdAt": "2026-12-27T04:00:00.123457Z", "resultStatus": "CREATED"}
        self.assertEqual(self.scenario.canonical(original), self.scenario.canonical(stored))
        self.assertEqual(self.scenario.canonical("2026-12-27T23:59:59.999999789Z"), "2026-12-28T00:00:00.000000+00:00")

    def test_business_and_real_timestamp_changes_are_not_normalized_away(self):
        """不同业务结果与超过精度边界的时间变化仍须使断言失败。"""
        original = {"createdAt": "2026-12-27T04:00:00.123457Z", "resultAssetId": "asset-a", "resultStatus": "CREATED"}
        for changed in [dict(original, resultAssetId="asset-b"), dict(original, resultStatus="FAILED"),
                        dict(original, createdAt="2026-12-27T04:00:00.123459Z")]:
            with self.subTest(changed=changed):
                self.assertNotEqual(self.scenario.canonical(original), self.scenario.canonical(changed))

    def test_failure_always_contains_business_stage_and_trace_id(self):
        """业务断言失败可直接关联请求与所属业务阶段。"""
        self.scenario.stage = "撤回旧入口"
        self.scenario.trace = "synthetic-trace-1"
        with self.assertRaisesRegex(AssertionError, "阶段=撤回旧入口，trace_id=synthetic-trace-1"):
            self.scenario.check(False, "必须拒绝访问")


if __name__ == "__main__":
    unittest.main()
