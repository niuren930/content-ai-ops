#!/usr/bin/env python3
"""仅在本轮隔离实例验证 V28 升级 V44 和从冻结备份切回 V28，不接收业务连接或卷路径。"""

import argparse
import contextlib
import datetime
import hashlib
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
# V30 只增加空的匹配条件表，固定空表摘要与迁移校验值，不忽略其他业务行差异。
MATCHING_MIGRATION = 'V30__requirement_matching.sql'
MATCHING_CHECKSUM = 557762890
MATCHING_TABLE = 'requirement_matching'
# V31 仅允许新增两张空的历史目标表，不能根据现状编造旧名单。
TARGET_MIGRATION = 'V31__release_targets.sql'
TARGET_CHECKSUM = 1274907619
TARGET_TABLES = ('release_target_snapshot', 'release_target_member')
# V32 只新增空类型目录及需求修订关联，不推断历史资料类型或审核要求。
TYPE_MIGRATION = 'V32__content_type_revisions.sql'
TYPE_CHECKSUM = 405174278
TYPE_TABLES = ('content_type_revision', 'requirement_type_revision')
# V33 只增加组织目录、成员归属和开放时单位快照，旧名单没有单位归属信息。
UNIT_MIGRATION = 'V33__workspace_units.sql'
UNIT_CHECKSUM = 1720288777
UNIT_TABLES = ('workspace_unit', 'membership_unit', 'release_unit_capture', 'release_unit_member')
# V34 个人已读只在本人查看时登记，不预置旧数据。
INBOX_MIGRATION = 'V34__inbox_reads.sql'
INBOX_CHECKSUM = -1606885316
INBOX_TABLE = 'inbox_read'
# V35 仅新增空正文索引表，迁移阶段禁止后台提取；启动调度后自动补齐已有附件。
TEXT_MIGRATION = 'V35__file_text_index.sql'
TEXT_CHECKSUM = 745866270
TEXT_TABLE = 'file_text_index'
# V36 新增未完成上传的分片表，旧任务没有可恢复的分片，禁止补造进度。
PART_MIGRATION = 'V36__upload_job_parts.sql'
PART_CHECKSUM = 1582311463
PART_TABLE = 'upload_job_part'
# V37 仅给 V35 的正文派生表增加 OCR 状态与页码，V28 冻结库没有正文行。
OCR_MIGRATION = 'V37__text_recognition.sql'
OCR_CHECKSUM = 1565343080
# V38 只新增辅助整理运行表，升级时不能生成历史模型调用或补造采纳记录。
ADVICE_MIGRATION = 'V38__metadata_suggestion.sql'
ADVICE_CHECKSUM = 983496879
ADVICE_TABLE = 'metadata_suggestion'
# V39 仅新增模型选段的受保护运行记录，旧版不得凭空产生问答调用。
ANSWER_MIGRATION = 'V39__knowledge_answer.sql'
ANSWER_CHECKSUM = -1137794092
ANSWER_TABLE = 'knowledge_answer'
# V41 扩充命令回执允许的操作，新增三张空报告表。
REPORT_MIGRATION = 'V41__report_center.sql'
REPORT_CHECKSUM = 1804713644
REPORT_TABLES = ('report_snapshot', 'report_job', 'report_share')
# V40 仅增加三张语义索引和调用计量表，迁移不能访问模型或生成向量。
SEMANTIC_MIGRATION = 'V40__semantic_index.sql'
SEMANTIC_CHECKSUM = -768974201
SEMANTIC_TABLES = ('semantic_index', 'semantic_chunk', 'embedding_call')
# V44 增加行业统计快照，禁止根据新定义回填历史。
INSIGHTS_MIGRATION = 'V44__industry_insights.sql'
INSIGHTS_CHECKSUM = 1850089089
INSIGHTS_TABLE = 'industry_snapshot'
# V43 不自动绑定旧稿，不补造历史检查结论。
QUALITY_MIGRATION = 'V43__industry_quality.sql'
QUALITY_CHECKSUM = 1010482966
QUALITY_TABLES = ('industry_version', 'industry_import', 'industry_delivery', 'industry_check')
# V42 只增加四张行业配置和绑定表，既有空间保持原始语义。
INDUSTRY_MIGRATION = 'V42__industry_rules.sql'
INDUSTRY_CHECKSUM = -257660565
INDUSTRY_TABLES = ('industry_binding', 'industry_preview', 'requirement_binding', 'release_binding')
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


def verify_empty_addition(after, version, script, checksum, names):
    """逐次核对只新增空表的迁移，返回用于比对上一个版本的原始业务表集合。"""
    check_history(after['migrations'], version)
    last = after['migrations'][-1]
    if (last['script'] != script or last['checksum'] != checksum or last['installed_rank'] != version
            or after['tables'][HISTORY]['rows'] != version):
        raise ValueError(f'V{version} 迁移与预期不一致')
    tables = dict(after['tables'])
    counts = dict(after['workspaceCounts'])
    for name in names:
        if (tables.pop(name, None) != {'rows': 0, 'sha256': hashlib.sha256(b'').hexdigest()}
                or counts.pop(name, None) != []):
            raise ValueError(f'V{version} 新增表 {name} 必须为空')
    tables[HISTORY] = {'rows': version - 1}
    return dict(after, migrations=after['migrations'][:-1], tables=tables, workspaceCounts=counts)


def compare_matching_upgrade(before, after):
    """保留 V29 的全部校验并单独核对匹配条件表。"""
    return compare_upgrade(before, verify_empty_addition(after, 30, MATCHING_MIGRATION, MATCHING_CHECKSUM, (MATCHING_TABLE,)))


