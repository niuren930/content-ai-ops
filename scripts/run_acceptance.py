#!/usr/bin/env python3
"""一键创建隔离 PostgreSQL 与真实 API，重放业务闭环并恢复到第二个数据库实例。"""

import argparse
import contextlib
import datetime
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid

from acceptance_scenario import HTTP, Scenario
from backup_restore import BackupError, Database, backup, digest, inventory, restore, verify, write_json

# 所有实例均为本轮新建；容器名带随机后缀，禁止查找或清理用户现有容器。
IMAGE = "postgres:16-alpine"
DB_USER = "acceptance"
DB_PASSWORD = "Synthetic-Database-Only-2026!"
DB_NAME = "acceptance"
ROOT = Path(__file__).resolve().parent.parent
# 启动与退出的时间边界，单位为秒；超时必须失败而非跳过业务断言。
DATABASE_START_TIMEOUT_SECONDS = 20
API_START_TIMEOUT_SECONDS = 60
API_STOP_TIMEOUT_SECONDS = 30
READINESS_POLL_SECONDS = 0.1
# 恢复故障注入截断转储尾部的字节数，保留头部以进入实际恢复流程。
TRUNCATED_DUMP_TAIL_BYTES = 1024


def docker(*arguments):
    """Docker 只接收参数数组，不拼接 shell，也不打印数据库密码。"""
    result = subprocess.run(["docker", *arguments], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if result.returncode:
        raise RuntimeError("隔离容器操作失败：" + result.stderr.decode(errors="replace"))
    return result.stdout.decode().strip()


@contextlib.contextmanager
def postgres(label):
    """仅创建和清理本轮拥有的临时容器，端口只绑定本机回环地址。"""
    name = "content-ai-ops-acceptance-" + label + "-" + uuid.uuid4().hex[:10]
    docker("run", "--rm", "-d", "--name", name, "-e", "POSTGRES_USER=" + DB_USER,
           "-e", "POSTGRES_PASSWORD=" + DB_PASSWORD, "-e", "POSTGRES_DB=" + DB_NAME,
           "-p", "127.0.0.1::5432", IMAGE)
    try:
        deadline = time.monotonic() + DATABASE_START_TIMEOUT_SECONDS
        while time.monotonic() < deadline:
            # 初始化阶段的临时 PostgreSQL 只监听本地套接字，须等最终服务接受 TCP 后才能立即恢复。
            ready = subprocess.run(["docker", "exec", name, "pg_isready", "-h", "127.0.0.1",
                                    "-U", DB_USER, "-d", DB_NAME],
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if ready.returncode == 0:
                break
            time.sleep(READINESS_POLL_SECONDS)
        else:
            raise RuntimeError("隔离 PostgreSQL 未在二十秒内就绪")
        port = int(docker("port", name, "5432/tcp").split(":")[-1])
        yield Database(name, DB_NAME, DB_USER), port
    finally:
        docker("rm", "-f", name)


@contextlib.contextmanager
def api(jar, port, storage, logfile, *, migration_only=False, ocr_executable=None, metadata=None, embedding=None):
    """只启动本轮 JVM。合成库首次迁移核对时暂停业务调度，正常验收始终启动真实后台任务。"""
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        api_port = listener.getsockname()[1]
    # 只继承 JVM 运行所需环境，避免宿主机的外部配置、Flyway 地址或存储覆盖指向业务实例。
    environment = {name: os.environ[name] for name in (
        "PATH", "JAVA_HOME", "HOME", "LANG", "LC_ALL", "TMPDIR", "TEMP", "TMP", "SystemRoot"
    ) if name in os.environ}
    environment["SPRING_CONFIG_LOCATION"] = "classpath:/"
    environment.update(SPRING_DATASOURCE_URL=f"jdbc:postgresql://127.0.0.1:{port}/{DB_NAME}",
                       SPRING_DATASOURCE_USERNAME=DB_USER, SPRING_DATASOURCE_PASSWORD=DB_PASSWORD,
                       CONTENT_AI_OPS_STORAGE_ROOT=str(storage),
                       CONTENT_AI_OPS_PROCESSING_ENABLED="false" if migration_only else "true",
                       CONTENT_AI_OPS_PROCESSING_POLL_INTERVAL_MS="100", CONTENT_AI_OPS_MALWARE_SCANNER="signature")
    # 仅专用识别验收显式传入本机路径，环境变量不能改变默认验收的解析能力。
    if ocr_executable is not None:
        environment.update(CONTENT_AI_OPS_OCR_ENABLED='true', CONTENT_AI_OPS_OCR_EXECUTABLE=str(ocr_executable),
                           CONTENT_AI_OPS_TEXT_INDEX_INTERVAL_MS='500')
    # 仅辅助整理或问答专项验收显式选择规则或本机模型，普通演练不继承模型地址、密钥或开关。
    if metadata is not None:
        model, model_port = metadata
        environment.update(CONTENT_AI_OPS_METADATA_MODE='MODEL' if model else 'RULES',
                           CONTENT_AI_OPS_METADATA_MODEL=model,
                           CONTENT_AI_OPS_METADATA_ENDPOINT=f'http://127.0.0.1:{model_port}/v1/chat/completions' if model else '',
                           CONTENT_AI_OPS_METADATA_TIMEOUT_SECONDS='90', CONTENT_AI_OPS_METADATA_HOURLY_LIMIT='1',
                           CONTENT_AI_OPS_TEXT_INDEX_INTERVAL_MS='500')
    # 仅专项验收允许显式指定本机向量服务，普通演练和迁移不继承宿主机设置。
    if embedding is not None:
        model, model_port, dimensions = embedding
        environment.update(CONTENT_AI_OPS_EMBEDDING_ENABLED='true', CONTENT_AI_OPS_EMBEDDING_MODEL=model,
                           CONTENT_AI_OPS_EMBEDDING_ENDPOINT=f'http://127.0.0.1:{model_port}/v1/embeddings',
                           CONTENT_AI_OPS_EMBEDDING_DIMENSIONS=str(dimensions), CONTENT_AI_OPS_TEXT_INDEX_INTERVAL_MS='500')
    base = f"http://127.0.0.1:{api_port}/api/v1"
    with logfile.open("wb") as stream:
        process = subprocess.Popen(["java", "-jar", str(jar), f"--server.port={api_port}", "--server.address=127.0.0.1"], env=environment, stdout=stream, stderr=subprocess.STDOUT, cwd=ROOT)
        try:
            deadline = time.monotonic() + API_START_TIMEOUT_SECONDS
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError("验收 API 启动失败，详见 " + str(logfile))
                try:
                    with HTTP.open(base + "/health", timeout=1) as response:
                        if response.status == 200:
                            break
                except (OSError, urllib.error.URLError):
                    time.sleep(READINESS_POLL_SECONDS)
            else:
                raise RuntimeError("验收 API 启动超时，详见 " + str(logfile))
            yield base
        finally:
            process.terminate()
            try:
                process.wait(timeout=API_STOP_TIMEOUT_SECONDS)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


def expect_rejected(action, description):
    """负例必须明确失败，不能以跳过检查代替安全边界回归。"""
    try:
        action()
    except BackupError:
        return description
    raise AssertionError("应拒绝却成功：" + description)


def rejected_dump_preserves_empty_target(database, bundle, artifacts):
    """转储校验值合法但内容被截断时，验证 pg_restore 单事务失败后仍没有残留对象。"""
    damaged = artifacts / "truncated-dump"
    shutil.copytree(bundle, damaged)
    dump = damaged / "database.dump"
    content = dump.read_bytes()
    if len(content) <= TRUNCATED_DUMP_TAIL_BYTES:
        raise AssertionError("合成转储过小，无法执行截断恢复故障注入")
    dump.write_bytes(content[:-TRUNCATED_DUMP_TAIL_BYTES])
    manifest = json.loads((damaged / "manifest.json").read_text())
    manifest["dump"] = {"sha256": digest(dump), "sizeBytes": dump.stat().st_size}
    write_json(damaged / "manifest.json", manifest)
    destination = artifacts / "must-not-publish-partial-restore"
    result = expect_rejected(lambda: restore(database, destination, damaged), "转储内容截断时单事务回滚且不发布文件目录")
    database.require_empty()
    if destination.exists():
        raise AssertionError("失败的恢复不能发布目标文件目录")
    return result


def begin_partial_upload(scenario):
    """在真实源库留下一份只收到首片的合成任务，未扫描字节不得成为正式原件。"""
    actor = 'a_operator'
    root = scenario.ws['a']
    first = b'R' * (4 * 1024 * 1024)
    last = '恢复后的尾片'.encode()
    batch = scenario.request('POST', root + '/upload-batches', actor, expected=201, key=str(uuid.uuid4()))
    body = {'batchId': batch['id'], 'originalName': 'resume.txt', 'declaredMimeType': 'text/plain',
            'declaredSizeBytes': len(first) + len(last)}
    job = scenario.request('POST', root + '/upload-jobs/prepare', actor, body, 201, key=str(uuid.uuid4()))
    path = root + '/upload-jobs/' + job['id']
    scenario.request('POST', path + '/start', actor)
    manifest = {'hashes': [hashlib.sha256(part).hexdigest() for part in (first, last)]}
    scenario.request('POST', path + '/parts', actor, manifest)
    scenario.request('POST', path + '/parts/0', actor, file=('part', first, 'application/octet-stream'))
    state = scenario.request('GET', path, actor)
    scenario.check(state['receivedPartBytes'] == len(first) and not state.get('fileId'), '首片应仅属于未完成任务')
    return path, manifest, last, hashlib.sha256(first + last).hexdigest()


def resume_partial_upload(scenario, path, manifest, last, expected):
    """换库后以原上传人登录，复查已收片号，只补传尾片并独立核对合并结果。"""
    actor = 'a_operator'
    progress = scenario.request('POST', path + '/parts', actor, manifest)
    scenario.check(progress['received'] == [0] and progress['receivedBytes'] == 4194304, '恢复后只应有完整首片')
    scenario.request('POST', path + '/parts/1', actor, file=('part', last, 'application/octet-stream'))
    result = scenario.request('POST', path + '/parts/complete', actor)
    scenario.check(result['status'] == 'READY_FOR_CONFIRM' and result['sha256'] == expected, '恢复后合并必须匹配原件')
    repeated = scenario.request('POST', path + '/parts/complete', actor)
    scenario.check(repeated['fileId'] == result['fileId'], '重复合并不得新增文件')
    scenario.request('GET', path + '/parts', actor, expected=404)


def check_guide_answer(scenario):
    """备份前和恢复后从新会话重新查正式版，旧授权不能随附件和引文恢复。"""
    path = scenario.ws['a'] + '/library/answers'
    question = {'question': '复习指南修订内容'}
    answer = scenario.request('POST', path, 'a_operator', question)
    quotes = answer['citations']
    scenario.check(answer['mode'] == 'MATCH' and len(quotes) == 1
                   and quotes[0]['versionId'] == scenario.fixtures['guideVersion']
                   and quotes[0]['fileId'] == scenario.fixtures['guideFile']
                   and quotes[0]['quote'] == '合成复习指南修订内容' and not quotes[0]['modelAllowed'],
                   '正式版引文与存储原件、许可用途和当前版本必须一致')
    scenario.request('POST', path, 'a_admin', question, expected=403)
    scenario.request('POST', path, 'b_operator', question, expected=403)


def prepare_report(scenario):
    """冻结真实清单报告、附件和已撤销分享，恢复后逐项核对。"""
    root = scenario.ws['a']
    actor = 'a_publisher'
    request = scenario.request
    source = scenario.fixtures['releasePath'].split('/')[-1]
    preview = request('POST', root + '/reports/preview', actor, {'parameters': {
        'template': 'core.usage', 'sourceId': source, 'feedback': True, 'details': True}})

    def complete(path, body):
        """备份前等待生成与导出作业均实际完成。"""
        job = request('POST', root + path, actor, body, key=str(uuid.uuid4()))
        deadline = time.monotonic() + 30
        while job['status'] in ('QUEUED', 'RUNNING') and time.monotonic() < deadline:
            time.sleep(.5)
            job = request('GET', root + '/jobs/' + job['id'], actor)
        scenario.check(job['status'] == 'SUCCEEDED', '报告作业必须成功后再备份')
        return job['id']

    complete('/reports', {'token': preview['versionId']})
    version = '/report-versions/' + preview['versionId']
    file = root + '/exports/' + complete(version + '/exports', {'format': 'CSV'}) + '/content'
    link = root + '/report-shares/' + request('POST', root + version + '/shares', actor, {
        'username': scenario.accounts['a_operator']['username'], 'expiresAt': scenario.date(1)}, key=str(uuid.uuid4()))['id']
    request('DELETE', link, actor)
    return root + version, preview['document'], file, request('GET', file, actor, binary=True), link


def exercise(jar, artifacts, report):
    """将真实 HTTP 业务闭环与冷备份恢复串成一次不可跳过的验收。"""
    source_files = artifacts / "source-files"
    source_files.mkdir()
    bundle = artifacts / "backup"
    restored_files = artifacts / "restored-files"
    with postgres("source") as (source_db, source_port), postgres("target") as (target_db, target_port):
        with api(jar, source_port, source_files, artifacts / "source-api.log") as base:
            scenario = Scenario(base, report)
            scenario.run()
            version, document, exported, expected_bytes, revoked = prepare_report(scenario)
            scenario.check_searchable_guide()
            check_guide_answer(scenario)
            partial = begin_partial_upload(scenario)
            inbox = scenario.ws['a'] + '/inbox'
            notices = scenario.request('GET', inbox + '?filter=URGENT', 'a_consumer')['items']
            scenario.check(len(notices) == 1 and notices[0]['kind'] == 'CLAIM_WITHDRAWN' and not notices[0]['read'],
                           '撤回后领取人应看到未读停用提醒')
            scenario.request('POST', inbox + '/read', 'a_consumer', {'keys': [notices[0]['key']]})
            report["negativeChecks"].append(expect_rejected(
                lambda: backup(source_db, source_files, artifacts / "must-not-publish-live-backup"),
                "运行中的 API 不能被认定为离线备份"))
        print("验收阶段：停止源 API 后执行完整备份", flush=True)
        measurement = time.monotonic()
        report["backup"] = backup(source_db, source_files, bundle)
        report["backupSeconds"] = round(time.monotonic() - measurement, 3)
        report["sourceVerification"] = verify(source_db, source_files, bundle)
        manifest = json.loads((bundle / "manifest.json").read_text())
        # 固定真值独立于恢复时计数，不能把恢复库本身当作唯一期望来源。
        truth = {"industry_snapshot": 0, "industry_version": 0, "industry_import": 0, "industry_delivery": 0, "industry_check": 0,
                 "industry_binding": 0, "industry_preview": 0, "requirement_binding": 0, "release_binding": 0,
                 "report_snapshot": 1, "report_job": 2, "report_share": 1,
                 "semantic_index": 0, "semantic_chunk": 0, "embedding_call": 0,
                 "upload_job_part": 2, "inbox_read": 1, "workspace": 2, "user_account": 12, "membership": 12, "workspace_invitation": 1, "work_order": 1,
                 "deliverable_version": 2, "deliverable_review": 2, "content_release": 1,
                 "release_item": 3, "content_claim": 1, "feedback": 1, "feedback_action": 1,
                 "planning_plan": 2, "planning_requirement": 3, "membership_permission_deny": 1}
        for table, count in truth.items():
            scenario.check(manifest["database"]["tables"][table]["rows"] == count, f"备份固定真值 {table} 应为 {count}")
        report["syntheticTruth"] = truth
        damaged = artifacts / "damaged-backup"
        shutil.copytree(bundle, damaged)
        sample_key = next(iter(manifest["objects"]))
        (damaged / "objects" / sample_key).write_bytes(b"damaged synthetic bytes")
        report["negativeChecks"].append(expect_rejected(
            lambda: restore(target_db, restored_files, damaged), "损坏的文件备份在写入目标前被拒绝"))
        scenario.check(target_db.tables() == [] and not restored_files.exists(), "损坏备份不能改变空目标")
        report["negativeChecks"].append(expect_rejected(
            lambda: restore(source_db, artifacts / "must-not-overwrite-database", bundle), "已有业务库不能被恢复覆盖"))
        verify(source_db, source_files, bundle)
        target_db.sql("CREATE VIEW preservation_marker AS SELECT 'kept'::text value")
        report["negativeChecks"].append(expect_rejected(
            lambda: restore(target_db, restored_files, bundle), "只有视图的数据库也不属于空目标"))
        scenario.check(target_db.sql("SELECT value FROM preservation_marker") == "kept", "拒绝恢复后原有视图仍完整")
        target_db.sql("DROP VIEW preservation_marker")
        report["negativeChecks"].append(rejected_dump_preserves_empty_target(target_db, bundle, artifacts))
        print("验收阶段：恢复到第二个 PostgreSQL 实例和新文件目录", flush=True)
        measurement = time.monotonic()
        report["restore"] = restore(target_db, restored_files, bundle)
        report["restoreSeconds"] = round(time.monotonic() - measurement, 3)
        report["restoredVerification"] = verify(target_db, restored_files, bundle)
        report["negativeChecks"].append(expect_rejected(
            lambda: restore(target_db, restored_files, bundle), "已恢复的文件目录和数据库不能再次被覆盖"))
        original = (restored_files / sample_key).read_bytes()
        (restored_files / sample_key).write_bytes(b"tampered after restore")
        report["negativeChecks"].append(expect_rejected(
            lambda: verify(target_db, restored_files, bundle), "恢复后字节损坏必须被再次核对识别"))
        (restored_files / sample_key).write_bytes(original)
        # 改变字段但不改变行数，用于证明恢复验证不只是比较计数。
        target_db.sql("UPDATE user_account SET display_name='损坏的合成显示名' WHERE username='qa_a_operator'")
        report["negativeChecks"].append(expect_rejected(
            lambda: verify(target_db, restored_files, bundle), "行数相同但业务内容变化必须被行摘要识别"))
        target_db.sql("UPDATE user_account SET display_name='合成OPERATOR' WHERE username='qa_a_operator'")
        report["restoredVerification"] = verify(target_db, restored_files, bundle)
        with api(jar, target_port, restored_files, artifacts / "restored-api.log") as base:
            scenario.after_restore(base)
            scenario.check(scenario.request('GET', version, 'a_publisher')['document'] == document, '恢复后原报告必须逐项相同')
            scenario.check(scenario.request('GET', exported, 'a_publisher', binary=True) == expected_bytes, '恢复后报告附件须逐字节相同')
            scenario.request('GET', revoked, 'a_operator', expected=403)
            scenario.check_searchable_guide()
            check_guide_answer(scenario)
            resume_partial_upload(scenario, *partial)
            restored = scenario.request('GET', inbox + '?filter=URGENT', 'a_consumer')['items']
            scenario.check(restored == [dict(notices[0], read=True)], '恢复后应保留原提醒与本人已读状态')
        report["backupStillValid"] = digest(bundle / "database.dump") == manifest["dump"]["sha256"] and inventory(bundle / "objects") == manifest["objects"]
        scenario.check(report["backupStillValid"], "恢复后不能改写原始备份")


def main():
    """产物目录必须新建；成功和失败均保存可定位的脱敏报告与隔离应用日志。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, default=ROOT / "server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar", help="先执行 Maven verify 得到的应用 jar")
    parser.add_argument("--artifacts", type=Path, help="必须不存在的报告与合成备份目录；默认创建在系统临时目录")
    args = parser.parse_args()
    if not args.jar.is_file():
        parser.error("应用 jar 不存在，请先执行 mvn -f server/pom.xml -Pintegration verify")
    previous_umask = os.umask(0o077)
    artifacts = args.artifacts.absolute() if args.artifacts else Path(tempfile.mkdtemp(prefix="content-ai-ops-acceptance-"))
    if args.artifacts:
        artifacts.mkdir(mode=0o700, parents=True, exist_ok=False)
    report = {"status": "RUNNING", "startedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "assertions": 0, "requests": [], "stages": [], "negativeChecks": []}
    try:
        exercise(args.jar.absolute(), artifacts, report)
        report["status"] = "PASSED"
        return 0
    except Exception as error:
        report["status"] = "FAILED"
        report["error"] = str(error)
        if report["requests"]:
            report["lastRequest"] = report["requests"][-1]
        print("验收失败：" + str(error) + "；最近 trace_id=" + report.get("lastRequest", {}).get("traceId", "无 HTTP 请求"), file=sys.stderr)
        return 1
    finally:
        report["finishedAt"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        write_json(artifacts / "report.json", report)
        print(f"验收结果：{report['status']}，HTTP 请求 {len(report['requests'])} 次，断言 {report['assertions']} 项，故障保护 {len(report['negativeChecks'])} 项", flush=True)
        print("验收报告：" + str(artifacts / "report.json"), flush=True)
        os.umask(previous_umask)


if __name__ == "__main__":
    sys.exit(main())
