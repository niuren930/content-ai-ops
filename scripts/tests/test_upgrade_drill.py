"""升级与回切验收门槛，全部使用隔离的合成数据。"""

import argparse
import hashlib
from copy import deepcopy
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from backup_restore import inventory
from run_acceptance import api, postgres
from run_upgrade_drill import (INSIGHTS_MIGRATION, INSIGHTS_CHECKSUM, INSIGHTS_TABLE, compare_insights_upgrade,
                               QUALITY_MIGRATION, QUALITY_CHECKSUM, QUALITY_TABLES, compare_quality_upgrade,
                               INDUSTRY_MIGRATION, INDUSTRY_CHECKSUM, INDUSTRY_TABLES, compare_industry_upgrade,
                               REPORT_MIGRATION, REPORT_CHECKSUM, REPORT_TABLES, compare_report_upgrade,
                               SEMANTIC_MIGRATION, SEMANTIC_CHECKSUM, SEMANTIC_TABLES, compare_semantic_upgrade,
                               ANSWER_MIGRATION, ANSWER_CHECKSUM, ANSWER_TABLE, compare_answer_upgrade,
                               ADVICE_MIGRATION, ADVICE_CHECKSUM, ADVICE_TABLE, compare_advice_upgrade,
                               OCR_MIGRATION, OCR_CHECKSUM, compare_recognition_upgrade,
                               PART_TABLE, PART_CHECKSUM, PART_MIGRATION, compare_part_upgrade,
                               TEXT_TABLE, TEXT_CHECKSUM, TEXT_MIGRATION, compare_text_upgrade,
                               INBOX_TABLE, INBOX_CHECKSUM, INBOX_MIGRATION, compare_inbox_upgrade,
                               UNIT_TABLES, UNIT_CHECKSUM, UNIT_MIGRATION, compare_unit_upgrade,
                               TYPE_TABLES, TYPE_CHECKSUM, TYPE_MIGRATION, compare_type_upgrade,
                               TARGET_TABLES, TARGET_CHECKSUM, TARGET_MIGRATION, compare_target_upgrade,
                               MATCHING_CHECKSUM, MATCHING_MIGRATION, MATCHING_TABLE, compare_matching_upgrade,
                               HISTORY, INDEX_CHECKSUM, INDEX_MIGRATION, ObjectMismatch, check_usage,
                               add_samples, compare_upgrade, queues_drained, rehearse, require_matching_objects, sample_size)


