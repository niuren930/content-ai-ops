"""升级与回切验收门槛，全部使用隔离的合成数据。"""

import argparse
from copy import deepcopy
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from backup_restore import inventory
from run_acceptance import api, postgres
from run_upgrade_drill import (HISTORY, INDEX_CHECKSUM, INDEX_MIGRATION, ObjectMismatch, check_usage,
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
