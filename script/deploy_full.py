#!/usr/bin/env python3
"""file-sync-system 完整部署脚本。

用法（在仓库根目录执行）:
  python script/deploy_full.py precheck
  python script/deploy_full.py backup
  python script/deploy_full.py upload
  python script/deploy_full.py apply [--only db,backend,worker,frontend]
  python script/deploy_full.py verify
  python script/deploy_full.py rollback [--stamp 20261202-153000] [--only backend,worker,frontend]

环境变量（都有默认值；口令必须由环境提供，不写死）:
  DEPLOY_HOST   必填（部署服务器地址）
  DEPLOY_USER   默认 root
  DEPLOY_PWD    必填（SSH 口令），不落盘、不写进日志
  DEPLOY_ROOT   默认 /file-sync-system
  DEPLOY_SITE   默认 /opt/1panel/www/sites/$DEPLOY_HOST/index
  DEPLOY_STAMP  默认按 UTC+8 当前时间生成，如 20261202-153000
  BUILD_PROXY   worker 构建期代理，默认直连
  PYTHON        可选，指定带 paramiko 的解释器

约定:
  * 所有远程命令通过 `bash -s` 以 stdin 下发，避免引号/heredoc 被拆坏；
  * 命令参数以列表/文本形式传入，不在本地拼 shell 字符串执行；
  * 上传后逐一比对 sha256，不一致即中止；
  * 备份只写 $DEPLOY_ROOT/backups/<STAMP>/，本地临时产物只写仓库根 .tmp/。
"""
import hashlib
import io
import os
import sys
import tarfile
import time

try:
    import paramiko
except ImportError:  # pragma: no cover
    print("缺少 paramiko：请用带 paramiko 的 Python 运行",
          file=sys.stderr)
    raise SystemExit(2)

HOST = os.environ.get("DEPLOY_HOST", "")
USER = os.environ.get("DEPLOY_USER", "root")
PWD = os.environ.get("DEPLOY_PWD", "")
ROOT = os.environ.get("DEPLOY_ROOT", "/file-sync-system")
SITE = os.environ.get("DEPLOY_SITE", f"/opt/1panel/www/sites/{HOST}/index")
BUILD_PROXY = os.environ.get("BUILD_PROXY", "")

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(REPO, "backend", "target", "file-sync-system-1.0.0-SNAPSHOT.jar")
WORKER_DIR = os.path.join(REPO, "crawler-worker-go")
DIST_DIR = os.path.join(REPO, "frontend", "dist")
OPS_DIR = os.path.join(REPO, ".tmp", "ops")
WORKER_TGZ = os.path.join(OPS_DIR, "worker-src.tgz")
FRONT_TGZ = os.path.join(OPS_DIR, "frontend-dist.tgz")
STAMP_FILE = os.path.join(OPS_DIR, "deploy-stamp.txt")

# 相对 crawler-worker-go 的排除项（按路径组件匹配；本地调试二进制、缓存、临时目录不入包）
WORKER_EXCLUDE_DIRS = {".tmp", ".git", "bin", ".cache", "node_modules"}
WORKER_EXCLUDE_SUFFIX = (".exe", ".test", ".out", ".log")


# ---------------------------------------------------------------- 基础设施

def stamp() -> str:
    if os.environ.get("DEPLOY_STAMP"):
        return os.environ["DEPLOY_STAMP"]
    if os.path.isfile(STAMP_FILE):
        with open(STAMP_FILE, "r", encoding="utf-8") as f:
            value = f.read().strip()
            if value:
                return value
    value = time.strftime("%Y%m%d-%H%M%S", time.gmtime(time.time() + 8 * 3600))
    os.makedirs(OPS_DIR, exist_ok=True)
    with open(STAMP_FILE, "w", encoding="utf-8") as f:
        f.write(value)
    return value


STAMP = stamp()
BACKUP = f"{ROOT}/backups/{STAMP}"
STAGE = f"{ROOT}/stage/{STAMP}"
JAR_REMOTE = f"{ROOT}/backend/target/file-sync-system-1.0.0-SNAPSHOT.jar"


