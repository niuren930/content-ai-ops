"""行业旧包兼容性演练的制品门槛，使用临时合成文件，不启动 JVM。"""

import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from run_industry_upgrade import MODULE_JAR, digest, verify_assembly


class IndustryAssemblyTest(unittest.TestCase):
    """校验指定版本与实际所有文件，避免用同一包冒充跨版本验证。"""

    def test_checks_version_and_package(self):
        """额外文件、模块变化及平台代次不符均在启动前被拒绝。"""
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / 'lib').mkdir()
            for name in ('application.jar', MODULE_JAR):
                (root / name).write_bytes(name.encode())
            files = {name: digest(root / name) for name in ('application.jar', MODULE_JAR)}
            lock = {'files': files, 'project': {'key': 'education-demo', 'platform': '0.1.0', 'sdk_api': 1}}
            (root / 'assembly.lock.json').write_text(json.dumps(lock), encoding='utf-8')
            self.assertEqual(verify_assembly(root, '0.1.0'), files[MODULE_JAR])
            with self.assertRaisesRegex(ValueError, '平台版本'):
                verify_assembly(root, '0.1.1')
            extra = root / 'lib/undeclared.jar'
            extra.write_bytes(b'extra')
            with self.assertRaisesRegex(ValueError, '制品不一致'):
                verify_assembly(root, '0.1.0')
            extra.unlink()
            (root / MODULE_JAR).write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError, '制品不一致'):
                verify_assembly(root, '0.1.0')
