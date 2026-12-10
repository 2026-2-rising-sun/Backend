"""검사에 실제로 사용하는 커밋의 변경 내역으로 CI 작업을 선택한다."""
import argparse
from dataclasses import dataclass
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "scripts"))
from check_docs import DESIGN_HTML_SOURCES

SERVICES = ("member-service", "catalog-service", "commercecore-service", "payment-service", "live-service",
            "notification-service")
SPEC = importlib.util.spec_from_file_location(
    "api_structure", Path(__file__).resolve().parents[1] / "api/check_structure.py")
API = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(API)
MIGRATION_SERVICES = SERVICES
POSTGRES_SERVICES = {"catalog-service", "commercecore-service", "payment-service", "live-service"}
# Nori 분석기가 있는 ES 로 검색 색인과 검색을 확인한다.
ELASTICSEARCH_SERVICES = {"catalog-service"}
LIVE_PREFIX = "services/live-service/"
PUBSUB_CALLERS = {"ChatWriteService.java", "BroadcastEndNotifier.java", "BroadcastService.java"}


@dataclass
class Change:
    path: str
    before: bytes | None
    after: bytes | None
    before_mode: bytes | None = None
    after_mode: bytes | None = None

    def __post_init__(self):
        # 모드 없이 전달한 파일 내용은 일반 파일로 취급한다.
        if self.before_mode is None and self.before is not None:
            self.before_mode = b"100644"
        if self.after_mode is None and self.after is not None:
            self.after_mode = b"100644"

    @property
    def same_mode(self):
        return self.before_mode == self.after_mode

    @property
    def involves_symlink(self):
        return b"120000" in (self.before_mode, self.after_mode)


def java_tokens(source):
    # Java는 주석을 인식하기 전에 유니코드 이스케이프를 처리하지만 Tree-sitter는 그렇지 않다.
    if re.search(rb"\\u+[0-9a-fA-F]{4}", source):
        raise ValueError("Unicode escapes require a build")
    tree = API.Parser(API.JAVA).parse(source)
    if tree.root_node.has_error:
        raise ValueError("Unparseable Java requires a build")
    tokens = []

    def walk(node):
        if node.type in {"line_comment", "block_comment"}:
            return
        if node.type in {"string_literal", "character_literal"} or not node.children:
            tokens.append((node.type, node.text))
        else:
            for child in node.children:
                walk(child)

    walk(tree.root_node)
    return tokens


def comments_only(change):
    if change.before is None or change.after is None or not change.same_mode or change.involves_symlink:
        return False
    try:
        return java_tokens(change.before) == java_tokens(change.after)
    except ValueError:
        return False


def routes_changed(change):
    if change.involves_symlink:
        return True
    try:
        def routes(source):
            # 주석 변경으로 줄 번호가 이동할 수 있으므로 같은 API 동작의 선언 개수를 비교한다.
            found = API.controller_routes((source or b"").decode("utf-8"), change.path)
            return {operation: len(locations) for operation, locations in found.items()}
        return routes(change.before) != routes(change.after)
    except (ValueError, UnicodeError):
        return True


def document(path):
    # 실행 시 사용하는 리소스는 확장자나 이름만으로 문서로 분류하지 않는다.
    if "/src/" in path or path.startswith("contracts/api/"):
        return False
    # 실행하지 않는 계획·인계 조각의 이동은 업무 코드·계약 변경이 아니다.
    if path.startswith(('docs/worklog/plans/', 'docs/exec-plans/')) and Path(path).suffix.lower() in {'.yaml', '.yml', '.patch'}:
        return True
    name = Path(path).name
    return (name == "AGENTS.md" or re.fullmatch(r"readme(?:\.(md|mdx|rst|adoc|txt))?", name, re.I)
            or Path(path).suffix.lower() in {".md", ".mdx", ".rst", ".adoc"}
            or (path.startswith("docs/") and Path(path).suffix.lower() in {".txt", ".html", ".css", ".svg", ".png", ".jpg", ".webp"}))


def documentation_ignore_only(change):
    """문서 제외 규칙·주석만 달라진 경우에 한해 전체 빌드를 생략한다."""
    if change.before is None or change.after is None or not change.same_mode or change.involves_symlink:
        return False
    allowed = {"docs/**/*.md", "services/*/docs/**/*.md", "contracts/api/README.md",
               "contracts/docs/*.md"}

    def other_rules(source):
        return [line for line in source.decode("utf-8").splitlines()
                if line.strip() and not line.startswith("#") and line not in allowed]

    try:
        return other_rules(change.before) == other_rules(change.after)
    except UnicodeError:
        return False