def connect():
    if not HOST:
        raise SystemExit("缺少 DEPLOY_HOST 环境变量")
    if not PWD:
        raise SystemExit("缺少 DEPLOY_PWD 环境变量（脚本不硬编码口令）")
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(HOST, username=USER, password=PWD, timeout=25,
              banner_timeout=40, auth_timeout=40)
    c.get_transport().set_keepalive(30)
    return c


def run(c, script, title=None, timeout=1800, check=True):
    """以 bash -s 执行脚本；返回 (rc, stdout)。check=True 时 rc!=0 抛异常。"""
    print(f"\n===== {title or 'run'} =====", flush=True)
    stdin, stdout, stderr = c.exec_command("bash -s", timeout=timeout)
    stdin.write(script)
    stdin.channel.shutdown_write()
    out = stdout.read().decode("utf-8", "replace")
    err = stderr.read().decode("utf-8", "replace")
    rc = stdout.channel.recv_exit_status()
    if out.strip():
        print(out.rstrip(), flush=True)
    if err.strip():
        print("[stderr] " + err.rstrip(), flush=True)
    print(f"[rc={rc}]", flush=True)
    if check and rc != 0:
        raise SystemExit(f"远程步骤失败: {title} rc={rc}")
    return rc, out


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def sftp_put(c, local, remote, label):
    size = os.path.getsize(local)
    print(f"\n>> 上传 {label} ({size / 1048576:.1f} MB) -> {remote}", flush=True)
    sftp = c.open_sftp()
    t0 = time.time()
    done = [0]

    def cb(transferred, total):
        pct = int(transferred * 100 / max(total, 1))
        if pct >= done[0] + 25:
            done[0] = pct
            print(f"   {pct}% ({transferred / 1048576:.0f}/{total / 1048576:.0f} MB)", flush=True)

    try:
        sftp.put(local, remote, callback=cb)
    finally:
        sftp.close()
    print(f"   完成，用时 {time.time() - t0:.1f}s", flush=True)


# ---------------------------------------------------------------- 打包

def make_worker_tgz():
    if not os.path.isdir(WORKER_DIR):
        raise SystemExit(f"worker 源码目录不存在: {WORKER_DIR}")
    os.makedirs(OPS_DIR, exist_ok=True)
    count = 0
    with tarfile.open(WORKER_TGZ, "w:gz") as tar:
        for base, dirs, files in os.walk(WORKER_DIR):
            dirs[:] = [d for d in dirs if d not in WORKER_EXCLUDE_DIRS]
            for name in files:
                if name.endswith(WORKER_EXCLUDE_SUFFIX):
                    continue
                full = os.path.join(base, name)
                rel = os.path.relpath(full, REPO).replace(os.sep, "/")
                tar.add(full, arcname=rel)
                count += 1
    print(f"打包 worker 源码: {WORKER_TGZ} （{count} 个文件）")
    return WORKER_TGZ


def make_front_tgz():
    if not os.path.isdir(DIST_DIR):
        raise SystemExit(f"前端产物不存在（先 npm run build）: {DIST_DIR}")
    os.makedirs(OPS_DIR, exist_ok=True)
    count = 0
    with tarfile.open(FRONT_TGZ, "w:gz") as tar:
        for base, _dirs, files in os.walk(DIST_DIR):
            for name in files:
                full = os.path.join(base, name)
                rel = os.path.relpath(full, DIST_DIR).replace(os.sep, "/")
                tar.add(full, arcname=rel)
                count += 1
    print(f"打包前端产物: {FRONT_TGZ} （{count} 个文件）")
    return FRONT_TGZ


# ---------------------------------------------------------------- 步骤

