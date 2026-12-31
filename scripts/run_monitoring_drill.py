"""用独立 Compose 项目核验 API 就绪、数据库故障与原进程恢复，不连接开发库或发布端口。"""

import json
import pathlib
import secrets
import subprocess
import time

ROOT = pathlib.Path(__file__).resolve().parents[1]


def run(*args, stdin=None):
    """限制命令等待时间，失败不输出可能包含数据库参数的原始日志。"""
    result = subprocess.run(
        ["docker", *args], input=stdin, capture_output=True, timeout=100,
        encoding="utf-8", errors="replace", cwd=ROOT,
    )
    if result.returncode:
        raise RuntimeError(f"Docker 命令执行失败，退出码 {result.returncode}，请核对本地镜像、文件共享与容器状态")
    return result.stdout.strip()


def wait_health(container, expected, seconds=90):
    """使用容器实际健康状态判定接入结果，超时不忽略失败。"""
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        state = run("inspect", "--format", "{{.State.Status}} {{.State.Health.Status}}", container)
        if state == "running " + expected:
            return
        if not state.startswith("running "):
            raise RuntimeError("测试实例提前退出")
        time.sleep(2)
    raise RuntimeError(f"未按期进入 {expected}，容器状态为 {state}")


def main():
    """只复用仓库里的探针命令，所有容器、内网、凭据和卷均为本次演练新建。"""
    jars = list((ROOT / "server/target").glob("content-ai-ops-server-*.jar"))
    if len(jars) != 1:
        raise RuntimeError("请先在 server 执行 mvn -B package，并保证只有一个应用 JAR")
    source = json.loads(run("compose", "-f", "docker-compose.yml", "config", "--format", "json"))
    probe = source["services"]["api"]["healthcheck"]["test"]
    if "/actuator/health/readiness" not in " ".join(probe):
        raise RuntimeError("Compose 未使用就绪探针")
    project = "ops-test-" + secrets.token_hex(8)
    password = secrets.token_hex(24)
    # 项目名和服务名由脚本固定，清理命令不接收外部项目、卷、端口或服务参数。
    spec = {
        "networks": {"default": {"internal": True}},
        "volumes": {"testdata": {}},
        "services": {
            "postgres": {
                "image": "postgres:16-alpine",
                "environment": {"POSTGRES_PASSWORD": password},
                "volumes": ["testdata:/var/lib/postgresql/data"],
                "healthcheck": {"test": ["CMD", "pg_isready", "-U", "postgres"], "interval": "2s"},
            },
            "api": {
                "image": "eclipse-temurin:21-jre",
                "depends_on": {"postgres": {"condition": "service_healthy"}},
                "volumes": [{"type": "bind", "source": str(jars[0]), "target": "/app.jar", "read_only": True}],
                "command": ["java", "-Xmx384m", "-XX:ActiveProcessorCount=2", "-jar", "/app.jar"],
                "environment": {
                    "SPRING_DATASOURCE_URL": "jdbc:postgresql://postgres:5432/postgres",
                    "SPRING_DATASOURCE_USERNAME": "postgres",
                    "SPRING_DATASOURCE_PASSWORD": password,
                    "CONTENT_AI_OPS_STORAGE_ROOT": "/tmp/files",
                    "CONTENT_AI_OPS_MALWARE_SCANNER": "clamav",
                    "CONTENT_AI_OPS_CLAMAV_HOST": "127.0.0.1",
                },
                "healthcheck": {"test": probe, "interval": "2s", "timeout": "5s", "retries": 2, "start_period": "10s"},
            },
        },
    }

    def compose(*args):
        """通过标准输入传递临时配置，不落盘或打印凭据。"""
        return run("compose", "-p", project, "-f", "-", *args, stdin=json.dumps(spec))

    def wait_outage(dependency):
        """既要摘除流量也要确认本次故障的归因，不能把快照超时误认为依赖已被检测到。"""
        wait_health(api, "unhealthy")
        deadline = time.monotonic() + 50
        while time.monotonic() < deadline:
            if f"event=admission {dependency} ready=false" in compose("logs", "--no-color", "api"):
                run("exec", api, *live)
                wait_health(api, "unhealthy")
                return
            time.sleep(2)
        raise RuntimeError(f"未捕获指定依赖故障告警 {dependency}")

    try:
        compose("up", "-d", "--pull", "never")
        api = compose("ps", "-q", "api")
        wait_health(api, "healthy")
        started = run("inspect", "--format", "{{.State.StartedAt}}", api)
        print("启动就绪，扫描依赖不可用时 API 继续接入", flush=True)
        compose("stop", "-t", "10", "postgres")
        # 在 API 容器回环地址复用同一 HTTP 状态行检查，仅切换为存活探针。
        live = [arg.replace("/health/readiness", "/health/liveness") for arg in probe[1:]]
        wait_outage("database=DOWN storage=UP")
        print("数据库停止后就绪检查失败，存活检查仍通过", flush=True)
        compose("start", "postgres")
        wait_health(api, "healthy")
        print("数据库恢复后原实例重新就绪", flush=True)
        # 只移动本轮无业务数据的容器临时目录，验证挂载丢失期间不会补建空目录。
        run("exec", api, "mv", "/tmp/files", "/tmp/files-offline")
        wait_outage("database=UP storage=DOWN")
        run("exec", api, "test", "!", "-e", "/tmp/files")
        run("exec", api, "mv", "/tmp/files-offline", "/tmp/files")
        wait_health(api, "healthy")
        if started != run("inspect", "--format", "{{.State.StartedAt}}", api):
            raise RuntimeError("恢复过程中 API 发生重启")
        logs = compose("logs", "--no-color", "api")
        if password in logs:
            raise RuntimeError("API 日志出现本次演练的数据库口令")
        if "event=scanner_probe state=DOWN" not in logs:
            raise RuntimeError("缺少扫描引擎离线告警")
        if logs.count("event=admission database=UP storage=UP ready=true") < 3:
            raise RuntimeError("缺少首次就绪或两次恢复的对应日志")
        print("原件目录恢复后同一实例重新就绪，扫描降级告警存在，未发现本次数据库口令")
    finally:
        compose("down", "--volumes", "--timeout", "10")


if __name__ == "__main__":
    main()
