#!/usr/bin/env python3
"""Проверка матрицы паритета (AC-142): docs/plans/tv-launcher-rewrite/parity.md.

1. Статус каждой строки — сохранена / перенесена / убрана / отложена (отложена — по решению владельца, вне L1–L5).
2. Каждый раздел `###` инвентаря docs/capabilities/10-ux-inventory-tv.md (часть + номер, «A3») упомянут в колонке
   «Источник» либо в строке «Служебные:».
3. Множество функций со статусом «убрана» в разделе «Убранные функции» совпадает со строками таблицы «Убранные функции»
   спецификации (по имени функции, дословно).
4. Если есть daemon-contract.md (T-2): каждая UDP-команда и ключ конфигурации из него встречается в parity.md.
   Без контракта — предупреждение; с --require-contract — ошибка.
"""
import argparse
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
PARITY = "docs/plans/tv-launcher-rewrite/parity.md"
CONTRACT = "docs/plans/tv-launcher-rewrite/daemon-contract.md"
INVENTORY = "docs/capabilities/10-ux-inventory-tv.md"
SPEC = "docs/specs/2026-11-30-tv-launcher-rewrite.md"
STATUSES = {"сохранена", "перенесена", "убрана", "отложена"}
REMOVED_HEADING = "Убранные функции"


def _rows(lines):
    """Строки markdown-таблицы -> списки ячеек (без заголовка и разделителя)."""
    out = []
    for l in lines:
        if not l.startswith("|") or re.match(r"^\|\s*-", l):
            continue
        out.append([c.strip() for c in l.strip().strip("|").split("|")])
    return out[1:]  # первая строка — заголовок


def sections(text, level="## "):
    """Заголовок -> строки раздела."""
    res, cur = {}, None
    for l in text.splitlines():
        if l.startswith(level):
            cur = l[len(level):].strip()
            res[cur] = []
        elif cur is not None:
            res[cur].append(l)
    return res


def inventory_sections(text):
    """Идентификаторы разделов `###` инвентаря: {'A0', 'A1', ..., 'B0', ..., 'C7'}."""
    ids, part = set(), None
    for l in text.splitlines():
        m = re.match(r"^# ЧАСТЬ ([A-Z])\.", l)
        if m:
            part = m.group(1)
            continue
        m = re.match(r"^### (\d+)\.", l)
        if m and part:
            ids.add(f"{part}{m.group(1)}")
    return ids


def spec_removed_names(spec_text):
    body = sections(spec_text).get(REMOVED_HEADING, [])
    return [r[0] for r in _rows(body)]


def check(parity_text, inventory_text, spec_text, contract_text=None, require_contract=False):
    problems, warnings = [], []
    secs = sections(parity_text)

    # 1. статусы (колонка 3 в «Функции» и «Убранные функции», колонка 2 в UDP/ключах)
    for name, col in (("Функции", 2), (REMOVED_HEADING, 2)):
        for r in _rows(secs.get(name, [])):
            if len(r) <= col or r[col] not in STATUSES:
                problems.append(f"{name}: недопустимый статус в строке «{r[0][:40]}»")
    for name in secs:
        if name.startswith("UDP-команды") or name.startswith("Ключи конфигурации"):
            for r in _rows(secs[name]):
                if len(r) < 2 or r[1] not in STATUSES:
                    problems.append(f"{name}: недопустимый статус в строке «{r[0][:40]}»")

    # 2. покрытие разделов инвентаря
    covered = set()
    for name in ("Функции", REMOVED_HEADING):
        for r in _rows(secs.get(name, [])):
            covered |= set(re.findall(r"\b[ABC]\d+\b", r[1] if len(r) > 1 else ""))
    for l in secs.get("Служебные разделы инвентаря (не функции)", []):
        if l.startswith("Служебные:"):
            covered |= set(re.findall(r"\b[ABC]\d+\b", l))
    for s in sorted(inventory_sections(inventory_text) - covered):
        problems.append(f"раздел инвентаря {s} не упомянут в parity.md")

    # 3. «убрана» == строки спецификации
    spec_names = spec_removed_names(spec_text)
    parity_removed = [r[0] for r in _rows(secs.get(REMOVED_HEADING, [])) if len(r) > 2 and r[2] == "убрана"]
    for n in sorted(set(spec_names) - set(parity_removed)):
        problems.append(f"в спецификации убрана, в parity.md нет: «{n[:50]}»")
    for n in sorted(set(parity_removed) - set(spec_names)):
        problems.append(f"в parity.md убрана, в спецификации нет: «{n[:50]}»")

    # 4. контракт демона
    if contract_text is None:
        (problems if require_contract else warnings).append(
            "daemon-contract.md отсутствует (T-2): UDP-команды и ключи конфигурации не сверены")
    else:
        udp_text = "\n".join(l for k, v in secs.items() if k.startswith("UDP-команды") for l in v)
        cfg_text = "\n".join(l for k, v in secs.items() if k.startswith("Ключи конфигурации") for l in v)
        mode = None
        for l in contract_text.splitlines():
            if l.startswith("#"):
                low = l.lower()
                mode = "udp" if "udp" in low else "cfg" if ("config" in low or "конфиг" in low) else None
                continue
            if mode == "udp":
                for cmd in re.findall(r"`([a-z][a-z0-9_]+)`", l):
                    if cmd not in udp_text:
                        problems.append(f"UDP-команда `{cmd}` из контракта не в parity.md")
            elif mode == "cfg":
                for key in re.findall(r"`([A-Za-z]+(?:\.[A-Za-z0-9_*]+)+)`", l):
                    if key not in cfg_text and key.split(".")[0] + ".*" not in cfg_text:
                        problems.append(f"ключ `{key}` из контракта не в parity.md")
    return problems, warnings


def main(argv=None, root=REPO):
    ap = argparse.ArgumentParser()
    ap.add_argument("--require-contract", action="store_true")
    args = ap.parse_args(argv)
    root = Path(root)
    contract = root / CONTRACT
    problems, warnings = check(
        (root / PARITY).read_text(encoding="utf-8"),
        (root / INVENTORY).read_text(encoding="utf-8"),
        (root / SPEC).read_text(encoding="utf-8"),
        contract.read_text(encoding="utf-8") if contract.exists() else None,
        args.require_contract,
    )
    for w in warnings:
        print("WARNING:", w, file=sys.stderr)
    for p in problems:
        print(p, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
