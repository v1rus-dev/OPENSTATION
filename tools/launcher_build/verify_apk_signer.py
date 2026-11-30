#!/usr/bin/env python3
"""Проверка подписанта APK лаунчера после сборки (AC-102, AC-141).

next:   отказ при `CN=Android Debug`, ключе CI (`CN=OpenStation CI`), нет файла отпечатка (P1)
        или SHA-256 сертификата != сохранённому в launcher-next/signing/release-cert.sha256.
legacy: только печать подписанта и предупреждение о debug-ключе, без отказа.

Запуск: verify_apk_signer.py --mode next|legacy --apk <apk> [--apksigner <path>] [--cert-file <path>]
"""
import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

DEBUG_DN = "CN=Android Debug"
# Ключ, который CI создаёт сам в задаче (keytool -dname "CN=OpenStation CI ..."), и ключи вида «временный».
CI_DN = "CN=OpenStation CI"
DEFAULT_CERT_FILE = Path(__file__).resolve().parents[2] / "launcher-next" / "signing" / "release-cert.sha256"

_DN_RE = re.compile(r"Signer #1 certificate DN:\s*(.+)")
_SHA_RE = re.compile(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F:]+)")


def parse_certs(text):
    """Разбор вывода `apksigner verify --print-certs` -> (dn, sha256 в нижнем регистре без двоеточий)."""
    dn = _DN_RE.search(text)
    sha = _SHA_RE.search(text)
    if not dn or not sha:
        raise ValueError("в выводе apksigner нет подписанта (Signer #1 certificate DN / SHA-256)")
    return dn.group(1).strip(), sha.group(1).replace(":", "").lower()


def read_expected(cert_file):
    """Отпечаток из файла; None, если файла нет. Пустой файл — ошибка."""
    p = Path(cert_file)
    if not p.is_file():
        return None
    value = p.read_text(encoding="utf-8").split()
    if not value:
        raise ValueError(f"{p} пуст")
    return value[0].replace(":", "").lower()


def check(mode, dn, sha, expected):
    """Возвращает (ok, сообщения). expected=None — файла отпечатка нет."""
    msgs = [f"Подписант: {dn}", f"SHA-256: {sha}"]
    if mode == "legacy":
        if DEBUG_DN in dn:
            msgs.append("ПРЕДУПРЕЖДЕНИЕ: legacy подписан debug-ключом (без отказа).")
        return True, msgs
    if DEBUG_DN in dn:
        msgs.append("ОТКАЗ: APK подписан debug-ключом.")
        return False, msgs
    if CI_DN in dn:
        msgs.append("ОТКАЗ: APK подписан ключом CI; прошивку собирают release-ключом форка.")
        return False, msgs
    if expected is None:
        msgs.append(
            "ОТКАЗ: нет launcher-next/signing/release-cert.sha256 — отпечаток сертификата форка "
            "ещё не зафиксирован (P1: ключ создаёт владелец, см. launcher-next/signing/README.md)."
        )
        return False, msgs
    if sha != expected:
        msgs.append(f"ОТКАЗ: отпечаток {sha} не совпал с сохранённым {expected}.")
        return False, msgs
    msgs.append("Отпечаток совпал с launcher-next/signing/release-cert.sha256.")
    return True, msgs


def find_apksigner():
    root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if root:
        cands = sorted(Path(root, "build-tools").glob("*/apksigner"), reverse=True)
        if cands:
            return str(cands[0])
    return "apksigner"


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--mode", choices=["next", "legacy"], required=True)
    ap.add_argument("--apk", required=True)
    ap.add_argument("--apksigner", default=None)
    ap.add_argument("--cert-file", default=str(DEFAULT_CERT_FILE))
    args = ap.parse_args(argv)
    try:
        proc = subprocess.run(
            [args.apksigner or find_apksigner(), "verify", "--print-certs", args.apk],
            capture_output=True, text=True,
        )
    except FileNotFoundError:
        print("ОШИБКА: apksigner не найден (задайте ANDROID_HOME или --apksigner)", file=sys.stderr)
        return 1
    if proc.returncode != 0:
        print(f"apksigner verify завершился с кодом {proc.returncode}:\n{proc.stdout}{proc.stderr}", file=sys.stderr)
        return 1
    try:
        dn, sha = parse_certs(proc.stdout)
        expected = read_expected(args.cert_file)
    except ValueError as e:
        print(f"ОШИБКА: {e}", file=sys.stderr)
        return 1
    ok, msgs = check(args.mode, dn, sha, expected)
    print("\n".join(msgs), file=sys.stdout if ok else sys.stderr)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
