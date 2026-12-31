#!/usr/bin/env python3
"""仅在本轮隔离实例验证 V28 升级 V29 和从冻结备份切回 V28，不接收业务连接或卷路径。"""

import argparse
import contextlib
import datetime
import os
import secrets
from pathlib import Path
import sys
import tempfile
import time
import traceback

from acceptance_scenario import Scenario
from backup_restore import backup, digest, inventory, restore, validate_bundle, write_json
from run_acceptance import ROOT, api, postgres

# V29 只允许新增索引，不允许借版本变更忽略任意业务表、授权或文件差异。
HISTORY = "flyway_schema_history"
INDEX_MIGRATION = "V29__asset_workspace_created_order.sql"
# 已发布迁移的 Flyway 校验值来自 V29 空库验收，避免同名脚本被替换。
INDEX_CHECKSUM = -876818774
# 队列收敛检查的等待上限及轮询间隔，单位为秒。
DRAIN_TIMEOUT_SECONDS = 10
DRAIN_POLL_SECONDS = 0.2
# 合成上传的单份上限与单位换算，保持低于默认 25 MiB 的单文件限制。
SAMPLE_FILE_MIB = 8
MIB = 1024 * 1024


def check_history(history, version):
    """核对真实运行结果，禁止同版本互测、跳过迁移、失败迁移或误用其他升级路径。"""
    if [item["version"] for item in history] != [str(n) for n in range(1, version + 1)]:
        raise ValueError("迁移版本与演练路径不符")
    if any(item["success"] is not True for item in history):
        raise ValueError("存在失败迁移")


def compare_upgrade(before, after):
    """只排除可解释的 Flyway 历史表变化，业务表行摘要、空间计数与数据库主版本必须完全相同。"""
    check_history(before["migrations"], 28)
    check_history(after["migrations"], 29)
    extra = after["migrations"][-1]
    if (after["migrations"][:-1] != before["migrations"] or extra["script"] != INDEX_MIGRATION
            or extra["checksum"] != INDEX_CHECKSUM or extra["installed_rank"] != 29):
        raise ValueError("迁移历史或 V29 校验值发生变化")
    if before["serverMajor"] != 16 or after["serverMajor"] != 16:
        raise ValueError("此演练只覆盖 PostgreSQL 16")
    if before["workspaceCounts"] != after["workspaceCounts"]:
        raise ValueError("升级后空间计数发生变化")
    original = dict(before["tables"])
    upgraded = dict(after["tables"])
    if original.pop(HISTORY)["rows"] != 28 or upgraded.pop(HISTORY)["rows"] != 29:
        raise ValueError("迁移表行数不符")
    if original != upgraded:
        raise ValueError("升级后业务表集合、行数或摘要发生变化")
    return len(original)


class ObjectMismatch(ValueError):
    """候选卷与冻结时文件集合不一致，不能继续切换流量。"""


def require_matching_objects(storage, frozen):
    """正例与故障演练共用同一个上线前校验，拒绝丢失、篡改和未登记的新增文件。"""
    if inventory(storage) != frozen["objects"]:
        raise ObjectMismatch("候选原件与冻结清单不一致")


def queues_drained(queues):
    """要求合成场景的两类队列都有成功记录，不能以空结果、失败或缺失队列通过核验。"""
    return (len(queues) == 2 and {q["kind"] for q in queues} == {"OUTBOX", "SCAN"}
            and all(q["completed"] > 0 and q["pending"] == q["processing"] == q["failed"] == 0
                    for q in queues))


def quotas(scenario, *, require_drained=False):
    """由各自空间的管理员读取有效配额及实际计量，不能跨空间合并。"""
    result = {}
    for key in ("a", "b"):
        deadline = time.monotonic() + DRAIN_TIMEOUT_SECONDS
        while True:
            data = scenario.request("GET", scenario.ws[key] + "/operations/metrics", key + "_admin")
            if not require_drained or queues_drained(data["queues"]):
                break
            if time.monotonic() >= deadline:
                raise TimeoutError("恢复调度后中继或扫描队列未正常收敛")
            time.sleep(DRAIN_POLL_SECONDS)
        result[key] = {"usedBytes": data["usedBytes"], "quotaBytes": data["quotaBytes"]}
    return result