def compare_target_upgrade(before, after):
    """逐项校验 V31 迁移和空名单，再核对 V30 与 V29。"""
    return compare_matching_upgrade(before, verify_empty_addition(after, 31, TARGET_MIGRATION, TARGET_CHECKSUM, TARGET_TABLES))


def compare_type_upgrade(before, after):
    """校验类型配置迁移及历史绑定表，再逐项核对既有冻结数据。"""
    return compare_target_upgrade(before, verify_empty_addition(after, 32, TYPE_MIGRATION, TYPE_CHECKSUM, TYPE_TABLES))


def compare_unit_upgrade(before, after):
    """核对新目录与单位快照为空，再验证之前全部迁移和冻结的业务数据。"""
    return compare_type_upgrade(before, verify_empty_addition(after, 33, UNIT_MIGRATION, UNIT_CHECKSUM, UNIT_TABLES))


def compare_inbox_upgrade(before, after):
    """验证新回执表为空，保留既有每一项空间、归属及历史迁移核验。"""
    return compare_unit_upgrade(before, verify_empty_addition(after, 34, INBOX_MIGRATION, INBOX_CHECKSUM, (INBOX_TABLE,)))


def compare_text_upgrade(before, after):
    """只排除本次新增且已验证为空的派生表，逐次核对原业务数据和权限。"""
    return compare_inbox_upgrade(before, verify_empty_addition(after, 35, TEXT_MIGRATION, TEXT_CHECKSUM, (TEXT_TABLE,)))


def compare_insights_upgrade(before, after):
    """首次升级只允许增加空的统计表，原报告与批次保持不变。"""
    return compare_quality_upgrade(before, verify_empty_addition(after, 44, INSIGHTS_MIGRATION, INSIGHTS_CHECKSUM, (INSIGHTS_TABLE,)))


def compare_quality_upgrade(before, after):
    """首次升级只增加空的行业字段绑定和质量记录。"""
    return compare_industry_upgrade(before, verify_empty_addition(after, 43, QUALITY_MIGRATION, QUALITY_CHECKSUM, QUALITY_TABLES))


def compare_industry_upgrade(before, after):
    """首次升级不得启用扩展或为历史需求推断行业绑定。"""
    return compare_report_upgrade(before, verify_empty_addition(after, 42, INDUSTRY_MIGRATION, INDUSTRY_CHECKSUM, INDUSTRY_TABLES))


def compare_report_upgrade(before, after):
    """报告中心首次升级为空，已有命令回执和原业务表必须逐行不变。"""
    return compare_semantic_upgrade(before, verify_empty_addition(after, 41, REPORT_MIGRATION, REPORT_CHECKSUM, REPORT_TABLES))


def compare_semantic_upgrade(before, after):
    """仅允许 V40 新增空索引、片段和额度记录表，继续逐项核对旧版本。"""
    return compare_answer_upgrade(before, verify_empty_addition(after, 40, SEMANTIC_MIGRATION, SEMANTIC_CHECKSUM, SEMANTIC_TABLES))


def compare_answer_upgrade(before, after):
    """核对问答迁移版本与空表，再验证 V28 以来的每项增量。"""
    return compare_advice_upgrade(before, verify_empty_addition(after, 39, ANSWER_MIGRATION, ANSWER_CHECKSUM, (ANSWER_TABLE,)))


def compare_advice_upgrade(before, after):
    """先确认辅助整理运行表为空，再逐项核对之前的迁移和业务行。"""
    return compare_recognition_upgrade(before, verify_empty_addition(after, 38, ADVICE_MIGRATION, ADVICE_CHECKSUM, (ADVICE_TABLE,)))


def compare_recognition_upgrade(before, after):
    """先核对 OCR 迁移，既有正文表仍须满足 V35 的空表真值。"""
    return compare_part_upgrade(before, verify_empty_addition(after, 37, OCR_MIGRATION, OCR_CHECKSUM, ()))


def compare_part_upgrade(before, after):
    """核对分片表为空，再递归校验全部既有迁移及冻结业务表。"""
    return compare_text_upgrade(before, verify_empty_addition(after, 36, PART_MIGRATION, PART_CHECKSUM, (PART_TABLE,)))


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

    scenario.begin("在新库恢复 V28，首次运行 V44 后停机核对")
    with timed(report, "upgrade"), postgres("v44") as (database, port):
        report["candidateRestore"] = restore(database, upgraded, bundle)
        # 首次启动只访问健康查询，业务登录会追加审计，因此先离线比较再重新登录。
        with api(candidate, port, upgraded, output / "migration.log", migration_only=True):
            pass
        with database.offline():
            report["unchangedTables"] = compare_insights_upgrade(frozen["database"], database.snapshot())
            scenario.check(database.sql("SELECT EXISTS (SELECT 1 FROM pg_index WHERE "
                                        "indexrelid='public.idx_asset_workspace_created_id'::regclass "
                                        "AND indrelid='public.asset'::regclass AND indisvalid AND indisready)") == "t",
                           "V29 资产分页索引应已生效")
            scenario.check(database.sql("SELECT EXISTS (SELECT 1 FROM pg_index WHERE indexrelid='public.file_text_index_trgm'::regclass "
                                        "AND indrelid='public.file_text_index'::regclass AND indisvalid AND indisready)") == 't',
                           "正文检索索引应已生效")
            scenario.check(database.registered_files() == frozen["registeredFiles"], "升级后文件登记必须逐一相符")
            require_matching_objects(upgraded, frozen)
        with api(candidate, port, upgraded, output / "upgraded.log") as base:
            scenario.after_restore(base, "V44 重新登录与业务复核")
            scenario.check_searchable_guide()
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
                        help="当前 V44 可执行包")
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
