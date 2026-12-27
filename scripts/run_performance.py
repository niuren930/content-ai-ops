#!/usr/bin/env python3
"""QA-007 固定规模回归，仅运行新建的临时 PostgreSQL 和回环地址 API。"""

import argparse
from concurrent.futures import ThreadPoolExecutor
import datetime
import http.client
import json
import math
import os
from pathlib import Path
import platform
import re
import subprocess
import tempfile
import threading
import time
from urllib.parse import urlsplit
import uuid

from acceptance_scenario import Scenario, SYNTHETIC_PASSWORD
from backup_restore import digest, write_json
from run_acceptance import DB_PASSWORD, ROOT, api, postgres

# 固定验收规模，不接受参数缩减样本或放宽时延目标。
ASSETS, MEMBERS, USERS, PAGE_SIZE = 1000, 100, 50, 20
# 每个账号每类请求先预热两轮，再计时十轮，整轮同步起跑。
WARMUP, ROUNDS, LIMIT_MS = 2, 10, 2000
# 包括读取完整响应体，超时或错误即失败，不重试。
TIMEOUT_SECONDS = 15


def seed(base):
    """经 HTTP 注册真实会话，创建六种职责和其余只读成员，逐一登记草稿。"""
    scenario = Scenario(base, {"requests": [], "assertions": 0, "stages": []})
    root = scenario.workspace("a")
    tokens = []
    for index in range(MEMBERS - len(scenario.accounts)):
        name = f"perf_viewer_{index:03}"
        scenario.accounts[name] = {"username": name}
        scenario.request("POST", "/auth/register", body={"username": name, "password": SYNTHETIC_PASSWORD,
                         "displayName": f"合成查看者{index}"}, expected=201)
        scenario.request("POST", root + "/members", "a_admin", {"username": name, "roles": ["VIEWER"]}, 201)
        if index < USERS:
            scenario.login(name)
            tokens.append(scenario.accounts[name]["token"])
    ids = [scenario.request("POST", root + "/assets", "a_operator", {"title": f"合成资产-{index:04}"}, 201)["id"]
           for index in range(ASSETS)]
    if len(set(tokens)) != USERS or len(set(ids)) != ASSETS:
        raise RuntimeError("会话或资产标识重复")
    return root, tokens, ids


def summarize(samples):
    """按最近秩计算毫秒百分位，缺样、重复样本、非有限值及错误响应都不可通过。"""
    expected = {(user, turn) for user in range(USERS) for turn in range(ROUNDS)}
    if len(samples) != len(expected) or {(s["user"], s["turn"]) for s in samples} != expected:
        raise ValueError("并发样本缺失或重复")
    values = sorted(s["ms"] for s in samples)
    if any(not math.isfinite(v) or v <= 0 for v in values):
        raise ValueError("样本耗时无效")
    failures = sum(not s["ok"] for s in samples)
    return {"samples": len(values), "errors": failures, "errorRate": failures / len(values),
            **{f"p{p}Ms": values[math.ceil(len(values) * p / 100) - 1] for p in (50, 95, 99)},
            "maxMs": values[-1]}


def check_response(kind, data, workspace, page, asset, known):
    """逐次确认命中目标空间、具体详情或指定的完整分页，拒绝空壳成功。"""
    if kind == "detail":
        return data["workspaceId"] == workspace and data["id"] == asset
    items = data["items"]
    return (data["page"] == page and data["size"] == PAGE_SIZE and len(items) == PAGE_SIZE
            and data["hasMore"] == ((page + 1) * PAGE_SIZE < ASSETS)
            and len({item["id"] for item in items}) == PAGE_SIZE
            and all(item["workspaceId"] == workspace and item["id"] in known for item in items))


def validate_samples(rows, report):
    """预热和计时样本必须覆盖全部账号、轮次及两类接口，任意错误使本轮失败。"""
    report["requests"] = rows
    expected = {(user, turn, kind) for user in range(USERS) for turn in range(-WARMUP, ROUNDS)
                for kind in ("list", "detail")}
    if (len(rows) != len(expected) or {(r["user"], r["turn"], r["kind"]) for r in rows} != expected
            or len({r["traceId"] for r in rows}) != len(expected)
            or not all(r["ok"] and r["status"] == 200 for r in rows)):
        raise RuntimeError("预热或正式请求失败，未重试，详见脱敏请求样本")
    for kind in ("list", "detail"):
        report[kind] = summarize([r for r in rows if r["kind"] == kind and r["turn"] >= 0])
    if any(report[k]["errors"] or report[k]["p95Ms"] > LIMIT_MS for k in ("list", "detail")):
        raise RuntimeError("列表或详情超过性能门槛")


def validate_logs(log, rows, tokens):
    """逐条核对请求日志，合成密码、会话、用户名或标题出现时只报告类别。"""
    if any(value in log for value in [SYNTHETIC_PASSWORD, DB_PASSWORD, "perf_viewer_", "合成资产-", *tokens]):
        raise RuntimeError("日志包含敏感样本")
    ids = re.findall(r"event=http request_id=([a-f0-9-]+) trace_id=\1 method=GET "
                     r"route=/api/v1/workspaces/\{workspaceId\}/assets(?:/\{assetId\})? status=200 duration_ms=\d+", log)
    if len(ids) != len(rows) or set(ids) != {r["traceId"] for r in rows}:
        raise RuntimeError("请求日志未逐项匹配预热和测量样本")
    return len(ids)