def step_precheck(c):
    run(c, f"""
set -u
cd {ROOT} || {{ echo "目录不存在: {ROOT}"; exit 1; }}

echo '=== 容器 ==='
docker ps --format '{{{{.Names}}}}\t{{{{.Status}}}}' || true

echo
echo '=== 资源 ==='
free -m | head -3
df -h / | tail -1
nproc

echo
echo '=== compose 服务 ==='
docker compose config --services 2>/dev/null | tr '\\n' ' '; echo

echo
echo '=== 后端运行环境（新版 application-docker.yml 默认兼容历史库） ==='
docker inspect --format '{{{{range .Config.Env}}}}{{{{println .}}}}{{{{end}}}}' file-sync-system | grep -E '^(SPRING_PROFILES_ACTIVE|SPRING_FLYWAY_VALIDATE_ON_MIGRATE)=' || echo '请核对后端运行环境与历史库兼容配置'

echo
echo '=== Flyway 最近 6 条 ==='
docker exec file-sync-postgres psql -U filesync -d filesync -t -A -F'|' \\
  -c "select version, description, success from flyway_schema_history order by installed_rank desc limit 6;" 2>&1

echo
echo '=== 进行中的任务（RUNNING 需人工确认） ==='
docker exec file-sync-postgres psql -U filesync -d filesync -t -A -F'|' \\
  -c "select id, site_code, content_type, task_source, status, progress_percent from crawler_task where status in ('RUNNING','PENDING') order by id;" 2>&1

echo
echo '=== Redis 队列 ==='
docker exec file-sync-redis redis-cli XINFO GROUPS crawler:tasks 2>&1 | tr '\\n' ' '; echo
docker exec file-sync-redis redis-cli XLEN crawler:tasks:follow 2>&1

echo
echo '=== 站点目录 ==='
ls -ld {SITE} 2>&1
stat -c '%U:%G %a' {SITE} 2>/dev/null || true

echo
echo '=== 服务器版 worker Dockerfile 适配（必须保留） ==='
grep -nE 'GOPROXY|playwright-core|ms-playwright-driver' {ROOT}/crawler-worker-go/Dockerfile 2>&1 | head -10 || echo '(未匹配到，构建前请确认)'

echo
echo '=== 当前后端 JAR ==='
ls -l {JAR_REMOTE} 2>&1
docker exec file-sync-system md5sum /app/app.jar 2>&1 | head -2
""", title="precheck")


def step_backup(c):
    # 数据库不备份（按用户指示）：只备份代码/配置/静态产物，便于回滚
    run(c, f"""
set -e
cd {ROOT}
mkdir -p {BACKUP} {STAGE}

if [ -f {JAR_REMOTE} ]; then cp -a {JAR_REMOTE} {BACKUP}/old-jar.jar; fi
cp -a docker-compose.yaml {BACKUP}/docker-compose.yaml.old
if [ -f docker-compose.runtime.yml ]; then cp -a docker-compose.runtime.yml {BACKUP}/docker-compose.runtime.yml.old; fi
if [ -f .env ]; then cp -a .env {BACKUP}/env.old; fi

tar czf {BACKUP}/crawler-worker-go-src.tgz -C {ROOT} crawler-worker-go
tar czf {BACKUP}/frontend-index.tgz -C {SITE} .

docker image inspect file-sync-system:latest --format '{{{{.Id}}}}' > {BACKUP}/old-image-id.txt 2>/dev/null || echo none > {BACKUP}/old-image-id.txt
docker image inspect file-sync-crawler-worker:latest --format '{{{{.Id}}}}' > {BACKUP}/old-worker-image-id.txt 2>/dev/null || echo none > {BACKUP}/old-worker-image-id.txt

echo '=== 备份清单（不含数据库备份） ==='
ls -la {BACKUP}
echo "BACKUP={BACKUP}"
""", title="backup")


def step_upload(c):
    if not os.path.isfile(JAR):
        raise SystemExit(f"JAR 不存在（先 mvn package）: {JAR}")
    make_worker_tgz()
    make_front_tgz()

    run(c, f"mkdir -p {STAGE}", title="准备暂存目录")
    sftp_put(c, JAR, f"{STAGE}/app.jar", "backend jar")
    sftp_put(c, WORKER_TGZ, f"{STAGE}/worker-src.tgz", "worker src")
    sftp_put(c, FRONT_TGZ, f"{STAGE}/frontend-dist.tgz", "frontend dist")

    local = {
        "app.jar": sha256(JAR),
        "worker-src.tgz": sha256(WORKER_TGZ),
        "frontend-dist.tgz": sha256(FRONT_TGZ),
    }
    _, out = run(c, f"cd {STAGE} && sha256sum app.jar worker-src.tgz frontend-dist.tgz", title="服务器 sha256")
    remote = {}
    for line in out.splitlines():
        parts = line.split()
        if len(parts) == 2 and parts[1] in local:
            remote[parts[1]] = parts[0]
    bad = [k for k, v in local.items() if remote.get(k) != v]
    print("\nlocal :", local)
    print("remote:", remote)
    if bad:
        raise SystemExit(f"sha256 不一致，中止: {bad}")
    print("\n上传校验通过 ✓")