def tags(source):
    """실제 @Tag 애너테이션을 읽는다. 주석이나 문자열에 나온 태그는 제외한다."""
    if source is None:
        return set()
    tree = API.Parser(API.JAVA).parse(source)
    result = set()
    pending = [tree.root_node]
    while pending:
        node = pending.pop()
        if node.type == "annotation" and API.name(node) == "Tag":
            arguments = node.child_by_field_name("arguments")
            for argument in arguments.named_children:
                if argument.type == "element_value_pair":
                    argument = argument.child_by_field_name("value")
                if argument.type == "string_literal":
                    result.add(json.loads(argument.text.decode()))
        pending.extend(node.named_children)
    return result


def redis_config(source):
    result = []
    for document in API.yaml.load_all(source or b"", Loader=API.UniqueLoader):
        if not isinstance(document, dict):
            continue
        spring = document.get("spring", {})
        redis = spring.get("data", {}).get("redis")
        cache = spring.get("cache")
        if not isinstance(cache, dict) or not (
            cache.get("type") == "redis" or (cache.get("type") is None and "redis" in cache)
        ):
            cache = None
        stream = document.get("live", {}).get("stream")
        if redis is not None or cache is not None or stream is not None:
            result.append((spring.get("config"), redis, cache, stream))
    return result


def redis_changed(change):
    path = change.path
    if path.endswith(".java"):
        if comments_only(change):
            return False
        found_tags = tags(change.before) | tags(change.after)
        if "redis" in found_tags:
            return True
        if path.startswith(LIVE_PREFIX) and (
            "/stream/" in path or Path(path).name in PUBSUB_CALLERS
        ):
            return True
        # 캐시 애너테이션만으로 실제 사용하는 CacheManager를 판별할 수 없다.
        identifiers = set()
        for source in (change.before, change.after):
            if source:
                try:
                    identifiers.update(text.decode() for kind, text in java_tokens(source)
                                       if kind in {"identifier", "type_identifier"})
                except (ValueError, UnicodeError):
                    if b"Redis" in source:
                        return True
        return bool(identifiers & {"RedisCacheManager", "RedisCacheConfiguration", "StreamRelay",
                                   "RedisMessageListenerContainer", "ChannelTopic", "RedisTemplate",
                                   "StringRedisTemplate", "RedisConnectionFactory"})
    if path.endswith((".yml", ".yaml")) and "/src/" in path:
        try:
            return redis_config(change.before) != redis_config(change.after)
        except (API.yaml.YAMLError, ValueError, TypeError, AttributeError):
            return path.startswith(LIVE_PREFIX)
    if path.endswith(".gradle.kts"):
        def redis_lines(source):
            return [line.strip() for line in (source or b"").splitlines()
                    if b"redis" in line.lower()]
        if redis_lines(change.before) != redis_lines(change.after):
            return True
    return False


def document_checks(change):
    path = Path(change.path)
    selection_tools = {".github/workflows/ci.yml", ".github/scripts/ci/classify_changes.py",
                       "scripts/verify.py", "scripts/check.sh", "scripts/check_docs.py"}
    if change.path in selection_tools:
        return True, True, True

    # 템플릿과 Python 의존성을 공유하고 API 생성기가 설계 렌더러의 slug를 사용한다.
    shared_renderer = change.path in {"scripts/doc_html.py", "scripts/render_design_docs.py",
                                      ".github/scripts/api/requirements.txt"}
    # 심볼릭 링크의 대상이 바뀌면 참조 파일과 HTML 탐색 경로의 유효성도 바뀔 수 있다.
    target_changed = change.before_mode is None or change.after_mode is None or change.involves_symlink
    design_tree = change.path.startswith(("docs/design-docs/", "docs/adr/", "docs/worklog/"))
    api_output = change.path.startswith("docs/design-docs/services/") and path.name in {"api.md", "api.html"}
    api_navigation = change.path == "docs/README.html" or (
        change.path.startswith("docs/design-docs/services/") and path.name == "overview.html")
    links = bool(document(change.path) or path.suffix.lower() in {".md", ".html"} or change.after_mode is None
                 or change.involves_symlink or change.path in {".gitignore", "scripts/check-docs.sh"})
    api = (shared_renderer or api_output or change.path.startswith("contracts/api/")
           or change.path in {"scripts/render_api_docs.py", "scripts/render-api-docs.sh"}
           or (api_navigation and target_changed))
    design = (shared_renderer or (path.suffix in {".md", ".html"}
                                  and path.with_suffix(".md").as_posix() in DESIGN_HTML_SOURCES)
              or (design_tree and path.suffix == ".html" and target_changed))
    return links, api, design


