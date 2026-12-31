"""备份恢复边界回归，全部使用临时合成文件，不连接真实数据库。"""

import hashlib
import io
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from backup_restore import (BackupError, Database, backup, check_registered, digest, inventory,
                            restore, safe_path, validate_bundle, write_json)


class BackupRestoreTest(unittest.TestCase):
    """损坏、越界和目标覆盖必须在运行数据库恢复前被明确拒绝。"""

    def setUp(self):
        """构造带一个可用文件和一个归档文件的固定管理清单。"""
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.bundle = self.root / "backup"
        objects = self.bundle / "objects"
        objects.mkdir(parents=True)
        (objects / "workspace-a").mkdir()
        (objects / "workspace-a/active.txt").write_bytes(b"active synthetic bytes")
        (objects / "workspace-a/archived.txt").write_bytes(b"archived synthetic bytes")
        (self.bundle / "database.dump").write_bytes(b"synthetic dump for validation")
        files = inventory(objects)
        self.manifest = {"formatVersion": 1, "database": {"serverMajor": 16},
                         "objects": files, "registeredFiles": [
                             {"id": str(index), "workspace_id": "workspace-a", "object_key": key,
                              "size_bytes": value["sizeBytes"], "sha256": value["sha256"],
                              "lifecycle_status": "ACTIVE" if "active.txt" in key else "ARCHIVED"}
                             for index, (key, value) in enumerate(files.items())],
                         "dump": {"sha256": digest(self.bundle / "database.dump"),
                                  "sizeBytes": (self.bundle / "database.dump").stat().st_size}}
        write_json(self.bundle / "manifest.json", self.manifest)

    def save(self):
        """持久化故障注入后的清单，验证独立于原内存对象。"""
        write_json(self.bundle / "manifest.json", self.manifest)

    def test_valid_bundle_includes_archived_bytes(self):
        """有效备份保留归档字节，并使用 UTC 无关的原始内容摘要。"""
        self.assertEqual(validate_bundle(self.bundle), self.manifest)
        self.assertEqual(len(self.manifest["registeredFiles"]), 2)
        self.assertEqual((self.bundle / "manifest.json").stat().st_mode & 0o777, 0o600)

    def test_corrupt_dump_is_rejected_before_database_access(self):
        """转储损坏不得先调用目标 SQL 或创建文件根目录。"""
        (self.bundle / "database.dump").write_bytes(b"corrupted dump")
        database = Mock()
        destination = self.root / "restored"
        with self.assertRaisesRegex(BackupError, "转储已损坏"):
            restore(database, destination, self.bundle)
        self.assertEqual(database.mock_calls, [])
        self.assertFalse(destination.exists())

    def test_missing_archived_file_is_rejected(self):
        """归档文件仍属于完整备份，不能因为不可下载而遗漏。"""
        (self.bundle / "objects/workspace-a/archived.txt").unlink()
        with self.assertRaisesRegex(BackupError, "文件缺失"):
            validate_bundle(self.bundle)

    def test_same_size_changed_content_is_rejected(self):
        """文件大小相同也必须比较 SHA-256。"""
        path = self.bundle / "objects/workspace-a/active.txt"
        path.write_bytes(b"x" * path.stat().st_size)
        with self.assertRaisesRegex(BackupError, "摘要不一致"):
            validate_bundle(self.bundle)

    def test_extra_file_is_rejected(self):
        """清单未声明的额外字节不能偷偷进入恢复目标。"""
        (self.bundle / "objects/extra.txt").write_bytes(b"extra")
        with self.assertRaisesRegex(BackupError, "多出"):
            validate_bundle(self.bundle)

    def test_traversal_and_absolute_keys_are_rejected(self):
        """拒绝跨目录、绝对路径、Windows 分隔符及空路径段。"""
        for key in ["../escape", "/absolute", "a/../escape", "a\\escape", "a//b", "a/./b", ""]:
            with self.subTest(key=key), self.assertRaises(BackupError):
                safe_path(self.root, key)

    def test_manifest_path_traversal_does_not_write_outside(self):
        """即使操作者修改清单，也不能将对象写到备份目录外。"""
        self.manifest["objects"]["../outside"] = {"sizeBytes": 1, "sha256": "a" * 64}
        self.save()
        with self.assertRaisesRegex(BackupError, "越出"):
            validate_bundle(self.bundle)
        self.assertFalse((self.root / "outside").exists())

    def test_symlinked_bytes_are_rejected(self):
        """对象目录内的链接不能读取根目录外的文件。"""
        external = self.root / "external"
        external.write_bytes(b"private outside content")
        path = self.bundle / "objects/workspace-a/active.txt"
        path.unlink()
        path.symlink_to(external)
        with self.assertRaisesRegex(BackupError, "符号链接"):
            validate_bundle(self.bundle)
        self.assertEqual(external.read_bytes(), b"private outside content")

    def test_manifest_fifo_is_rejected_without_blocking(self):
        """清单不能是管道，验证不得因打开特殊文件而等待外部写入。"""
        manifest = self.bundle / "manifest.json"
        manifest.unlink()
        os.mkfifo(manifest)
        with self.assertRaisesRegex(BackupError, "清单必须是普通文件"):
            validate_bundle(self.bundle)

    def test_deleted_tombstone_needs_no_bytes_but_cannot_revive(self):
        """已删除墓碑可以没有文件，备份中出现同键字节则必须拒绝。"""
        record = {"id": "deleted", "workspace_id": "a", "object_key": "a/deleted", "sha256": "f" * 64, "size_bytes": 10, "lifecycle_status": "DELETED"}
        check_registered([record], {})
        with self.assertRaisesRegex(BackupError, "墓碑仍存在字节"):
            check_registered([record], {"a/deleted": {"sizeBytes": 10, "sha256": "f" * 64}})

    def test_database_and_actual_file_digest_must_match(self):
        """数据库登记摘要不同于实际字节时，不能以备份文件自身完整为由放行。"""
        self.manifest["registeredFiles"][0]["sha256"] = "f" * 64
        self.save()
        with self.assertRaisesRegex(BackupError, "文件摘要或大小不一致"):
            validate_bundle(self.bundle)

    def test_existing_restore_directory_is_untouched(self):
        """恢复不能覆盖已有目录，即使目录内只存在一个标记文件。"""
        destination = self.root / "restored"
        destination.mkdir()
        (destination / "keep").write_bytes(b"keep")
        database = Mock()
        with self.assertRaisesRegex(BackupError, "目标必须不存在"):
            restore(database, destination, self.bundle)
        self.assertEqual((destination / "keep").read_bytes(), b"keep")
        self.assertEqual(database.mock_calls, [])

    def test_backup_cannot_be_created_inside_source_storage(self):
        """禁止递归复制存储到自身，前置检查失败不访问数据库。"""
        source = self.bundle / "objects"
        database = Mock()
        with self.assertRaisesRegex(BackupError, "存储目录之外"):
            backup(database, source, source / "nested")
        self.assertEqual(database.mock_calls, [])

    def test_pending_purge_blocks_backup_and_restore_before_database_access(self):
        """遗留清理副本与数据库状态尚未对账，不能被当作普通孤立字节带到新实例。"""
        storage = self.bundle / "objects"
        journal = storage / ".pending-purge"
        journal.mkdir()
        self.assertEqual(inventory(storage), self.manifest["objects"])
        (journal / "copy.pending").write_bytes(b"pending")
        database = Mock()
        with self.assertRaisesRegex(BackupError, "清理"):
            backup(database, storage, self.root / "blocked")
        self.assertEqual(database.mock_calls, [])
        self.manifest["objects"][".pending-purge/copy.pending"] = {
            "sizeBytes": 7, "sha256": digest(journal / "copy.pending")}
        self.save()
        with self.assertRaisesRegex(BackupError, "清理"):
            restore(database, self.root / "restored", self.bundle)
        self.assertEqual(database.mock_calls, [])
        self.assertFalse((self.root / "restored").exists())
        self.assertEqual((journal / "copy.pending").read_bytes(), b"pending")

    def test_copy_digest_preserves_line_counts_across_blocks(self):
        """多字节字符跨块、超长单行、转义换行和空表都须与原清单的逐字节摘要一致。"""
        from backup_restore import copy_summary
        for content in (b"", b"one\\nline\n", b"x" * (1024 * 1024 - 1) + "中文\n第二行\n".encode()):
            stream = Mock(wraps=io.BytesIO(content))
            self.assertEqual(copy_summary(stream), {"rows": content.count(b"\n"),
                                                     "sha256": hashlib.sha256(content).hexdigest()})
            for call in stream.read.call_args_list:
                self.assertTrue(0 < call.args[0] <= 1024 * 1024)

    def test_copy_failure_rejects_partial_output_without_logging_records(self):
        """客户端写出部分行后非零退出时，不接受残缺摘要，也不带回 SQL 错误正文。"""
        database = Database("synthetic", "test", "test")
        database.command = Mock(return_value=[sys.executable, "-c",
                                "import sys; print('partial'); print('private-marker',file=sys.stderr); sys.exit(1)"])
        with self.assertRaises(BackupError) as failure:
            database.table_summary("workspace")
        self.assertNotIn("private-marker", str(failure.exception))

    def test_container_option_injection_is_rejected(self):
        """容器目标必须是明确名称，不能以参数形式改变 Docker 行为。"""
        with self.assertRaisesRegex(BackupError, "容器名不合法"):
            Database("--privileged", "acceptance", "acceptance")


if __name__ == "__main__":
    unittest.main()