def step_db(c):
    run(c, f"""
set -u
echo '=== 迁移前版本 ==='
docker exec file-sync-postgres psql -U filesync -d filesync -t -A \\
  -c "select version from flyway_schema_history order by installed_rank desc limit 1;"
echo
echo '=== 说明 ==='
echo '迁移由后端启动时 Flyway 自动执行；本步骤只做前置检查，随后 backend 步骤会应用。'
echo '本地迁移文件最大版本：'
ls {ROOT}/backend/src/main/resources/db/migration/postgres/*.sql 2>/dev/null | sed 's#.*/V##; s#__.*##' | sort -n | tail -3
""", title="db（迁移前置检查）")


def step_backend(c):
    run(c, f"""
set -e
cd {ROOT}
cp -a {STAGE}/app.jar {JAR_REMOTE}
docker compose -f docker-compose.yaml -f docker-compose.runtime.yml up -d --build file-sync-backend

echo '=== 等健康 ==='
for i in $(seq 1 84); do
  s=$(docker inspect -f '{{{{.State.Health.Status}}}}' file-sync-system 2>/dev/null || echo unknown)
  echo "attempt $i: $s"
  if [ "$s" = "healthy" ]; then break; fi
  if [ "$s" = "unhealthy" ]; then break; fi
  sleep 5
done

echo '=== 容器内 JAR md5 / 本地 sha256 对照见 upload 步骤 ==='
docker exec file-sync-system md5sum /app/app.jar || true

echo '=== 启动与迁移日志 ==='
docker logs --tail 600 file-sync-system 2>&1 \\
  | grep -E 'Migrating|Successfully applied|now at version|Started FileSyncApplication| ERROR ' | tail -30 || true

echo '=== 健康接口 ==='
curl -s -m 5 -H 'Host: {HOST}' http://127.0.0.1/api/actuator/health; echo

echo '=== 新版本 Flyway 行 ==='
docker exec file-sync-postgres psql -U filesync -d filesync -t -A -F'|' \\
  -c "select version, description, success from flyway_schema_history order by installed_rank desc limit 8;"
""", title="backend", timeout=3600)


def step_worker(c):
    run(c, f"""
set -e
cd {ROOT}

cp -a crawler-worker-go/Dockerfile /tmp/worker-Dockerfile.keep
rm -rf crawler-worker-go.new && mkdir -p crawler-worker-go.new
tar xzf {STAGE}/worker-src.tgz -C crawler-worker-go.new --strip-components=1
cp -a /tmp/worker-Dockerfile.keep crawler-worker-go.new/Dockerfile

rm -rf crawler-worker-go.old
mv crawler-worker-go crawler-worker-go.old
mv crawler-worker-go.new crawler-worker-go
echo '=== 服务器版 Dockerfile 关键行（应含 GOPROXY / playwright 组装） ==='
grep -nE 'GOPROXY|playwright-core|ms-playwright-driver' crawler-worker-go/Dockerfile | head -10 || true

export CRAWLER_BUILD_HTTP_PROXY=${{CRAWLER_BUILD_HTTP_PROXY:-{BUILD_PROXY}}}
export CRAWLER_BUILD_HTTPS_PROXY=${{CRAWLER_BUILD_HTTPS_PROXY:-{BUILD_PROXY}}}
export CRAWLER_BUILD_NO_PROXY=${{CRAWLER_BUILD_NO_PROXY:-localhost}}

docker compose -f docker-compose.yaml -f docker-compose.runtime.yml up -d --build novel-crawler-worker
sleep 12

echo '=== worker 启动日志 ==='
docker logs --tail 80 novel-crawler-worker 2>&1 | tail -40

echo '=== readapi/healthz ==='
docker exec file-sync-system curl -s -m 5 http://novel-crawler-worker:8099/healthz; echo

echo '=== 队列 ==='
docker exec file-sync-redis redis-cli XINFO GROUPS crawler:tasks 2>&1 | tr '\\n' ' '; echo
""", title="worker", timeout=3600)