def measure(base, root, tokens, ids, report):
    """每线程独占会话与长连接，屏障等待和本地断言不计入 HTTP 耗时。"""
    url = urlsplit(base)
    barrier = threading.Barrier(USERS, timeout=TIMEOUT_SECONDS * 2)
    known = set(ids)
    workspace = root.split("/")[-1]

    def reader(user):
        """列表与详情分别同步发起，记录序号和追踪标识，不保留 URL、令牌或内容。"""
        connection = http.client.HTTPConnection(url.hostname, url.port, timeout=TIMEOUT_SECONDS)
        results = []
        try:
            for turn in range(-WARMUP, ROUNDS):
                page = (user + turn) % (ASSETS // PAGE_SIZE)
                asset = ids[((turn + WARMUP) * USERS + user) * 37 % ASSETS]
                for kind, suffix in (("list", f"?page={page}&size={PAGE_SIZE}"), ("detail", "/" + asset)):
                    trace = str(uuid.uuid4())
                    path = url.path + root + "/assets" + suffix
                    headers = {"satoken": tokens[user], "X-Trace-Id": trace, "X-Request-Id": trace}
                    barrier.wait()
                    start = time.perf_counter_ns()
                    status, ok = 0, False
                    try:
                        connection.request("GET", path, headers=headers)
                        response = connection.getresponse()
                        body = response.read()
                        elapsed = time.perf_counter_ns() - start
                        status = response.status
                        ok = (status == 200 and response.getheader("X-Trace-Id") == trace
                              and check_response(kind, json.loads(body)["data"], workspace, page, asset, known))
                    except (OSError, http.client.HTTPException, KeyError, TypeError, ValueError):
                        elapsed = time.perf_counter_ns() - start
                        connection.close()
                    results.append({"user": user, "turn": turn, "kind": kind, "traceId": trace,
                                    "ok": ok, "status": status, "ms": elapsed / 1_000_000})
                    if not ok:
                        barrier.abort()
                        return results
        except threading.BrokenBarrierError:
            pass
        finally:
            connection.close()
        return results

    with ThreadPoolExecutor(max_workers=USERS) as workers:
        rows = [row for batch in workers.map(reader, range(USERS)) for row in batch]
    validate_samples(rows, report)


def exercise(jar, artifacts, report):
    """先核对样本规模，再运行测量，并检查每次读取都有成功审计。"""
    report["jarSha256"] = digest(jar)
    report["environment"] = {"cpuCount": os.cpu_count(), "platform": platform.system(), "arch": platform.machine(),
                             "python": platform.python_version(),
                             "java": subprocess.check_output(["java", "-version"], stderr=subprocess.STDOUT, text=True).splitlines()[0]}
    with postgres("performance") as (database, port), api(jar, port, artifacts / "files", artifacts / "api.log") as base:
        report["environment"]["postgres"] = database.sql("SHOW server_version")
        print("准备合成账号和资产", flush=True)
        root, tokens, ids = seed(base)
        size = database.sql("SELECT (SELECT count(*) FROM asset), (SELECT count(*) FROM membership WHERE status='ACTIVE'), (SELECT count(*) FROM workspace)")
        if size != f"{ASSETS}|{MEMBERS}|1":
            raise RuntimeError("合成空间、资产或成员规模不符")
        print("开始并发读取", flush=True)
        measure(base, root, tokens, ids, report)
        report["databaseBytes"] = int(database.sql("SELECT pg_database_size(current_database())"))
        report["auditCounts"] = json.loads(database.sql("""
            SELECT json_object_agg(action,n) FROM (SELECT action,count(DISTINCT trace_id) n FROM audit_event
            WHERE action IN ('ASSET_LIST','ASSET_READ') AND outcome='SUCCESS' GROUP BY action) t"""))
        if report["auditCounts"] != {k: USERS * (WARMUP + ROUNDS) for k in ("ASSET_LIST", "ASSET_READ")}:
            raise RuntimeError("读取审计数量不匹配")
        audited = set(database.sql("SELECT trace_id FROM audit_event WHERE action IN ('ASSET_LIST','ASSET_READ') AND outcome='SUCCESS'").splitlines())
        if audited != {r["traceId"] for r in report["requests"]}:
            raise RuntimeError("读取审计链路与实际请求不一致")
    # API 正常关闭后再检查日志，避免与最后一次响应的过滤器收尾竞争。
    report["matchedRequestLogs"] = validate_logs((artifacts / "api.log").read_text(), report["requests"], tokens)


def main():
    """拒绝覆盖历史证据，失败时也生成脱敏报告并返回非零状态。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, default=ROOT / "server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar")
    parser.add_argument("--artifacts", type=Path)
    args = parser.parse_args()
    if not args.jar.is_file():
        parser.error("请先构建 API jar")
    os.umask(0o077)
    artifacts = args.artifacts.absolute() if args.artifacts else Path(tempfile.mkdtemp(prefix="content-ai-ops-performance-"))
    if args.artifacts:
        artifacts.mkdir(parents=True, exist_ok=False)
    report = {"status": "FAILED", "startedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "assets": ASSETS, "members": MEMBERS, "users": USERS, "pageSize": PAGE_SIZE,
              "warmup": WARMUP, "rounds": ROUNDS, "limitMs": LIMIT_MS}
    try:
        exercise(args.jar.absolute(), artifacts, report)
        report["status"] = "PASSED"
    except Exception as error:
        report["error"] = type(error).__name__
        raise
    finally:
        report["finishedAt"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        write_json(artifacts / "report.json", report)
        print(artifacts / "report.json", report["status"], report.get("list"), report.get("detail"))


if __name__ == "__main__":
    main()
