"""使用固定合成身份和内容重放 MVP 第五节；所有业务变更均经过真实 HTTP API。"""

import datetime
import hashlib
import json
import re
import time
import urllib.error
import urllib.request
import uuid

# 只用于一次性验收库的虚构账号密码；报告不保存密码或登录令牌。
SYNTHETIC_PASSWORD = "Synthetic-Acceptance-Only-2026!"
ROLES = {"admin": "OWNER", "operator": "OPERATOR", "producer": "PRODUCER", "reviewer": "REVIEWER", "publisher": "PUBLISHER", "consumer": "CONSUMER"}
# 隔离验收只访问本机回环地址，不能让宿主机代理截获测试请求或合成会话。
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
# 单次 HTTP 与真实后台扫描的验收超时，单位均为秒。
HTTP_TIMEOUT_SECONDS = 30
SCAN_TIMEOUT_SECONDS = 10
SCAN_POLL_SECONDS = 0.1


class Scenario:
    """保存合成对象身份与脱敏请求证据，断言失败始终带当前阶段和 trace_id。"""

    def __init__(self, base_url, report, *, password=SYNTHETIC_PASSWORD):
        """接收隔离应用地址；状态只在本次进程中保存，不缓存历史授权。"""
        self.base_url = base_url
        # 对外展示的本机演示由启动器提供本轮随机口令，自动验收仍用固定合成口令。
        self.password = password
        self.report = report
        self.accounts = {}
        self.stage = "初始化"
        self.trace = "尚未发送请求"
        self.now = datetime.datetime.now(datetime.timezone.utc)
        self.ws = {}
        self.fixtures = {}

    def check(self, condition, description):
        """独立核对预期业务结果，失败信息只含断言与追踪标识。"""
        if not condition:
            raise AssertionError(f"阶段={self.stage}，trace_id={self.trace}：{description}")
        self.report["assertions"] += 1

    def request(self, method, path, actor=None, body=None, expected=200, file=None, fields=None, key=None, binary=False, if_match=None):
        """发送带追踪标识的请求，报告只记路径、状态和标识，不记令牌及正文。"""
        request_id = str(uuid.uuid4())
        headers = {"X-Request-Id": request_id, "X-Trace-Id": request_id}
        if actor:
            headers["satoken"] = self.accounts[actor]["token"]
        if key:
            headers["Idempotency-Key"] = key
        if if_match is not None:
            headers["If-Match"] = if_match
        data = None
        if file is not None:
            boundary = "acceptance-" + uuid.uuid4().hex
            parts = []
            for name, value in (fields or {}).items():
                parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
            filename, content, mime = file
            parts.extend([f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\nContent-Type: {mime}\r\n\r\n'.encode(), content, f'\r\n--{boundary}--\r\n'.encode()])
            data = b"".join(parts)
            headers["Content-Type"] = "multipart/form-data; boundary=" + boundary
        elif body is not None:
            data = json.dumps(body, ensure_ascii=False).encode()
            headers["Content-Type"] = "application/json"
        try:
            response = HTTP.open(urllib.request.Request(self.base_url + path, data=data, headers=headers, method=method), timeout=HTTP_TIMEOUT_SECONDS)
        except urllib.error.HTTPError as error:
            response = error
        except OSError as error:
            raise AssertionError(f"阶段={self.stage}，trace_id={request_id}：HTTP 传输失败") from error
        with response:
            status = response.status
            payload = response.read()
            self.trace = response.headers.get("X-Trace-Id", request_id)
            self.report["requests"].append({"stage": self.stage, "method": method, "path": path, "status": status,
                                            "requestId": response.headers.get("X-Request-Id", request_id), "traceId": self.trace})
        detail = ""
        if status >= 400:
            detail = json.loads(payload).get("detail", "") if payload else ""
        self.check(status == expected, f"{method} {path} 预期 {expected} 实际 {status}；{detail}")
        if binary:
            return payload
        envelope = json.loads(payload) if payload else {}
        return envelope.get("data", envelope)

    def canonical(self, value):
        """按 PostgreSQL 微秒精度比较时间；其余业务字段与不可变行结果仍逐项严格相等。"""
        if isinstance(value, dict):
            return {key: self.canonical(item) for key, item in value.items()}
        if isinstance(value, list):
            return [self.canonical(item) for item in value]
        if isinstance(value, str) and re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})", value):
            parsed = datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))
            fraction = re.search(r"\.(\d+)", value)
            if fraction and len(fraction[1]) > 6 and int(fraction[1][6:].ljust(3, "0")[:3]) >= 500:
                parsed += datetime.timedelta(microseconds=1)
            return parsed.astimezone(datetime.timezone.utc).isoformat(timespec="microseconds")
        return value

    def begin(self, stage):
        """切换到可定位的验收阶段，避免只有最后一个 HTTP 错误而没有业务上下文。"""
        self.stage = stage
        self.report["stages"].append(stage)
        print("验收阶段：" + stage, flush=True)

    def date(self, days):
        """合成使用窗口相对本轮 UTC 时刻计算，不依赖执行机器的本地时区。"""
        return (self.now + datetime.timedelta(days=days)).isoformat()

    def login(self, actor):
        """重新登录固定虚构账号，恢复后不用旧会话冒充新授权。"""
        account = self.accounts[actor]
        result = self.request("POST", "/auth/login", body={"username": account["username"], "password": self.password})
        account.update(token=result["token"], userId=result["user"]["id"])

    def workspace(self, prefix):
        """创建六个分离职责的合成成员，空间所有者保留纯管理身份。"""
        for role in ROLES:
            actor = prefix + "_" + role
            username = "qa_" + actor
            self.accounts[actor] = {"username": username}
            self.request("POST", "/auth/register", body={"username": username, "password": self.password, "displayName": "合成" + ROLES[role]}, expected=201)
            self.login(actor)
        workspace = self.request("POST", "/workspaces", prefix + "_admin", {"name": "合成空间" + prefix.upper(), "timezone": "UTC"}, 201)
        root = "/workspaces/" + workspace["id"]
        self.ws[prefix] = root
        for role in list(ROLES)[1:]:
            self.request("POST", root + "/members", prefix + "_admin", {"username": self.accounts[prefix + "_" + role]["username"], "roles": [ROLES[role]]}, 201)
        member = self.request("GET", root + "/members/me", prefix + "_consumer")
        self.request("PUT", root + "/members/" + member["userId"] + "/audiences", prefix + "_admin", {"audienceGroups": ["consultants"], "lockVersion": member["lockVersion"]})
        return root

    def upload(self, name, content, actor="a_operator", batch=None, retry_of=None, mime="text/plain"):
        """走准备、开始、真实 multipart 传输和后台扫描；不能用直接 SQL 伪造 CLEAN。"""
        root = self.ws[actor[0]]
        if batch is None:
            batch = self.request("POST", root + "/upload-batches", actor, expected=201, key=str(uuid.uuid4()))["id"]
        preparation = {"batchId": batch, "originalName": name, "declaredMimeType": mime, "declaredSizeBytes": len(content)}
        if retry_of:
            preparation["retryOfJobId"] = retry_of
        job = self.request("POST", root + "/upload-jobs/prepare", actor, preparation, 201, key=str(uuid.uuid4()))
        self.request("POST", root + "/upload-jobs/" + job["id"] + "/start", actor)
        job = self.request("POST", root + "/upload-jobs/" + job["id"] + "/content", actor,
                           file=(name, content, mime))
        self.check(job["status"] == "READY_FOR_CONFIRM", "传输后只进入待确认，不能直接成为正式版本")
        deadline = time.monotonic() + SCAN_TIMEOUT_SECONDS
        while time.monotonic() < deadline:
            job = self.request("GET", root + "/upload-jobs/" + job["id"], actor)
            if job.get("fileSecurityStatus") == "CLEAN":
                return job
            time.sleep(SCAN_POLL_SECONDS)
        self.check(False, "后台扫描未在十秒内完成")

    def source(self, purpose="EXTERNAL", until=90):
        """只使用自制合成文本和虚构证据，完整列明用途、受众、渠道、地域和 UTC 期限。"""
        return {"sourceType": "SELF_AUTHORED", "sourceName": "公开合成样例", "author": "虚构团队", "acquisitionMethod": "自制",
                "acquiredAt": self.date(-2), "reference": "synthetic-only", "evidence": "虚构许可证据",
                "purposes": [purpose], "audiences": ["consultants"], "channels": ["LOCAL"], "regions": ["CN"],
                "validFrom": self.date(-1), "validUntil": self.date(until)}

    def version(self, asset, file_id, title, kind="guide", purpose="EXTERNAL", previous=None, publish=True, until=90, business_fields=None, extra_checks=(), binding_epoch=None):
        """运营登记、独立审核和发布负责人核验分开执行；不可变内容不原地覆盖。"""
        root = self.ws["a"] + "/assets/" + asset + "/versions"
        body = {"content": {"title": title, "typeCode": kind, "tags": [], "fileIds": [file_id], "sourceLicense": self.source(purpose, until)}}
        # 历史版本升级演练仍发送旧请求，仅跨行业样例带入字段。
        if binding_epoch is not None:
            body['content']['bindingEpoch'] = binding_epoch
        if business_fields is not None:
            body["content"]["businessFields"] = business_fields
        if previous:
            body["previousVersionId"] = previous
        version = self.request("POST", root, "a_operator", body, 201, key=str(uuid.uuid4()))
        if not publish:
            return version
        path = root + "/" + version["id"]
        version = self.request("POST", path + "/submit", "a_operator", {"lockVersion": version["lockVersion"], "reviewerId": self.accounts["a_reviewer"]["userId"]})
        # 固定检查基础项，行业用例必须显式声明期望的额外检查，不能直接按返回值全部通过。
        checks = {"CONTENT_CORRECT": True, "FORMAT_READABLE": True, "PURPOSE_MATCH": True}
        checks.update(dict.fromkeys(extra_checks, True))
        version = self.request("POST", path + "/review", "a_reviewer", {"lockVersion": version["lockVersion"], "approved": True, "reason": "逐项核对合成内容", "checks": checks})
        version = self.request("POST", path + "/license", "a_publisher", {"lockVersion": version["lockVersion"], "decision": "VERIFIED", "reason": "核对虚构证据与范围"})
        return self.request("POST", path + "/publish", "a_publisher", {"lockVersion": version["lockVersion"], "scope": {"purpose": purpose, "audience": "consultants", "channel": "LOCAL", "region": "CN", "from": self.date(0), "until": self.date(min(until, 30))}})

    def asset_from_job(self, job, title, actor="a_operator"):
        """确认新建资产并验证同一确认重放仍指向原对象。"""
        path = self.ws[actor[0]] + "/upload-jobs/" + job["id"] + "/confirm"
        body = {"action": "CREATE_ASSET", "title": title}
        result = self.request("POST", path, actor, body)
        replay = self.request("POST", path, actor, body)
        self.check(result["resultAssetId"] == replay["resultAssetId"], "重复确认不得重复创建资产")
        return result["resultAssetId"]

    def plan(self, title, start=8, end=15, deadline=1):
        """生成指定受众的计划草稿，准备截止早于使用窗口至少七天。"""
        return self.request("POST", self.ws["a"] + "/plans", "a_operator", {"title": title, "purpose": "EXTERNAL", "audience": "consultants", "channel": "LOCAL", "region": "CN", "timezone": "UTC", "useFrom": self.date(start), "useUntil": self.date(end), "preparationDeadline": self.date(deadline)}, 201, key=str(uuid.uuid4()))

    def run(self):
        """完整执行盘点、CSV、覆盖、返工审核、整包发布、领取、撤回、反馈与撤权。"""
        self.begin("5.1 双空间与六种职责隔离")
        root = self.workspace("a")
        other = self.workspace("b")
        self.request("GET", root + "/assets", "a_admin", expected=403)
        for role in ROLES:
            self.request("GET", other + "/assets", "a_" + role, expected=403)
        self.begin("5.2 受管上传、重复与 CSV 映射确认对账")
        retry_batch = self.request("POST", root + "/upload-batches", "a_operator", expected=201)["id"]
        failed = self.request("POST", root + "/upload-jobs/prepare", "a_operator", {"batchId": retry_batch, "originalName": "retry-file.txt", "declaredMimeType": "text/plain", "declaredSizeBytes": 0}, 201, key=str(uuid.uuid4()))
        self.request("POST", root + "/upload-jobs/" + failed["id"] + "/start", "a_operator")
        failed = self.request("POST", root + "/upload-jobs/" + failed["id"] + "/content", "a_operator", file=("retry-file.txt", b"", "text/plain"))
        self.check(failed["status"] == "FAILED" and failed["failureCode"] == "EMPTY_FILE", "空文件必须保留逐项失败原因")
        recovered = self.upload("retry-file.txt", "修正后的合成文件".encode(), batch=retry_batch, retry_of=failed["id"])
        self.check(recovered["retryOfJobId"] == failed["id"], "单项重试必须关联原失败身份")
        # 按真实的重试传输请求追踪后台任务，上传重试和扫描自动重试分开统计。
        content_path = root + "/upload-jobs/" + recovered["id"] + "/content"
        trace = next(r["traceId"] for r in reversed(self.report["requests"]) if r["path"] == content_path)
        metrics = self.request("GET", root + "/operations/metrics?correlation=" + trace, "a_admin")
        self.check(metrics["activity"]["uploadFailed"] >= 1 and metrics["activity"]["uploadRetries"] == 1,
                   "失败上传及其重试各自保留")
        self.check({(t["kind"], t["status"], t["traceId"]) for t in metrics["tasks"]}
                   == {("OUTBOX", "PUBLISHED", trace), ("SCAN", "COMPLETED", trace)}, "重试传输链路应包含已中继和已扫描任务")
        self.check(0 < metrics["usedBytes"] < metrics["quotaBytes"], "空间已用容量与有效配额可核对")
        self.request("GET", root + "/operations/metrics", "a_operator", expected=403)
        self.check(self.request("GET", root + "/upload-jobs/" + failed["id"], "a_operator")["status"] == "FAILED", "重试不能覆盖原失败历史")
        guide_bytes = "合成复习指南第一版".encode()
        first_job = self.upload("guide-v1.txt", guide_bytes)
        first_asset = self.asset_from_job(first_job, "复习指南一")
        v1 = self.version(first_asset, first_job["fileId"], "复习指南 v1")
        revised = self.upload("guide-v2.txt", "合成复习指南修订内容".encode())
        self.request("POST", root + "/upload-jobs/" + revised["id"] + "/confirm", "a_operator", {"action": "LINK_EXISTING", "assetId": first_asset})
        v2 = self.version(first_asset, revised["fileId"], "复习指南 v2", previous=v1["id"])
        self.check(v1["id"] != v2["id"], "新版本必须保留独立身份")
        history = self.request("GET", root + "/assets/" + first_asset + "/versions", "a_operator")
        self.check(len(history["items"]) == 2, "复习指南历史应恰好包含两个版本")
        duplicate = self.upload("guide-copy.txt", guide_bytes)
        self.check(duplicate["duplicateFileId"] == first_job["fileId"], "异名同内容必须提示空间内重复")
        b_job = self.upload("guide-v1.txt", guide_bytes, "b_operator")
        b_asset = self.asset_from_job(b_job, "B独有指南", "b_operator")
        self.check(first_job["fileId"] != b_job["fileId"], "相同摘要不得跨空间共享文件身份")
        self.check(not b_job.get("duplicateAssets"), "B 的重复提示不得包含 A 的资产")
        self.request("GET", root + "/files/" + b_job["fileId"] + "/lifecycle", "a_operator", expected=404)
        self.request("GET", other + "/exports/business", "a_operator", expected=403)
        batch = self.request("POST", root + "/upload-batches", "a_operator", expected=201)["id"]
        csv_job = self.upload("guide-second.txt", "合成第二份独立指南".encode(), batch=batch)
        pending_job = self.upload("unknown-case.txt", "合成授权未知案例".encode(), batch=batch)
        csv_text = "资料编号,资料标题,类型,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to\nCSV-GUIDE,复习指南二,guide,guide-second.txt,external,synthetic,合成自制,DEMO-LICENSE,2020-01-01,2099-01-01\nCSV-UNKNOWN,授权未知案例,case,unknown-case.txt,external,,,,,\nCSV-FAILED,缺失文件,guide,missing.txt,external,synthetic,合成自制,DEMO-LICENSE,2020-01-01,2099-01-01\n"
        mapping = {"external_key": "资料编号", "title": "资料标题", "type_code": "类型"}
        preview = self.request("POST", root + "/import-jobs", "a_operator", file=("synthetic.csv", csv_text.encode(), "text/csv"), fields={"batchId": batch, "mapping": json.dumps(mapping)}, expected=201, key=str(uuid.uuid4()))
        self.check(preview["totalRows"] == 3, "CSV 必须准确预览三行")
        confirmed = self.request("POST", root + "/import-jobs/" + preview["id"] + "/confirm", "a_operator", {"decisions": []})
        self.check([confirmed[k] for k in ["createdCount", "pendingEvidenceCount", "failedCount"]] == [1, 1, 1], "CSV 独立真值为新建一、待补证据一、失败一")
        replay = self.request("POST", root + "/import-jobs/" + preview["id"] + "/confirm", "a_operator", {"decisions": []})
        self.check(self.canonical(replay["rows"]) == self.canonical(confirmed["rows"]), "CSV 重复确认不得重复写入或改变行结果（时间统一为数据库微秒精度）")
        second_asset = next(row["resultAssetId"] for row in confirmed["rows"] if row["rowNo"] == 2)
        second_version = self.version(second_asset, csv_job["fileId"], "第二份指南已审核")
        teacher_job = self.upload("teacher-internal.txt", "仅限内部教师答案".encode())
        teacher = self.asset_from_job(teacher_job, "教师内部答案")
        self.version(teacher, teacher_job["fileId"], "教师内部答案", purpose="INTERNAL")
        short_job = self.upload("policy-expiring.txt", "不能覆盖计划窗口的政策".encode())
        short_asset = self.asset_from_job(short_job, "到计划开始时已过期的政策")
        self.version(short_asset, short_job["fileId"], "到计划开始时已过期的政策", until=2)
        self.begin("5.3 固定数量覆盖、排除原因与历史批次")
        plan = self.plan("期中复习资料准备")
        path = root + "/plans/" + plan["id"]
        for code, quantity in [("guide", 2), ("case", 1)]:
            self.request("POST", path + "/requirements", "a_operator", {"stableKey": code, "title": "合成" + code, "typeCode": code, "quantity": quantity, "required": True, "deadlineAt": self.date(1), "acceptanceItems": ["CONTENT_CORRECT", "FORMAT_READABLE"], "changeReason": "固定合成真值"}, 201)
        plan = self.request("GET", path, "a_operator")
        self.request("POST", path + "/activate", "a_operator", {"lockVersion": plan["lockVersion"]})
        coverage = self.request("POST", path + "/coverage/recalculate", "a_operator", key=str(uuid.uuid4()))
        self.check(coverage["run"]["summary"]["requiredQuantity"] == 3, "计划必需数量真值为三")
        self.check(coverage["run"]["summary"]["eligibleQuantity"] == 2, "仅两份独立外部指南合格")
        self.check(coverage["run"]["summary"]["missingQuantity"] == 1, "案例内容缺口真值为一")
        reasons = {reason["reason"] for line in coverage["lines"] for reason in line["exclusions"]}
        self.check("LICENSE_SCOPE_MISMATCH" in reasons and "LICENSE_PERIOD_MISMATCH" in reasons, "内部用途和到期政策必须保留独立排除原因")
        old_run = coverage["run"]["id"]
        gap = next(gap for gap in coverage["gaps"] if gap["stableKey"] == "case")
        self.begin("5.4 制作分派、禁止自审、退回与不同文件重交")
        order = self.request("POST", root + "/work-orders", "a_operator", {"gapId": gap["id"], "requirementRevisionId": gap["requirementRevisionId"], "path": "CREATE", "title": "补充期中案例", "formatSpec": "UTF-8 合成文本", "quantity": 1, "assigneeId": self.accounts["a_producer"]["userId"], "reviewerId": self.accounts["a_reviewer"]["userId"], "dueAt": self.date(0.5)}, 201, key=str(uuid.uuid4()))
        order_path = root + "/work-orders/" + order["id"]
        order = self.request("POST", order_path + "/accept", "a_producer", {"lockVersion": order["lockVersion"]})
        case_jobs = []
        for revision in (1, 2):
            job = self.upload(f"case-v{revision}.txt", f"合成案例第{revision}版正文".encode(), "a_producer")
            self.request("POST", root + "/upload-jobs/" + job["id"] + "/confirm", "a_producer", {"action": "LINK_EXISTING", "assetId": order["stagingAssetId"]})
            case_jobs.append(job)
            deliverable = self.request("POST", order_path + "/deliverables", "a_producer", {"lockVersion": order["lockVersion"], "title": f"案例稿 v{revision}", "fileIds": [job["fileId"]], "sourceLicense": self.source(), "evidence": {"CONTENT_CORRECT": "补充依据", "FORMAT_READABLE": "UTF-8 可读"}, "notes": "合成返工"}, 201, key=str(uuid.uuid4()))
            detail = self.request("GET", order_path, "a_operator")
            order = detail["order"]
            review_body = {"lockVersion": order["lockVersion"], "approved": revision == 2, "reason": "案例依据不足" if revision == 1 else "逐项通过", "checks": {"CONTENT_CORRECT": "ISSUE" if revision == 1 else "PASS", "FORMAT_READABLE": "PASS"}}
            self.request("POST", order_path + "/deliverables/" + deliverable["id"] + "/review", "a_producer", review_body, expected=403)
            self.request("POST", order_path + "/deliverables/" + deliverable["id"] + "/review", "a_reviewer", review_body)
            order = self.request("GET", order_path, "a_operator")["order"]
        order = self.request("POST", order_path + "/publish", "a_publisher", {"lockVersion": order["lockVersion"]})
        detail = self.request("GET", order_path, "a_operator")
        self.check(len(detail["deliverables"]) == 2 and detail["reviews"][0]["reason"] == "案例依据不足", "两个不可变稿件及退回原因必须保留")
        self.check(case_jobs[0]["sha256"] != case_jobs[1]["sha256"], "修订稿必须具有独立文件内容")
        self.begin("5.5 整包锁定、逐项渠道回执与当前受众领取")
        versions = [(first_asset, v2["id"]), (second_asset, second_version["id"]), (order["stagingAssetId"], order["publishedVersionId"])]
        release = self.request("POST", root + "/releases", "a_operator", {"planId": plan["id"], "title": "两份指南与一份案例", "items": [{"assetId": asset, "versionId": version} for asset, version in versions], "openFrom": self.date(-0.01), "openUntil": self.date(15), "timezone": "UTC", "note": "固定整包发放"}, 201, key=str(uuid.uuid4()))
        release_path = root + "/releases/" + release["id"]
        release = self.request("POST", release_path + "/lock", "a_publisher", {"lockVersion": release["lockVersion"]})
        item = next(item for item in release["items"] if item["assetId"] == order["stagingAssetId"])
        claim_path = release_path + "/items/" + item["id"] + "/claims"
        self.request("POST", claim_path, "a_consumer", expected=409, key=str(uuid.uuid4()))
        self.request("POST", release_path + "/open", "a_publisher", {"lockVersion": release["lockVersion"]}, expected=409)
        for release_item in release["items"]:
            self.request("POST", release_path + "/receipts", "a_publisher", {"releaseItemId": release_item["id"], "targetIdentity": "consultants-synthetic", "entryUrl": "https://example.invalid/synthetic", "evidence": "虚构渠道核对记录", "status": "VERIFIED", "note": "人工核验"}, 201, key=str(uuid.uuid4()))
        release = self.request("POST", release_path + "/open", "a_publisher", {"lockVersion": release["lockVersion"]})
        ready = self.request("POST", path + "/coverage/recalculate", "a_operator", key=str(uuid.uuid4()))
        self.check(ready["run"]["summary"]["readyQuantity"] == 3 and ready["run"]["summary"]["fullyCovered"], "渠道核验后整包三份均就绪")
        history = self.request("GET", path + "/coverage/runs", "a_operator")
        self.check(any(run["id"] == old_run and run["summary"]["missingQuantity"] == 1 for run in history["items"]), "新计算不得覆盖旧缺口批次")
        claim = self.request("POST", claim_path, "a_consumer", expected=201, key=str(uuid.uuid4()))
        download = root + "/claims/" + claim["id"] + "/files/" + case_jobs[1]["fileId"] + "/content"
        self.check(self.request("GET", download, "a_consumer", binary=True) == "合成案例第2版正文".encode(), "领取必须下载锁定的 v2 字节")
        self.request("POST", root + "/claims/" + claim["id"] + "/view", "a_consumer")
        self.request("POST", root + "/claims/" + claim["id"] + "/confirm-use", "a_consumer", {"note": "用于虚构顾问培训"})
        self.version(first_asset, revised["fileId"], "尚未审核的指南 v3", previous=v2["id"], publish=False)
        locked = self.request("GET", release_path, "a_operator")
        self.check({item["assetVersionId"] for item in locked["items"]} == {version for _, version in versions}, "上传新稿不得改变已锁定具体版本")
        member = self.request("GET", root + "/members/me", "a_consumer")
        self.request("PUT", root + "/members/" + member["userId"] + "/audiences", "a_admin", {"audienceGroups": ["other-audience"], "lockVersion": member["lockVersion"]})
        self.request("GET", download, "a_consumer", expected=403)
        self.check(not self.request("GET", root + "/claim-catalog", "a_consumer")["items"], "受众收回后目录应为空")
        self.request("PUT", root + "/members/" + member["userId"] + "/audiences", "a_admin", {"audienceGroups": ["consultants"], "lockVersion": member["lockVersion"] + 1})
        self.begin("5.6 撤回旧入口、外部副本与反馈下一轮")
        version_path = root + "/assets/" + order["stagingAssetId"] + "/versions/" + order["publishedVersionId"]
        version = self.request("GET", root + "/assets/" + order["stagingAssetId"] + "/versions", "a_publisher")["items"][0]
        self.request("POST", version_path + "/withdraw", "a_publisher", {"lockVersion": version["lockVersion"], "reason": "合成内容不适用"})
        self.request("GET", download, "a_consumer", expected=403)
        self.request("GET", root + "/files/" + case_jobs[1]["fileId"] + "/content", "a_publisher", expected=403)
        invalidated = self.request("GET", release_path, "a_operator")
        self.check(invalidated["status"] == "INVALIDATED" and len(invalidated["dispositions"]) == 3, "撤回影响整包清单，三个已核验入口须登记外部处置")
        feedback = self.request("POST", root + "/feedback", "a_consumer", {"assetId": order["stagingAssetId"], "versionId": order["publishedVersionId"], "releaseId": release["id"], "claimId": claim["id"], "scenario": "顾问复习培训", "content": "内容不适用，请下一轮修订"}, 201, key=str(uuid.uuid4()))
        next_plan = self.plan("下一轮内容准备", 25, 35, 18)
        feedback_path = root + "/feedback/" + feedback["feedback"]["id"]
        feedback = self.request("POST", feedback_path + "/actions", "a_operator", {"lockVersion": feedback["feedback"]["lockVersion"], "actionType": "NEXT_ROUND", "summary": "转入下一轮案例需求", "planId": next_plan["id"], "requirementTitle": "修订案例", "requirementType": "case", "quantity": 1, "deadlineAt": self.date(20)})
        self.check(feedback["feedback"]["status"] == "ACTIONED" and feedback["actions"][0]["requirementId"], "转需求必须保留原反馈，不能自动关闭")
        self.request("POST", feedback_path + "/close", "a_operator", {"lockVersion": feedback["feedback"]["lockVersion"], "resolution": ""}, expected=400)
        exported = self.request("GET", root + "/exports/business", "a_operator")
        self.check(exported["counts"]["releases"] == 1 and exported["counts"]["feedbacks"] == 1, "业务导出应包含当前空间的一份清单和一份反馈")
        self.check(b_asset not in json.dumps(exported), "A 导出不得包含 B 对象")
        details = self.request("GET", root + "/exports/business/details", "a_operator")
        self.check(len(details["releaseItems"]) == 3 and len(details["workOrders"]) == 1 and len(details["feedbacks"]) == 1, "明细包含三项清单、一张制作单和一份反馈")
        self.check("members" not in details and "auditEvents" not in details and b_asset not in json.dumps(details), "运营明细不得含成员、审计及其他空间资产")
        self.begin("归档与成员停用恢复真值")
        # 已有账号仅收到邀请，不应获得另一空间的授权。恢复后须核对相同的签发标识。
        invitation = self.request("POST", root + "/invitations", "a_admin",
                                  {"username": self.accounts["b_consumer"]["username"], "roles": ["VIEWER"]}, 201)
        self.request("GET", root + "/assets", "b_consumer", expected=403)
        archive_job = self.upload("archive.txt", "归档后仍需备份的合成字节".encode())
        self.asset_from_job(archive_job, "业务归档样例")
        file_view = self.request("GET", root + "/files/" + archive_job["fileId"] + "/lifecycle", "a_operator")
        self.request("POST", root + "/files/" + archive_job["fileId"] + "/archive", "a_operator", {"lockVersion": file_view["lockVersion"], "reason": "合成保留策略演练"})
        producer = self.request("GET", root + "/members/me", "a_producer")
        self.request("PUT", root + "/members/" + producer["userId"], "a_admin", {"roles": ["PRODUCER"], "status": "DISABLED", "lockVersion": producer["lockVersion"]})
        self.request("GET", root + "/assets", "a_producer", expected=403)
        operator = self.request("GET", root + "/members/me", "a_operator")
        self.request("PUT", root + "/members/" + operator["userId"], "a_admin", {"roles": ["OPERATOR"], "status": "ACTIVE", "deniedPermissions": ["EXPORT_DATA"], "lockVersion": operator["lockVersion"]})
        self.request("GET", root + "/exports/business", "a_operator", expected=403)
        self.fixtures = {"asset": first_asset, "guideVersion": v2["id"], "guideFile": revised["fileId"], "guideSha256": revised["sha256"], "orderPath": order_path, "download": download, "releasePath": release_path, "feedbackPath": feedback_path, "archivedFile": archive_job["fileId"], "otherAsset": b_asset}
        self.fixtures["invitationId"] = invitation["id"]
        return self.fixtures

    def check_searchable_guide(self):
        """核对正常调度后当前可见附件的正文，允许升级时异步补建，不将搜索词放入请求地址。"""
        path = self.ws['a'] + '/library/text-search'
        deadline = time.monotonic() + 45
        while True:
            result = self.request('POST', path, 'a_operator', {'keyword': '复习指南修订内容'})
            hits = result['hits']['items']
            if hits or time.monotonic() >= deadline:
                break
            time.sleep(0.5)
        self.check(len(hits) == 1 and hits[0]['file']['fileId'] == self.fixtures['guideFile']
                   and hits[0]['file']['assetId'] == self.fixtures['asset'] and hits[0]['matched'] == '复习指南修订内容',
                   '正文检索必须定位正式指南的准确附件')
        self.request('POST', path, 'a_admin', {'keyword': '复习指南修订内容'}, expected=403)
        self.request('POST', path, 'b_operator', {'keyword': '复习指南修订内容'}, expected=403)

    def after_restore(self, base_url, stage="新环境恢复后的 HTTP 权限与业务复查"):
        """在全新应用会话中复核固定业务身份、字节、撤回、成员停用和空间权限。"""
        self.base_url = base_url
        self.begin(stage)
        self.request("GET", "/auth/me", "a_operator", expected=401)
        for actor in self.accounts:
            self.login(actor)
        root = self.ws["a"]
        self.request("GET", root + "/assets", "a_admin", expected=403)
        self.request("GET", root + "/assets", "a_producer", expected=403)
        self.request("GET", root + "/exports/business", "a_operator", expected=403)
        self.request("GET", root + "/exports/business/details", "a_operator", expected=403)
        inbox = self.request("GET", "/workspaces/invitations", "b_consumer")
        self.check([item["id"] for item in inbox["items"]] == [self.fixtures["invitationId"]], "恢复后待接受邀请保留原签发标识")
        self.request("GET", root + "/assets", "b_consumer", expected=403)
        for role in ROLES:
            self.request("GET", self.ws["b"] + "/assets", "a_" + role, expected=403)
        guide = self.request("GET", root + "/assets/" + self.fixtures["asset"], "a_operator")
        self.check(guide["currentVersionId"] == self.fixtures["guideVersion"], "恢复后正式版本指针不能被未审核 v3 替代")
        content = self.request("GET", root + "/assets/" + guide["id"] + "/versions/" + guide["currentVersionId"] + "/files/" + self.fixtures["guideFile"] + "/content", "a_operator", binary=True)
        self.check(hashlib.sha256(content).hexdigest() == self.fixtures["guideSha256"], "恢复后受控下载的实际字节摘要必须一致")
        self.request("GET", self.fixtures["download"], "a_consumer", expected=403)
        order = self.request("GET", self.fixtures["orderPath"], "a_operator")
        self.check(len(order["deliverables"]) == 2 and order["reviews"][0]["reason"] == "案例依据不足", "恢复后返工和审核历史完整")
        self.check(self.request("GET", self.fixtures["releasePath"], "a_operator")["status"] == "INVALIDATED", "恢复后不能复活已撤回清单")
        self.check(self.request("GET", self.fixtures["feedbackPath"], "a_operator")["feedback"]["status"] == "ACTIONED", "恢复后下一轮需求与未关闭反馈保持关联")
        self.check(self.request("GET", root + "/files/" + self.fixtures["archivedFile"] + "/lifecycle", "a_operator")["lifecycleStatus"] == "ARCHIVED", "恢复后归档状态保留")
        audits = self.request("GET", root + "/audit?size=100", "a_admin")
        self.check(bool(audits["items"]), "恢复后审计可以按当前管理权限查询")
        metrics = self.request("GET", root + "/operations/metrics", "a_admin")
        self.check(metrics["activity"]["uploadRetries"] == 1 and metrics["activity"]["auditDenied"] > 0,
                   "恢复后上传重试和拒绝审计指标应保留")