class UpgradeDrillTest(unittest.TestCase):
    """升级只允许新增既定迁移，不能用相同表数或总容量掩盖权限和内容变化。"""

    def setUp(self):
        """构造 V28 冻结清单与只追加 V29 的迁移结果。"""
        self.old = {
            "serverMajor": 16,
            "migrations": [{"version": str(i), "success": True, "installed_rank": i,
                            "checksum": i, "script": f"V{i}__sample.sql"} for i in range(1, 29)],
            "workspaceCounts": {"membership": [{"workspaceId": "a", "rows": 1}]},
            "tables": {HISTORY: {"rows": 28}, "membership": {"rows": 1, "sha256": "a" * 64}},
        }
        self.new = deepcopy(self.old)
        self.new["migrations"].append({"version": "29", "success": True, "installed_rank": 29,
                                       "checksum": INDEX_CHECKSUM, "script": INDEX_MIGRATION})
        self.new["tables"][HISTORY] = {"rows": 29}

    def test_only_known_index_migration_can_change(self):
        """全量行摘要比较前后不能改写输入，否则后续回切检查会错误通过。"""
        original = deepcopy(self.old)
        self.assertEqual(compare_upgrade(self.old, self.new), 1)
        self.assertEqual(self.old, original)
        for version in (self.old, self.new):
            with self.assertRaises(ValueError):
                compare_upgrade(version, version)

    def test_rejects_changed_history_or_permissions(self):
        """任何旧迁移、业务摘要、空间身份或数据库版本偏差均拒绝放行。"""
        for path, value in (
            (("migrations", 3, "checksum"), 0), (("migrations", -1, "success"), False),
            (("migrations", -1, "script"), "replaced.sql"), (("migrations", -1, "checksum"), -1),
            (("migrations", 6, "version"), "9"), (("tables", HISTORY, "rows"), 28),
            (("serverMajor",), 17), (("workspaceCounts", "membership", 0, "workspaceId"), "b"),
            (("tables", "membership", "sha256"), "b" * 64), (("tables", "extra"), {"rows": 0}),
        ):
            with self.subTest(path=path):
                changed = deepcopy(self.new)
                field = changed
                for name in path[:-1]:
                    field = field[name]
                field[path[-1]] = value
                with self.assertRaises(ValueError):
                    compare_upgrade(self.old, changed)

    def test_matching_migration_only_adds_an_empty_table(self):
        """不能忽略新增行、意外工作空间、前序校验值偏差或既有数据变化。"""
        latest = deepcopy(self.new)
        latest['migrations'].append({'version': '30', 'installed_rank': 30, 'success': True,
                                     'script': MATCHING_MIGRATION, 'checksum': MATCHING_CHECKSUM})
        latest['tables'][HISTORY] = {'rows': 30}
        latest['tables'][MATCHING_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        latest['workspaceCounts'][MATCHING_TABLE] = []
        self.assertEqual(compare_matching_upgrade(self.old, latest), 1)
        for section, key, value in [('tables', MATCHING_TABLE, {'rows': 1}), ('workspaceCounts', MATCHING_TABLE, [{}]),
                                    ('tables', 'membership', {'rows': 0}), ('tables', HISTORY, {'rows': 29})]:
            changed = deepcopy(latest)
            changed[section][key] = value
            with self.assertRaises(ValueError):
                compare_matching_upgrade(self.old, changed)
        for index in (-1, -2):
            changed = deepcopy(latest)
            changed['migrations'][index]['checksum'] = 0
            with self.assertRaises(ValueError):
                compare_matching_upgrade(self.old, changed)

        latest['migrations'].append({'version': '31', 'installed_rank': 31, 'success': True,
                                     'script': TARGET_MIGRATION, 'checksum': TARGET_CHECKSUM})
        latest['tables'][HISTORY] = {'rows': 31}
        for table in TARGET_TABLES:
            latest['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            latest['workspaceCounts'][table] = []
        self.assertEqual(compare_target_upgrade(self.old, latest), 1)
        for table in TARGET_TABLES:
            wrong = deepcopy(latest)
            wrong['workspaceCounts'][table] = [{'workspaceId': 'x', 'rows': 1}]
            with self.assertRaises(ValueError):
                compare_target_upgrade(self.old, wrong)

        latest['migrations'].append({'version': '32', 'installed_rank': 32, 'success': True,
                                     'script': TYPE_MIGRATION, 'checksum': TYPE_CHECKSUM})
        latest['tables'][HISTORY] = {'rows': 32}
        for table in TYPE_TABLES:
            latest['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            latest['workspaceCounts'][table] = []
        self.assertEqual(compare_type_upgrade(self.old, latest), 1)
        for table in TYPE_TABLES:
            wrong = deepcopy(latest)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_type_upgrade(self.old, wrong)
        for index in (-1, -2, -3, -4):
            wrong = deepcopy(latest)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_type_upgrade(self.old, wrong)

        latest['migrations'].append({'version': '33', 'installed_rank': 33, 'success': True,
                                     'script': UNIT_MIGRATION, 'checksum': UNIT_CHECKSUM})
        latest['tables'][HISTORY] = {'rows': 33}
        for table in UNIT_TABLES:
            latest['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            latest['workspaceCounts'][table] = []
        self.assertEqual(compare_unit_upgrade(self.old, latest), 1)
        for table in UNIT_TABLES:
            wrong = deepcopy(latest)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_unit_upgrade(self.old, wrong)
        for index in (-1, -2, -3, -4, -5):
            wrong = deepcopy(latest)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_unit_upgrade(self.old, wrong)

        latest['migrations'].append({'version': '34', 'installed_rank': 34, 'success': True,
                                     'script': INBOX_MIGRATION, 'checksum': INBOX_CHECKSUM})
        latest['tables'][HISTORY] = {'rows': 34}
        latest['tables'][INBOX_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        latest['workspaceCounts'][INBOX_TABLE] = []
        self.assertEqual(compare_inbox_upgrade(self.old, latest), 1)
        for index in (-1, -2, -3, -4, -5, -6):
            wrong = deepcopy(latest)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_inbox_upgrade(self.old, wrong)
        indexed = deepcopy(latest)
        indexed['migrations'].append({'version': '35', 'installed_rank': 35, 'success': True,
                                      'script': TEXT_MIGRATION, 'checksum': TEXT_CHECKSUM})
        indexed['tables'][HISTORY] = {'rows': 35}
        indexed['tables'][TEXT_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        indexed['workspaceCounts'][TEXT_TABLE] = []
        self.assertEqual(compare_text_upgrade(self.old, indexed), 1)
        for index in range(-7, 0):
            wrong = deepcopy(indexed)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_text_upgrade(self.old, wrong)
        parts = deepcopy(indexed)
        parts['migrations'].append({'version': '36', 'installed_rank': 36, 'success': True,
                                    'script': PART_MIGRATION, 'checksum': PART_CHECKSUM})
        parts['tables'][HISTORY] = {'rows': 36}
        parts['tables'][PART_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        parts['workspaceCounts'][PART_TABLE] = []
        self.assertEqual(compare_part_upgrade(self.old, parts), 1)
        for index in range(-8, 0):
            wrong = deepcopy(parts)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_part_upgrade(self.old, wrong)
        recognized = deepcopy(parts)
        recognized['migrations'].append({'version': '37', 'installed_rank': 37, 'success': True,
                                         'script': OCR_MIGRATION, 'checksum': OCR_CHECKSUM})
        recognized['tables'][HISTORY] = {'rows': 37}
        self.assertEqual(compare_recognition_upgrade(self.old, recognized), 1)
        for index in range(-9, 0):
            wrong = deepcopy(recognized)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_recognition_upgrade(self.old, wrong)
        advised = deepcopy(recognized)
        advised['migrations'].append({'version': '38', 'installed_rank': 38, 'success': True,
                                      'script': ADVICE_MIGRATION, 'checksum': ADVICE_CHECKSUM})
        advised['tables'][HISTORY] = {'rows': 38}
        advised['tables'][ADVICE_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        advised['workspaceCounts'][ADVICE_TABLE] = []
        self.assertEqual(compare_advice_upgrade(self.old, advised), 1)
        for index in range(-10, 0):
            wrong = deepcopy(advised)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_advice_upgrade(self.old, wrong)
        answered = deepcopy(advised)
        answered['migrations'].append({'version': '39', 'installed_rank': 39, 'success': True,
                                       'script': ANSWER_MIGRATION, 'checksum': ANSWER_CHECKSUM})
        answered['tables'][HISTORY] = {'rows': 39}
        answered['tables'][ANSWER_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        answered['workspaceCounts'][ANSWER_TABLE] = []
        self.assertEqual(compare_answer_upgrade(self.old, answered), 1)
        for index in range(-11, 0):
            wrong = deepcopy(answered)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_answer_upgrade(self.old, wrong)
        semantic = deepcopy(answered)
        semantic['migrations'].append({'version': '40', 'installed_rank': 40, 'success': True,
                                       'script': SEMANTIC_MIGRATION, 'checksum': SEMANTIC_CHECKSUM})
        semantic['tables'][HISTORY] = {'rows': 40}
        for table in SEMANTIC_TABLES:
            semantic['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            semantic['workspaceCounts'][table] = []
        self.assertEqual(compare_semantic_upgrade(self.old, semantic), 1)
        for table in SEMANTIC_TABLES:
            wrong = deepcopy(semantic)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_semantic_upgrade(self.old, wrong)
        reports = deepcopy(semantic)
        reports['migrations'].append({'version': '41', 'installed_rank': 41, 'success': True,
                                      'script': REPORT_MIGRATION, 'checksum': REPORT_CHECKSUM})
        reports['tables'][HISTORY] = {'rows': 41}
        for table in REPORT_TABLES:
            reports['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            reports['workspaceCounts'][table] = []
        self.assertEqual(compare_report_upgrade(self.old, reports), 1)
        for table in REPORT_TABLES:
            wrong = deepcopy(reports)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_report_upgrade(self.old, wrong)
        industry = deepcopy(reports)
        industry['migrations'].append({'version': '42', 'installed_rank': 42, 'success': True,
                                       'script': INDUSTRY_MIGRATION, 'checksum': INDUSTRY_CHECKSUM})
        industry['tables'][HISTORY] = {'rows': 42}
        for table in INDUSTRY_TABLES:
            industry['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            industry['workspaceCounts'][table] = []
        self.assertEqual(compare_industry_upgrade(self.old, industry), 1)
        for table in INDUSTRY_TABLES:
            wrong = deepcopy(industry)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_industry_upgrade(self.old, wrong)
        quality = deepcopy(industry)
        quality['migrations'].append({'version': '43', 'installed_rank': 43, 'success': True,
                                      'script': QUALITY_MIGRATION, 'checksum': QUALITY_CHECKSUM})
        quality['tables'][HISTORY] = {'rows': 43}
        for table in QUALITY_TABLES:
            quality['tables'][table] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
            quality['workspaceCounts'][table] = []
        self.assertEqual(compare_quality_upgrade(self.old, quality), 1)
        for table in QUALITY_TABLES:
            wrong = deepcopy(quality)
            wrong['tables'][table]['rows'] = 1
            with self.assertRaises(ValueError):
                compare_quality_upgrade(self.old, wrong)
        insights = deepcopy(quality)
        insights['migrations'].append({'version': '44', 'installed_rank': 44, 'success': True,
                                       'script': INSIGHTS_MIGRATION, 'checksum': INSIGHTS_CHECKSUM})
        insights['tables'][HISTORY] = {'rows': 44}
        insights['tables'][INSIGHTS_TABLE] = {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
        insights['workspaceCounts'][INSIGHTS_TABLE] = []
        self.assertEqual(compare_insights_upgrade(self.old, insights), 1)
        for index in range(-16, 0):
            wrong = deepcopy(insights)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_insights_upgrade(self.old, wrong)
        insights['tables'][INSIGHTS_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_insights_upgrade(self.old, insights)
        quality['migrations'][-1]['checksum'] = -1
        with self.assertRaises(ValueError):
            compare_quality_upgrade(self.old, quality)
        for index in range(-14, 0):
            wrong = deepcopy(industry)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_industry_upgrade(self.old, wrong)
        for index in range(-13, 0):
            wrong = deepcopy(reports)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_report_upgrade(self.old, wrong)
        for index in range(-12, 0):
            wrong = deepcopy(semantic)
            wrong['migrations'][index]['checksum'] = -1
            with self.assertRaises(ValueError):
                compare_semantic_upgrade(self.old, wrong)
        answered['tables'][ANSWER_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_answer_upgrade(self.old, answered)
        advised['tables'][ADVICE_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_advice_upgrade(self.old, advised)
        recognized['tables'][TEXT_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_recognition_upgrade(self.old, recognized)
        parts['tables'][PART_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_part_upgrade(self.old, parts)
        indexed['tables'][TEXT_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_text_upgrade(self.old, indexed)
        latest['tables'][INBOX_TABLE]['rows'] = 1
        with self.assertRaises(ValueError):
            compare_inbox_upgrade(self.old, latest)

    def test_rejects_extra_missing_and_substituted_bytes(self):
        """模拟额外文件、原件缺失及等长替换，三个故障都必须阻止切换。"""
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            item = root / "original"
            item.write_bytes(b"before")
            frozen = {"objects": inventory(root)}
            require_matching_objects(root, frozen)
            item.write_bytes(b"change")
            with self.assertRaises(ObjectMismatch):
                require_matching_objects(root, frozen)
            item.unlink()
            with self.assertRaises(ObjectMismatch):
                require_matching_objects(root, frozen)
            item.write_bytes(b"before")
            (root / "extra").write_bytes(b"extra")
            with self.assertRaises(ObjectMismatch):
                require_matching_objects(root, frozen)

    def test_quotas_include_archived_and_exclude_tombstones_per_space(self):
        """即使两个空间的合计不变，也不能跨空间抵消或忽略归档。"""
        spaces = {"a": "/workspaces/first", "b": "/workspaces/second"}
        files = [{"workspace_id": "first", "size_bytes": 4, "lifecycle_status": "ARCHIVED"},
                 {"workspace_id": "second", "size_bytes": 2, "lifecycle_status": "ACTIVE"},
                 {"workspace_id": "second", "size_bytes": 4, "lifecycle_status": "DELETED"}]
        quotas = {"a": {"usedBytes": 4, "quotaBytes": 4}, "b": {"usedBytes": 2, "quotaBytes": 5}}
        check_usage(spaces, quotas, files)
        with self.assertRaises(ValueError):
            check_usage(spaces, {"a": quotas["b"], "b": quotas["a"]}, files)
        quotas["a"]["quotaBytes"] = 3
        with self.assertRaises(ValueError):
            check_usage(spaces, quotas, files)

    def test_capacity_sample_bounds_and_exact_last_block(self):
        """拒绝越界输入，零值不产生上传，非整批容量只上传所需余量。"""
        for value in ("-1", "1025"):
            with self.assertRaises(argparse.ArgumentTypeError):
                sample_size(value)
        self.assertEqual(sample_size("1024"), 1024)
        scenario = Mock()
        add_samples(scenario, 0)
        self.assertFalse(scenario.mock_calls)
        initial = {"a": {"usedBytes": 3}, "b": {"usedBytes": 1}}
        result = {"a": {"usedBytes": 3 + 9 * 1024 * 1024}, "b": initial["b"]}
        with patch("run_upgrade_drill.quotas", side_effect=[initial, result]):
            add_samples(scenario, 9)
        self.assertEqual([len(call.args[1]) for call in scenario.upload.call_args_list],
                         [8 * 1024 * 1024, 1024 * 1024])
        self.assertEqual(scenario.asset_from_job.call_count, 2)
        self.assertTrue(scenario.check.call_args.args[0])

    def test_same_jar_is_rejected_before_creating_a_database(self):
        """改名的同一应用包不能作为跨版本证据。"""
        with tempfile.TemporaryDirectory() as folder, patch("run_upgrade_drill.postgres") as database:
            root = Path(folder)
            for name in ("one.jar", "two.jar"):
                (root / name).write_bytes(b"same-version")
            with self.assertRaisesRegex(ValueError, "相同"):
                rehearse(root / "one.jar", root / "two.jar", root, {})
            database.assert_not_called()

    def test_cannot_accept_missing_failed_or_unfinished_queue(self):
        """两个空间的扫描与中继均应恢复，不能只依据积压清零放行。"""
        done = {"pending": 0, "failed": 0, "processing": 0, "completed": 2}
        scan = dict(done, kind="SCAN")
        relay = dict(done, kind="OUTBOX")
        self.assertTrue(queues_drained([scan, relay]))
        for queues in ([], [scan], [scan, scan], [relay, dict(scan, failed=1)],
                       [relay, dict(scan, completed=0)], [dict(relay, processing=1), scan],
                       [scan, dict(relay, pending=1)]):
            self.assertFalse(queues_drained(queues))

    def test_only_migration_phase_disables_processing_and_excludes_host_configuration(self):
        """宿主机 Flyway 和外部配置不会传给合成实例，迁移结束后恢复业务调度。"""
        with tempfile.TemporaryDirectory() as folder, patch("run_acceptance.subprocess.Popen") as start, \
                patch("run_acceptance.HTTP.open") as http, \
                patch.dict("os.environ", {"SPRING_FLYWAY_URL": "private-host",
                                          "SPRING_APPLICATION_JSON": "private-config",
                                          "CONTENT_AI_OPS_PROCESSING_ENABLED": "false"}):
            start.return_value.poll.return_value = None
            http.return_value.__enter__.return_value.status = 200
            for options, expected in (({"migration_only": True}, "false"), ({}, "true")):
                root = Path(folder)
                with api(root / "app.jar", 12345, root, root / "app.log", **options):
                    env = start.call_args.kwargs["env"]
                    self.assertEqual(env["CONTENT_AI_OPS_PROCESSING_ENABLED"], expected)
                    self.assertEqual(env["SPRING_CONFIG_LOCATION"], "classpath:/")
                    self.assertNotIn("SPRING_FLYWAY_URL", env)
                    self.assertNotIn("SPRING_APPLICATION_JSON", env)
                    self.assertIn("127.0.0.1:12345", env["SPRING_DATASOURCE_URL"])

    def test_postgres_waits_for_final_tcp_listener(self):
        """临时套接字已开放时仍要等 TCP 成功，再向调用方返回隔离数据库。"""
        with patch("run_acceptance.docker", return_value="127.0.0.1:23456") as docker, \
                patch("run_acceptance.subprocess.run", side_effect=[Mock(returncode=1), Mock(returncode=0)]) as ready:
            with postgres("test") as (_, port):
                self.assertEqual(port, 23456)
                self.assertEqual(ready.call_count, 2)
                for check in ready.call_args_list:
                    self.assertEqual(check.args[0][3:6], ["pg_isready", "-h", "127.0.0.1"])
            self.assertEqual(docker.call_args.args[:2], ("rm", "-f"))
