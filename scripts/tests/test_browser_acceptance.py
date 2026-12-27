"""浏览器门禁必须识别空执行和跳过，不能只依赖 Playwright 的零退出码。"""

import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from run_browser_acceptance import validate_browser_report


class BrowserReportTest(unittest.TestCase):
    """只写入临时报告，不启动容器或访问应用。"""

    def test_empty_skipped_failed_or_retried_execution_is_rejected(self):
        """即使进程正常退出，未完整执行的报告也不得发布 PASSED。"""
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / 'playwright-report.json'
            for statistics in (
                {'expected': 0, 'unexpected': 0, 'skipped': 0, 'flaky': 0},
                {'expected': 5, 'unexpected': 0, 'skipped': 1, 'flaky': 0},
                {'expected': 5, 'unexpected': 1, 'skipped': 0, 'flaky': 0},
                {'expected': 5, 'unexpected': 0, 'skipped': 0, 'flaky': 1},
            ):
                with self.subTest(statistics=statistics):
                    report.write_text(json.dumps({'stats': statistics}))
                    with self.assertRaisesRegex(RuntimeError, '失败、跳过、重试均为零'):
                        validate_browser_report(report)

    def test_only_complete_success_returns_the_original_counts(self):
        """成功报告保留原数量，缺少报告或关键字段时不补造成功数据。"""
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / 'playwright-report.json'
            statistics = {'expected': 6, 'unexpected': 0, 'skipped': 0, 'flaky': 0}
            report.write_text(json.dumps({'stats': statistics}))
            self.assertEqual(statistics, validate_browser_report(report))
            report.write_text('{}')
            with self.assertRaises(KeyError):
                validate_browser_report(report)
            report.unlink()
            with self.assertRaises(FileNotFoundError):
                validate_browser_report(report)


if __name__ == '__main__':
    unittest.main()