def check_usage(spaces, expected, files):
    """从登记记录独立汇总实际用量，归档仍计量，物理清理的墓碑不再占用。"""
    for name, quota in expected.items():
        workspace = spaces[name].split("/")[-1]
        used = sum(row["size_bytes"] for row in files
                   if row["workspace_id"] == workspace and row["lifecycle_status"] != "DELETED")
        if used <= 0 or used != quota["usedBytes"] or used > quota["quotaBytes"]:
            raise ValueError("空间配额或已用字节与文件登记不符")


@contextlib.contextmanager
def timed(report, step):
    """每段使用单调时钟，耗时含该段验收，不用于承诺实际停机时间。"""
    started = time.monotonic()
    try:
        yield
    finally:
        report["seconds"][step] = round(time.monotonic() - started, 3)


def sample_size(value):
    """单次最多追加 1 GiB 合成原件，避免误填字节数占满本地演练卷。"""
    size = int(value)
    if not 0 <= size <= 1024:
        raise argparse.ArgumentTypeError("追加合成样本总量须为 0 到 1024 MiB")
    return size


def add_samples(scenario, size):
    """分批上传不同的纯文本，单份不超过 8 MiB，仍走实际预检、扫描、去重与草稿登记。"""
    if size == 0:
        return
    scenario.begin("通过上传与登记增加合成容量样本")
    before = quotas(scenario)
    for offset in range(0, size, SAMPLE_FILE_MIB):
        count = min(SAMPLE_FILE_MIB, size - offset) * MIB
        content = secrets.token_hex(count // 2).encode("ascii")
        job = scenario.upload(f"sample-{offset}.txt", content)
        scenario.asset_from_job(job, f"合成容量样本 {offset}")
    actual = quotas(scenario, require_drained=True)
    updated = dict(before["a"], usedBytes=before["a"]["usedBytes"] + size * MIB)
    scenario.check(actual == {"a": updated, "b": before["b"]}, "容量样本必须逐字节计入目标空间")


def rehearse(previous, candidate, output, report, size=0):
    """按顺序关闭旧服务、升级副本并尝试回切，不在同一数据库混跑两个版本。"""
    source = output / "source-files"
    source.mkdir()
    bundle = output / "frozen"
    upgraded = output / "upgraded-files"
    rollback = output / "rollback-files"
    old_hash, new_hash = digest(previous), digest(candidate)
    if old_hash == new_hash:
        raise ValueError("升级包与旧包相同")
    report["jars"] = {"previous": old_hash, "candidate": new_hash}
    with postgres("v28") as (database, port):
        with api(previous, port, source, output / "source.log") as base:
            scenario = Scenario(base, report)
            scenario.run()
            add_samples(scenario, size)
            expected = quotas(scenario)
        scenario.begin("冻结 V28 双空间原件、授权与证据")
        with timed(report, "backup"):
            report["backup"] = backup(database, source, bundle)
            frozen = validate_bundle(bundle)
            check_history(frozen["database"]["migrations"], 28)
            check_usage(scenario.ws, expected, frozen["registeredFiles"])
            report["quotas"] = expected
            report["sampleMiB"] = size
            report["objectBytes"] = sum(item["sizeBytes"] for item in frozen["objects"].values())

    scenario.begin("在新库恢复 V28，首次运行 V29 后停机核对")
    with timed(report, "upgrade"), postgres("v29") as (database, port):
        report["candidateRestore"] = restore(database, upgraded, bundle)
        # 首次启动只访问健康查询，业务登录会追加审计，因此先离线比较再重新登录。
        with api(candidate, port, upgraded, output / "migration.log", migration_only=True):
            pass
        with database.offline():
            report["unchangedTables"] = compare_upgrade(frozen["database"], database.snapshot())
            scenario.check(database.sql("SELECT EXISTS (SELECT 1 FROM pg_index WHERE "
                                        "indexrelid='public.idx_asset_workspace_created_id'::regclass "
                                        "AND indrelid='public.asset'::regclass AND indisvalid AND indisready)") == "t",
                           "V29 资产分页索引应已生效")
            scenario.check(database.registered_files() == frozen["registeredFiles"], "升级后文件登记必须逐一相符")
            require_matching_objects(upgraded, frozen)
        with api(candidate, port, upgraded, output / "upgraded.log") as base:
            scenario.after_restore(base, "V29 重新登录与业务复核")
            scenario.check(quotas(scenario, require_drained=True) == expected, "升级后各空间配额及占用保持不变")
        # 先证明业务复查没有破坏原件，避免把非预期变化归为后续故障注入。
        require_matching_objects(upgraded, frozen)
        # 只在本轮已停止的候选实例注入多余文件，证明异常能被发现，保留候选现场。
        scenario.begin("模拟上线复核失败，拒绝开放候选实例")
        with (upgraded / "unexpected-drill-object").open("xb") as marker:
            marker.write(b"synthetic")
        try:
            require_matching_objects(upgraded, frozen)
        except ObjectMismatch:
            report["rollbackReason"] = "UNEXPECTED_OBJECT"
        else:
            raise AssertionError("未拒绝额外原件，演练失败")

    scenario.begin("由同一份冻结备份恢复到第三个空库和新目录")
    with timed(report, "rollback"), postgres("rollback") as (database, port):
        scenario.check(validate_bundle(bundle) == frozen, "冻结备份在此次演练期间必须保持不变")
        report["rollbackRestore"] = restore(database, rollback, bundle)
        with api(previous, port, rollback, output / "rollback.log") as base:
            scenario.after_restore(base, "回切 V28 后重新登录与业务复核")
            scenario.check(quotas(scenario, require_drained=True) == expected, "回切后各空间配额及占用保持不变")
            scenario.begin("核对完成后在回切实例恢复合成写入")
            content = "回切后写入验证".encode()
            job = scenario.upload("rollback.txt", content)
            scenario.asset_from_job(job, "回切后验收")
            actual = quotas(scenario, require_drained=True)
            updated = dict(expected["a"], usedBytes=expected["a"]["usedBytes"] + len(content))
            scenario.check(actual == {"a": updated, "b": expected["b"]}, "新增原件只在目标空间计量一次")
    scenario.check(validate_bundle(bundle) == frozen, "重新写入不能改变冻结备份")


def main():
    """报告只记录阶段、计数、摘要和脱敏请求证据，拒绝复用既有产物目录。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--previous-jar", type=Path, required=True, help="已核验来源的 V28 可执行包")
    parser.add_argument("--jar", type=Path, default=ROOT / "server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar",
                        help="当前 V29 可执行包")
    parser.add_argument("--artifacts", type=Path, help="不存在的本地演练目录，默认在临时目录新建")
    parser.add_argument("--sample-mib", type=sample_size, default=0, help="追加合成文本总量，0 到 1024 MiB，默认 0")
    args = parser.parse_args()
    if not args.previous_jar.is_file() or not args.jar.is_file():
        parser.error("需要两个已构建的应用包")
    output = args.artifacts.absolute() if args.artifacts else Path(tempfile.mkdtemp(prefix="ops-upgrade-"))
    if args.artifacts:
        output.mkdir(mode=0o700, parents=True, exist_ok=False)
    report = {"status": "RUNNING", "startedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "assertions": 0, "requests": [], "stages": [], "seconds": {}}
    try:
        rehearse(args.previous_jar.absolute(), args.jar.absolute(), output, report, args.sample_mib)
        report["status"] = "PASSED"
        return 0
    except Exception as failure:
        report["status"] = "FAILED"
        report["errorType"] = type(failure).__name__
        # 只记录代码位置，不把驱动消息、请求正文或路径复制到报告。
        frame = traceback.extract_tb(failure.__traceback__)[-1]
        report["errorAt"] = f"{Path(frame.filename).name}:{frame.lineno}"
        stage = report["stages"][-1] if report["stages"] else "初始化"
        print(f"演练中断于 {stage}，错误类型 {report['errorType']}，位置 {report['errorAt']}", file=sys.stderr)
        return 1
    finally:
        report["finishedAt"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        write_json(output / "report.json", report)
        print(f"升级回切 {report['status']}，报告位于 {output / 'report.json'}", flush=True)


if __name__ == "__main__":
    os.umask(0o077)
    sys.exit(main())