def step_frontend(c):
    run(c, f"""
set -e
SITE={SITE}
find "$SITE" -mindepth 1 -maxdepth 1 -exec rm -rf {{}} +
tar xzf {STAGE}/frontend-dist.tgz -C "$SITE"
chown -R 197108:197121 "$SITE" 2>/dev/null || true
chmod -R 755 "$SITE"
echo '=== 文件数 ==='
find "$SITE" -type f | wc -l
echo '=== 入口 ==='
grep -oE 'assets/index-[A-Za-z0-9_-]+\\.(js|css)' "$SITE/index.html"
""", title="frontend")


def step_verify(c):
    run(c, f"""
set -u
cd {ROOT}
H='Host: {HOST}'

echo '=== 容器 ==='
docker ps --format '{{{{.Names}}}}\t{{{{.Status}}}}'

echo
echo '=== 资源占用 ==='
docker stats --no-stream --format '{{{{.Name}}}}\t{{{{.MemUsage}}}}' 2>/dev/null | head -10

echo
echo '=== 后端日志摘要（ERROR 计数应为 0） ==='
docker logs --tail 500 file-sync-system 2>&1 | grep -cE ' ERROR ' || true
docker logs --tail 500 file-sync-system 2>&1 | grep -E 'Started FileSyncApplication|now at version' | tail -3 || true

echo
echo '=== 接口巡检（容器内直连后端 :8080，避免 Host 头导致 404） ==='
for u in \\
  /api/actuator/health \\
  '/api/crawler/tasks?page=0&size=3' \\
  /api/crawler/sites \\
  /api/crawler/site-accounts \\
  /api/reader/sources/stats \\
  /api/reader/sources/groups \\
  /api/reader/shelf \\
  '/api/novels?page=0&size=1' \\
  '/api/novels?contentType=comic&page=0&size=1' \\
  /api/reader/media/acceptance \\
  /api/reader/rss/sources \\
  /api/reader/backup/export \\
  /api/follow/subscriptions \\
  /api/follow/config \\
  /api/media/migration/preview ; do
  printf '%-42s -> ' "$u"
  docker exec file-sync-system curl -s -o /dev/null -w '%{{http_code}}\\n' "http://127.0.0.1:8080$u"
done

echo
echo '=== worker ==='
docker logs --tail 80 novel-crawler-worker 2>&1 | grep -E 'read api listening|consumer started|x11ClickURL' | tail -5 || true
docker exec file-sync-system curl -s -m 5 http://novel-crawler-worker:8099/healthz; echo

echo
echo '=== 前端 / 反代 ==='
curl -s -o /dev/null -w 'index=%{{http_code}}\\n' -H "$H" http://127.0.0.1/
for f in $(curl -s -H "$H" http://127.0.0.1/ | grep -oE 'assets/index-[A-Za-z0-9_-]+\\.(js|css)'); do
  printf '%s -> ' "$f"; curl -s -o /dev/null -w '%{{http_code}}\\n' -H "$H" "http://127.0.0.1/$f"
done
curl -s -o /dev/null -w 'webdav=%{{http_code}} (期望401)\\n' -H "$H" http://127.0.0.1/api/webdav/
curl -s -o /dev/null -w 'reader-backup-webdav=%{{http_code}} (期望200)\\n' -H "$H" http://127.0.0.1/api/reader/backup/webdav/accounts

echo
echo '=== 任务状态 ==='
docker exec file-sync-postgres psql -U filesync -d filesync -t -A -F'|' \\
  -c "select id, site_code, content_type, task_source, status, progress_percent from crawler_task order by id desc limit 10;"

echo
echo '=== silo（若启用） ==='
docker ps --filter name=file-sync-silo --format '{{{{.Names}}}} {{{{.Status}}}}' || true
""", title="verify")


