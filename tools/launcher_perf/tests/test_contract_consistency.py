"""Согласованность docs/plans/tv-launcher-rewrite/daemon-contract.md (T-2, AC-101) с кодом и документами.

Только чтение файлов репозитория: без сети, устройств и сборки.
Запуск из корня репозитория: python3 -m unittest tools.launcher_perf.tests.test_contract_consistency -v
"""
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
CONTRACT = REPO / "docs/plans/tv-launcher-rewrite/daemon-contract.md"
PARITY = REPO / "docs/plans/tv-launcher-rewrite/parity.md"
LEGACY_ROUTES = REPO / "docs/api/legacy-routes.md"
LAUNCHER_SRC = REPO / "launcher/app/src/main/java/com/openstation/launcher"
SERVICE = LAUNCHER_SRC / "StationAudioService.kt"

REQUIRED_COMPONENTS = [
    ".MainActivity", ".YandexMusicActivity", ".MarketActivity", ".RemoteSetupActivity", ".StationAudioService",
]
# Команда, которую лаунчер не принимает, а отправляет (порт 8087); в handleUdpJson её нет.
OUTGOING_UDP = {"music_active"}

# `L/` — сокращение каталога исходников лаунчера (см. начало контракта).
REF_RE = re.compile(
    r"(?<![\w/.])((?:L|daemon|scripts|launcher|firmware|rom|installer|docs|tools)/[\w./-]+?\.(?:kt|cpp|hpp|xml|ps1|sh|md|json|py)):(\d+)(?:-(\d+))?"
)
HTTP_ROW_RE = re.compile(r"^\|\s*(GET|POST|PUT|DELETE|ANY)\s*\|\s*`([^`]+)`")


def read(path):
    return Path(path).read_text(encoding="utf-8")


def resolve_ref(name):
    if name.startswith("L/"):
        return LAUNCHER_SRC / name[2:]
    return REPO / name


def contract_sections(text):
    """Как у tools/launcher_build/check_parity.py: режим задаёт ближайший заголовок (udp / config / иной)."""
    mode, udp, cfg, http_rows = None, [], [], []
    in_http = False
    for line in text.splitlines():
        if line.startswith("#"):
            low = line.lower()
            mode = "udp" if "udp" in low else "cfg" if ("config" in low or "конфиг" in low) else None
            in_http = line.startswith("## HTTP-пути")
            continue
        if mode == "udp":
            udp += re.findall(r"`([a-z][a-z0-9_]+)`", line)
        elif mode == "cfg":
            cfg += re.findall(r"`([A-Za-z]+(?:\.[A-Za-z0-9_*]+)+)`", line)
        if in_http:
            m = HTTP_ROW_RE.match(line)
            if m:
                http_rows.append((m.group(1), m.group(2)))
    return udp, cfg, http_rows


def legacy_routes():
    exact, prefix = set(), []
    for line in read(LEGACY_ROUTES).splitlines():
        c = [x.strip() for x in line.strip().strip("|").split("|")]
        if len(c) >= 3 and c[0] in ("GET", "POST", "PUT", "DELETE", "ANY"):
            path = c[1].strip("`")
            if c[2] == "prefix":
                prefix.append((c[0], path))
            else:
                exact.add((c[0], path))
    return exact, prefix


def launcher_sources():
    return "\n".join(read(p) for p in sorted(LAUNCHER_SRC.rglob("*.kt")))


class ContractConsistencyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.text = read(CONTRACT)
        cls.udp, cls.cfg, cls.http = contract_sections(cls.text)

    def test_http_paths_present_in_legacy_routes(self):
        exact, prefix = legacy_routes()
        api_rows = [(m, p) for m, p in self.http if p.startswith("/api/")]
        self.assertGreater(len(api_rows), 30, "таблица HTTP-путей пуста или не разобрана")
        missing = []
        for method, path in api_rows:
            ok = (method, path) in exact or any(
                path.startswith(pp) and pm in (method, "ANY") for pm, pp in prefix
            ) or (method == "ANY" and any(p == path for _, p in exact))
            if not ok:
                missing.append((method, path))
        self.assertEqual([], missing, "пути контракта отсутствуют в docs/api/legacy-routes.md")

    def test_udp_commands_in_service_and_parity(self):
        self.assertGreater(len(set(self.udp)), 25, "раздел UDP не разобран")
        service, parity = read(SERVICE), read(PARITY)
        not_in_service = [c for c in sorted(set(self.udp)) if f'"{c}"' not in service]
        not_in_parity = [c for c in sorted(set(self.udp)) if c not in parity]
        self.assertEqual([], not_in_service, "UDP-команды контракта нет в StationAudioService.kt")
        self.assertEqual([], not_in_parity, "UDP-команды контракта нет в parity.md")

    def test_udp_covers_all_handled_commands(self):
        service = read(SERVICE)
        start = service.index("private fun handleUdpJson")
        end = service.index("private fun applyDiscoverableNow")
        handled = set(re.findall(r'^ {16}"([a-z_]+)"\s*->', service[start:end], re.M))
        self.assertGreater(len(handled), 25)
        self.assertEqual(
            [], sorted(handled - set(self.udp)), "ветки handleUdpJson, которых нет в контракте"
        )
        self.assertEqual(
            [], sorted(set(self.udp) - handled - OUTGOING_UDP), "команды контракта без ветки в handleUdpJson"
        )

    def test_file_line_references_exist(self):
        refs = REF_RE.findall(self.text)
        self.assertGreater(len(refs), 200, "ссылки file:line не найдены")
        lengths, bad = {}, []
        for name, a, b in refs:
            path = resolve_ref(name)
            if not path.is_file():
                bad.append(f"{name}: файла нет")
                continue
            n = lengths.setdefault(path, len(read(path).splitlines()))
            for num in (a, b):
                if num and not 1 <= int(num) <= n:
                    bad.append(f"{name}:{num} за пределами файла ({n} строк)")
        self.assertEqual([], sorted(set(bad)))

    def test_config_keys_found_in_launcher_sources(self):
        keys = sorted(set(self.cfg))
        self.assertGreater(len(keys), 15, "раздел config не разобран")
        src = launcher_sources()
        missing = []
        for key in keys:
            if "*" in key:
                continue
            section, _, name = key.partition(".")
            if f'"{section}"' not in src or f'"{name}"' not in src:
                missing.append(key)
        self.assertEqual([], missing, "ключи контракта не найдены в исходниках лаунчера")

    def test_required_components_mentioned(self):
        missing = [c for c in REQUIRED_COMPONENTS if c not in self.text]
        self.assertEqual([], missing)

    def test_shared_preferences_files_exist_in_sources(self):
        names = re.findall(r"^### (\w+)", self.text, re.M)
        names = [n for n in names if n.startswith(("openstation_", "ym_mod"))]
        self.assertGreaterEqual(len(names), 8)
        src = launcher_sources()
        missing = [n for n in names if f'"{n}"' not in src]
        self.assertEqual([], missing)


if __name__ == "__main__":
    unittest.main()
