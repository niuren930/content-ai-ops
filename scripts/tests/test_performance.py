"""验证固定规模、回归阈值、日志脱敏和响应内容校验，单测不启动服务。"""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import run_performance as perf


class PerformanceGateTest(unittest.TestCase):
    """回归门禁必须独立识别预热失败、缺样和长尾超限。"""

    def setUp(self):
        """生成与真实请求相同的两类样本和唯一追踪标识。"""
        self.rows = [{"user": user, "turn": turn, "kind": kind, "traceId": f"{user}-{turn}-{kind}",
                      "status": 200, "ok": True, "ms": 1}
                     for user in range(perf.USERS) for turn in range(-perf.WARMUP, perf.ROUNDS)
                     for kind in ("list", "detail")]

    def test_p95_uses_nearest_rank_separately_excluding_warmup(self):
        """每类五百次，最慢二十五个不进入 P95，第二十六个超过上限必须失败。"""
        for kind in ("list", "detail"):
            rows = [dict(row, ms=3000 if row["turn"] < 0 else 1) for row in self.rows]
            measured = [row for row in rows if row["kind"] == kind and row["turn"] >= 0]
            for row in measured[:25]:
                row["ms"] = 2200
            measured[25]["ms"] = 2000
            report = {}
            perf.validate_samples(rows, report)
            self.assertEqual(report[kind]["samples"], 500)
            self.assertEqual(report[kind]["p95Ms"], 2000)
            measured[25]["ms"] = 2000.001
            with self.assertRaises(RuntimeError):
                perf.validate_samples(rows, {})

    def test_incomplete_duplicate_bad_and_nonfinite_requests_fail(self):
        """错误返回、重复用户轮次和异常耗时都不能折算成低延迟成功。"""
        for rows in ([], self.rows[:-1], self.rows[:-1] + [self.rows[0]],
                     [dict(self.rows[0], status=403)] + self.rows[1:],
                     self.rows[:-1] + [dict(self.rows[-1], ok=False)],
                     self.rows[:-1] + [dict(self.rows[-1], ms=float("nan"))]):
            with self.assertRaises((RuntimeError, ValueError)):
                perf.validate_samples(rows, {})

    def test_cross_workspace_and_empty_pages_are_rejected(self):
        """即使 HTTP 成功，空数据或其他空间的资产也不能达标。"""
        self.assertFalse(perf.check_response("detail", {"workspaceId": "b", "id": "x"}, "a", 0, "x", {"x"}))
        self.assertFalse(perf.check_response("list", {"page": 0, "size": 20, "items": []}, "a", 0, "x", {"x"}))

    def test_log_must_contain_each_trace_once_and_no_sensitive_marker(self):
        """拒绝会话、合成密码、正文、重复记录或未关联请求。"""
        line = ("event=http request_id=aa trace_id=aa method=GET "
                "route=/api/v1/workspaces/{workspaceId}/assets status=200 duration_ms=8\n")
        rows = [{"traceId": "aa"}]
        self.assertEqual(1, perf.validate_logs(line, rows, ["token-marker"]))
        for log in ("", line * 2, line.replace("trace_id=aa", "trace_id=ab"), line + "token-marker",
                    line + perf.SYNTHETIC_PASSWORD, line + perf.DB_PASSWORD, line + "合成资产-0010"):
            with self.assertRaises(RuntimeError):
                perf.validate_logs(log, rows, ["token-marker"])