def classify(changes, full_reason=None):
    builds, formats, reasons = set(), set(), []
    full, api = bool(full_reason), bool(full_reason)
    tools = {"workflow": bool(full_reason), "classifier": bool(full_reason),
             "api_tests": bool(full_reason),
             "local_auth": bool(full_reason), "harness": bool(full_reason)}
    docs_links = api_docs = design_docs = bool(full_reason)
    migrations = set(MIGRATION_SERVICES) if full_reason else set()
    redis = {"live-service"} if full_reason else set()
    if full_reason:
        reasons.append({"path": "*", "action": "full", "reason": full_reason})
    for change in changes:
        path = change.path
        links, api_output, design_output = document_checks(change)
        docs_links |= links
        api_docs |= api_output
        design_docs |= design_output
        if path in {".github/workflows/ci.yml", ".github/scripts/ci/classify_changes.py"}:
            tools["harness"] = True
        module = "common-module" if path.startswith("common-module/") else next(
            ("services:" + service for service in SERVICES
             if path.startswith("services/" + service + "/")), None)
        if document(path):
            action = "documentation"
        elif path == ".gitignore" and documentation_ignore_only(change):
            tools["harness"] = tools["classifier"] = True
            action = "documentation-ignore"
        elif path.startswith(".github/workflows/"):
            tools["workflow"] = tools["classifier"] = True
            action = "workflow"
        elif path.startswith(".github/scripts/ci/"):
            tools["classifier"] = True
            action = "classifier"
        elif path.startswith(".github/scripts/api/"):
            api = tools["api_tests"] = tools["classifier"] = True
            action = "api-tool"
        elif path.startswith(".github/scripts/"):
            tools["classifier"] = True
            action = "ci-tool"
        elif path.startswith("harness/") or (path.startswith("scripts/") and "/" not in path.removeprefix("scripts/")):
            tools["harness"] = tools["classifier"] = True
            action = "harness-tool"
        elif path.startswith("scripts/local/"):
            tools["local_auth"] = True
            action = "local-tool"
        elif path.startswith("contracts/api/"):
            api = True
            action = "api-spec"
        elif path == ".github/labeler.yml" or path.startswith(".github/ISSUE_TEMPLATE/"):
            tools["workflow"] = True
            action = "workflow"
        elif module:
            if path.endswith(".java") and comments_only(change):
                formats.add(module)
                action = "format-only"
            else:
                if module == "common-module":
                    full = api = True
                else:
                    builds.add(module)
                    if "/src/main/java/" in path and path.endswith(".java"):
                        api |= routes_changed(change)
                action = "full" if module == "common-module" else "service-build"
                service = module.removeprefix("services:")
                source_tags = (tags(change.before) | tags(change.after)) if path.endswith(".java") else set()
                if any(folder in path for folder in ("/src/main/resources/db/migration/",
                                                       "/src/main/resources/db/payment-migration/")) or "migration" in source_tags:
                    migrations.update(MIGRATION_SERVICES if module == "common-module" else [service])
                if redis_changed(change):
                    redis.update(["live-service"] if module == "common-module" else [service])
        elif (path in {"build.gradle.kts", "settings.gradle.kts", "gradle.properties",
                       "gradlew", "gradlew.bat", ".editorconfig", ".dockerignore"}
              or path.startswith(("gradle/", "build-logic/"))):
            full = api = True
            action = "full"
        else:
            full = api = True
            action = "full-fallback"
        reasons.append({"path": path, "action": action})
    tasks = ["build"] if full else (
        [":" + module + ":build" for module in sorted(builds)]
        + [":" + module + ":spotlessCheck" for module in sorted(formats - builds)])
    postgres = POSTGRES_SERVICES if full else {m.removeprefix("services:") for m in builds} & POSTGRES_SERVICES
    database_services = set(migrations) | postgres
    # Core 통합 fixture는 Payment를 독립 DataSource/HTTP 서버로 기동한다.
    if "commercecore-service" in database_services:
        database_services.add("payment-service")
    postgres_tasks = [":services:" + service + ":postgresTest" for service in sorted(postgres)]
    redis_tasks = [":services:" + service + ":redisTest" for service in sorted(redis)]
    elasticsearch = ELASTICSEARCH_SERVICES if full else {m.removeprefix("services:") for m in builds} & ELASTICSEARCH_SERVICES
    elasticsearch_tasks = [":services:" + service + ":elasticsearchTest" for service in sorted(elasticsearch)]
    # 표본은 이벤트를 발행하는 서비스의 테스트만 만든다. Catalog 는 행동 기록(catalog.behavior.v1) 표본을 만든다.
    event_samples = full or bool(builds & {"services:catalog-service", "services:commercecore-service", "services:payment-service", "services:live-service"})
    return {"gradle_tasks": tasks, "run_tests": full or bool(builds), "api": api,
            "events": event_samples or tools["api_tests"], "event_samples": event_samples,
            "migration_services": sorted(migrations),
            "migration_tasks": [":services:" + service + ":migrationTest" for service in sorted(migrations)],
            "redis_tasks": redis_tasks, "elasticsearch_tasks": elasticsearch_tasks, "postgres_tasks": postgres_tasks, "postgres_services": sorted(postgres), "database_services": sorted(database_services),
            "docs_links": docs_links, "api_docs": api_docs, "design_docs": design_docs,
            **tools, "reasons": reasons}


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], stderr=subprocess.PIPE)