def step_rollback(c):
    target = os.environ.get("DEPLOY_ROLLBACK_STAMP") or STAMP
    backup = f"{ROOT}/backups/{target}"
    only = os.environ.get("DEPLOY_ROLLBACK_ONLY", "frontend,backend,worker")
    print(f"回滚来源: {backup}\n回滚范围: {only}")
    script = f"""
set -e
BACKUP={backup}
SITE={SITE}
cd {ROOT}
[ -d "$BACKUP" ] || {{ echo "备份目录不存在: $BACKUP"; exit 1; }}
"""
    if "frontend" in only:
        script += f"""
echo '=== 回滚前端 ==='
if [ -f "$BACKUP/frontend-index.tgz" ]; then
  find "$SITE" -mindepth 1 -maxdepth 1 -exec rm -rf {{}} +
  tar xzf "$BACKUP/frontend-index.tgz" -C "$SITE"
  chown -R 197108:197121 "$SITE" 2>/dev/null || true
  grep -oE 'assets/index-[A-Za-z0-9_-]+\\.(js|css)' "$SITE/index.html"
fi
"""
    if "backend" in only:
        script += """
echo '=== 回滚后端 ==='
if [ -f "$BACKUP/old-jar.jar" ]; then
  cp -a "$BACKUP/old-jar.jar" backend/target/file-sync-system-1.0.0-SNAPSHOT.jar
  docker compose -f docker-compose.yaml -f docker-compose.runtime.yml up -d --build file-sync-backend
fi
"""
    if "worker" in only:
        script += """
echo '=== 回滚 worker ==='
if [ -f "$BACKUP/crawler-worker-go-src.tgz" ]; then
  rm -rf crawler-worker-go && tar xzf "$BACKUP/crawler-worker-go-src.tgz" -C /file-sync-system
  docker compose -f docker-compose.yaml -f docker-compose.runtime.yml up -d --build novel-crawler-worker
fi
"""
    if "compose" in only:
        script += """
echo '=== 回滚 compose / .env ==='
[ -f "$BACKUP/docker-compose.yaml.old" ] && cp -a "$BACKUP/docker-compose.yaml.old" docker-compose.yaml
[ -f "$BACKUP/docker-compose.runtime.yml.old" ] && cp -a "$BACKUP/docker-compose.runtime.yml.old" docker-compose.runtime.yml
[ -f "$BACKUP/env.old" ] && cp -a "$BACKUP/env.old" .env
"""
    script += """
echo '=== 回滚后状态 ==='
docker ps --format '{{.Names}}\t{{.Status}}'
curl -s -m 5 -o /dev/null -w 'health=%{http_code}\\n' http://127.0.0.1/api/actuator/health || true
"""
    run(c, script, title="rollback", timeout=3600)


STEPS = {
    "precheck": step_precheck,
    "backup": step_backup,
    "upload": step_upload,
    "db": step_db,
    "backend": step_backend,
    "worker": step_worker,
    "frontend": step_frontend,
    "verify": step_verify,
    "rollback": step_rollback,
}

DEFAULT_APPLY = ["db", "backend", "worker", "frontend"]


def main() -> int:
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

    args = sys.argv[1:]
    if not args:
        print(__doc__)
        return 2
    action = args[0]
    only = None
    if "--only" in args:
        idx = args.index("--only")
        if idx + 1 < len(args):
            only = [x.strip() for x in args[idx + 1].split(",") if x.strip()]
    if "--stamp" in args:
        idx = args.index("--stamp")
        if idx + 1 < len(args):
            os.environ["DEPLOY_STAMP"] = args[idx + 1]
            if action == "rollback":
                os.environ["DEPLOY_ROLLBACK_STAMP"] = args[idx + 1]
    if only:
        os.environ["DEPLOY_ROLLBACK_ONLY"] = ",".join(only)

    print(f"host={HOST} root={ROOT} stamp={STAMP}")
    print(f"backup={BACKUP}\nstage={STAGE}")

    c = connect()
    try:
        if action == "all":
            for name in ["precheck", "backup", "upload", *DEFAULT_APPLY, "verify"]:
                STEPS[name](c)
        elif action == "apply":
            for name in (only or DEFAULT_APPLY):
                if name not in STEPS:
                    raise SystemExit(f"未知步骤: {name}")
                STEPS[name](c)
        elif action in STEPS:
            STEPS[action](c)
        else:
            print(__doc__)
            return 2
    finally:
        c.close()
    print("\n完成 ✓")
    return 0


if __name__ == "__main__":
    sys.exit(main())
