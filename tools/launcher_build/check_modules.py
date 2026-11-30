#!/usr/bin/env python3
"""Границы модулей launcher-next/ (AC-103).

1. По выводу `./gradlew <module>:dependencies --configuration release{Compile,Runtime}Classpath`:
   - `:design`, `:daemon`, `:player-api` не зависят от `:app` и `:player`;
   - `:player` не зависит от `:app` и `:design`, и в нём нет Compose;
   - `:app` видит `:design`, `:daemon`, `:player-api` на compile classpath, а `:player` — только в runtime.
2. Литералы демона `127.0.0.1`, `:8080`, `8086`, `8087`, `8092` не встречаются в launcher-next/ вне `daemon/src/main`.
"""
import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
NEXT = REPO / "launcher-next"

COMPILE = "releaseCompileClasspath"
RUNTIME = "releaseRuntimeClasspath"
MODULES = [":app", ":design", ":daemon", ":player-api", ":player"]
LIBRARIES = [":design", ":daemon", ":player-api"]

_PROJECT_HEADER = re.compile(r"^Project '(:[\w-]+)'")
_CONFIG_HEADER = re.compile(r"^(\w+) - ")
_PROJECT_DEP = re.compile(r"project '?(:[\w-]+)'?")
_MODULE_DEP = re.compile(r"[+\\]--- ([\w.\-]+:[\w.\-]+)")
_COMPOSE = re.compile(r"^(androidx\.compose|org\.jetbrains\.compose)[.:]")

LITERALS = re.compile(r"127\.0\.0\.1|:8080|8086|8087|8092")
_SKIP_DIRS = {"build", ".gradle", ".kotlin", ".idea", ".git"}
_TEXT_SUFFIXES = {".kt", ".kts", ".java", ".xml", ".pro", ".toml", ".properties", ".md", ".txt", ".json", ".yml", ".yaml", ".py", ".ps1", ".sh"}


def parse_dependencies(text):
    """Вывод `dependencies` -> {(проект, конфигурация): {"projects": set, "modules": set}}."""
    result = {}
    project = config = None
    for line in text.splitlines():
        m = _PROJECT_HEADER.match(line)
        if m:
            project, config = m.group(1), None
            continue
        m = _CONFIG_HEADER.match(line)
        if m and project:
            config = m.group(1)
            result[(project, config)] = {"projects": set(), "modules": set()}
            continue
        if not (project and config):
            continue
        entry = result[(project, config)]
        m = _PROJECT_DEP.search(line)
        if m and "--- project" in line:
            entry["projects"].add(m.group(1))
            continue
        m = _MODULE_DEP.search(line)
        if m:
            entry["modules"].add(m.group(1))
    return result


def check_graph(deps):
    """Нарушения границ модулей по разобранному выводу; пустой список — всё в порядке."""
    problems = []

    def get(project, config):
        entry = deps.get((project, config))
        if entry is None:
            problems.append(f"нет данных {project} {config}")
        return entry

    for module in LIBRARIES:
        for config in (COMPILE, RUNTIME):
            e = get(module, config)
            if e:
                for bad in (":app", ":player"):
                    if bad in e["projects"]:
                        problems.append(f"{module} ({config}) зависит от {bad}")

    for config in (COMPILE, RUNTIME):
        e = get(":player", config)
        if not e:
            continue
        for bad in (":app", ":design"):
            if bad in e["projects"]:
                problems.append(f":player ({config}) зависит от {bad}")
        for coord in sorted(e["modules"]):
            if _COMPOSE.match(coord + ":"):
                problems.append(f":player ({config}) тянет Compose: {coord}")

    app_compile = get(":app", COMPILE)
    if app_compile:
        if ":player" in app_compile["projects"]:
            problems.append(":player виден на compile classpath :app (нужен runtimeOnly)")
        for need in (":design", ":daemon", ":player-api"):
            if need not in app_compile["projects"]:
                problems.append(f":app (compile) не зависит от {need}")
    app_runtime = get(":app", RUNTIME)
    if app_runtime and ":player" not in app_runtime["projects"]:
        problems.append(":player отсутствует в runtime classpath :app")
    return problems


def run_gradle():
    # Каждая пара «задача + --configuration» даёт отдельный раздел вывода; Gradle не запускает одну задачу дважды,
    # поэтому раздел на (модуль, конфигурация) собираем отдельными вызовами.
    chunks = []
    for module in MODULES:
        for config in (COMPILE, RUNTIME):
            proc = subprocess.run(
                [str(NEXT / "gradlew"), "-q", "--console=plain", f"{module}:dependencies", "--configuration", config],
                cwd=NEXT, capture_output=True, text=True,
            )
            if proc.returncode != 0:
                raise RuntimeError(f"gradlew {module}:dependencies {config} завершился с {proc.returncode}:\n{proc.stderr[-2000:]}")
            chunks.append(proc.stdout)
    return "\n".join(chunks)


def scan_literals(root):
    """Совпадения литералов демона вне daemon/src/main: список «путь:строка: текст»."""
    base = Path(root) / "launcher-next"
    allowed = base / "daemon" / "src" / "main"
    problems = []
    for dirpath, dirnames, filenames in os.walk(base):
        dirnames[:] = [d for d in dirnames if d not in _SKIP_DIRS]
        current = Path(dirpath)
        if current == allowed or allowed in current.parents:
            dirnames[:] = []
            continue
        for name in filenames:
            path = current / name
            if path.suffix not in _TEXT_SUFFIXES:
                continue
            try:
                lines = path.read_text(encoding="utf-8").splitlines()
            except (UnicodeDecodeError, OSError):
                continue
            for n, line in enumerate(lines, 1):
                if LITERALS.search(line):
                    problems.append(f"{path.relative_to(root)}:{n}: {line.strip()[:120]}")
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--deps-file", help="готовый вывод gradle dependencies (вместо запуска Gradle)")
    parser.add_argument("--literals-only", action="store_true", help="только grep литералов (без Gradle)")
    parser.add_argument("--graph-only", action="store_true", help="только граф зависимостей")
    args = parser.parse_args(argv)

    problems = []
    if not args.literals_only:
        text = Path(args.deps_file).read_text(encoding="utf-8") if args.deps_file else run_gradle()
        problems += check_graph(parse_dependencies(text))
    if not args.graph_only:
        problems += [f"литерал демона вне daemon/src/main: {p}" for p in scan_literals(REPO)]
    for p in problems:
        print(p, file=sys.stderr)
    if problems:
        return 1
    print("check_modules: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