def diff_changes(root, base, head):
    def entries(revision):
        result = {}
        for entry in git(root, "ls-tree", "-r", "-z", revision).split(b"\0"):
            if entry:
                metadata, name = entry.split(b"\t", 1)
                mode, kind, oid = metadata.split()
                result[name] = (mode, kind, oid)
        return result
    def read_entry(entry):
        if entry is None:
            return None, None
        mode, kind, oid = entry
        content = git(root, "cat-file", "blob", oid.decode()) if kind == b"blob" else None
        return mode, content

    old, new = entries(base), entries(head)
    changes = []
    # 이름 변경 감지를 끄면 이동을 삭제와 추가로 처리하므로 양쪽 서비스를 모두 검사한다.
    paths = git(root, "diff", "--no-renames", "--name-only", "-z", base, head, "--")
    for name in filter(None, paths.split(b"\0")):
        before_mode, before = read_entry(old.get(name))
        after_mode, after = read_entry(new.get(name))
        changes.append(Change(os.fsdecode(name), before, after, before_mode, after_mode))
    return changes


def event_plan(root, event_name, payload):
    if event_name == "workflow_dispatch":
        return classify([], "Manual full verification")
    try:
        head = git(root, "rev-parse", "HEAD").decode().strip()
        if event_name == "pull_request":
            base = payload["pull_request"]["base"]["sha"]
            if not re.fullmatch(r"[0-9a-f]{40}", base):
                raise ValueError("Invalid PR base")
            base = git(root, "merge-base", base, head).decode().strip()
        elif event_name == "push":
            base = payload["before"]
            if payload["after"] != head:
                raise ValueError("Checkout differs from push after")
        else:
            raise ValueError("Unknown event")
        if not re.fullmatch(r"[0-9a-f]{40}", base) or base == "0" * 40:
            raise ValueError("No comparison base")
        return classify(diff_changes(root, base, head))
    except (KeyError, ValueError, subprocess.CalledProcessError) as error:
        return classify([], "Comparison unavailable: " + str(error))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--event", default=os.getenv("GITHUB_EVENT_NAME"))
    parser.add_argument("--event-path", type=Path,
                        default=os.getenv("GITHUB_EVENT_PATH"))
    parser.add_argument("--output", type=Path, default=Path("build/ci/selection.json"))
    args = parser.parse_args()
    payload = json.loads(args.event_path.read_text()) if args.event_path else {}
    plan = event_plan(args.root, args.event, payload)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(plan, ensure_ascii=False, indent=2) + "\n")
    if os.getenv("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as stream:
            for key, value in plan.items():
                if key != "reasons":
                    stream.write(key + "=" + json.dumps(value) + "\n")
    summary = "### 선택한 CI 작업\n\n```json\n" + json.dumps(
        plan, ensure_ascii=False, indent=2) + "\n```\n"
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as stream:
            stream.write(summary)
    print(summary)


if __name__ == "__main__":
    main()
