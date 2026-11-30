#!/usr/bin/env python3
"""Манифест launcher-next/ (AC-143).

Объединённый манифест release (`:app:processReleaseManifest`):
- экспортированы ровно `MainActivity`, `.YandexMusicActivity`, `.RemoteSetupActivity` (алиасы) и `VoiceAssistActivity`
  (AC-141 после решения владельца об отложенном маркете: алиасов два, не три);
- `BootReceiver` не экспортирован, а его исходник читает `intent.action`;
- «экспортирован» считается с учётом умолчания: компонент без атрибута `android:exported` с `intent-filter` экспортирован.
Объединённый манифест debug: `CatalogActivity` (T-10), если есть, — `exported=false`; в release её нет.
"""
import argparse
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
NEXT = REPO / "launcher-next"
ANDROID = "{http://schemas.android.com/apk/res/android}"
COMPONENT_TAGS = ("activity", "activity-alias", "service", "receiver", "provider")
EXPECTED_EXPORTED = {
    "com.openstation.launcher.MainActivity",
    "com.openstation.launcher.YandexMusicActivity",
    "com.openstation.launcher.RemoteSetupActivity",
    "com.openstation.launcher.app.VoiceAssistActivity",
}
BOOT_RECEIVER = "com.openstation.launcher.app.BootReceiver"
NETWORK_CONFIG = NEXT / "daemon/src/main/res/xml/network_security_config.xml"
CLEARTEXT_HOSTS = {"127.0.0.1", "localhost"}
BOOT_RECEIVER_SOURCE = NEXT / "app/src/main/java/com/openstation/launcher/app/BootReceiver.kt"


def manifest_path(variant):
    cap = variant.capitalize()
    return NEXT / f"app/build/intermediates/merged_manifests/{variant}/process{cap}Manifest/AndroidManifest.xml"


def components(xml_text, package="com.openstation.launcher"):
    """Список (тег, полное имя, экспортирован) всех компонентов манифеста."""
    app = ET.fromstring(xml_text).find("application")
    out = []
    if app is None:
        return out
    for tag in COMPONENT_TAGS:
        for el in app.findall(tag):
            name = el.get(ANDROID + "name", "")
            if name.startswith("."):
                name = package + name
            elif "." not in name:
                name = f"{package}.{name}"
            explicit = el.get(ANDROID + "exported")
            exported = explicit == "true" if explicit is not None else el.find("intent-filter") is not None
            out.append((tag, name, exported))
    return out


def check_release(xml_text, boot_source=None):
    problems = []
    comps = components(xml_text)
    exported = {n for _, n, e in comps if e}
    for extra in sorted(exported - EXPECTED_EXPORTED):
        problems.append(f"release: экспортирован лишний компонент {extra}")
    for missing in sorted(EXPECTED_EXPORTED - exported):
        problems.append(f"release: не экспортирован ожидаемый компонент {missing}")
    boot = [e for _, n, e in comps if n == BOOT_RECEIVER]
    if not boot:
        problems.append(f"release: нет {BOOT_RECEIVER}")
    elif boot[0]:
        problems.append("release: BootReceiver экспортирован")
    if any(n.endswith(".CatalogActivity") for _, n, _ in comps):
        problems.append("release: CatalogActivity не должна попадать в release")
    if boot_source is not None and "intent.action" not in boot_source:
        problems.append("BootReceiver не проверяет intent.action")
    return problems


def check_debug(xml_text):
    return [f"debug: {n} должна быть exported=false" for _, n, e in components(xml_text) if n.endswith(".CatalogActivity") and e]


def check_app_attributes(xml_text):
    """`networkSecurityConfig` задан, `allowBackup=false` (AC-143)."""
    app = ET.fromstring(xml_text).find("application")
    problems = []
    if app is None or not app.get(ANDROID + "networkSecurityConfig"):
        problems.append("release: у application нет android:networkSecurityConfig")
    if app is None or app.get(ANDROID + "allowBackup") != "false":
        problems.append("release: android:allowBackup должен быть false")
    return problems


def check_network_config(xml_text):
    """Открытый HTTP — только `127.0.0.1` и `localhost`; база — HTTPS."""
    root = ET.fromstring(xml_text)
    problems = []
    base = root.find("base-config")
    if base is None or base.get("cleartextTrafficPermitted") != "false":
        problems.append("network_security_config: base-config должен иметь cleartextTrafficPermitted=false")
    allowed = set()
    for dc in root.findall(".//domain-config"):
        if dc.get("cleartextTrafficPermitted") == "true":
            for d in dc.findall("domain"):
                if d.get("includeSubdomains") == "true":
                    problems.append(f"network_security_config: includeSubdomains=true для {d.text}")
                allowed.add((d.text or "").strip())
    if root.find("debug-overrides") is not None or root.find("trust-anchors") is not None:
        problems.append("network_security_config: debug-overrides/trust-anchors не допускаются")
    if allowed != CLEARTEXT_HOSTS:
        problems.append(f"network_security_config: cleartext разрешён для {sorted(allowed)}, ожидается {sorted(CLEARTEXT_HOSTS)}")
    return problems


def run_gradle():
    proc = subprocess.run(
        [str(NEXT / "gradlew"), "-q", "--console=plain", ":app:processReleaseManifest", ":app:processDebugManifest"],
        cwd=NEXT, capture_output=True, text=True,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"gradlew processReleaseManifest завершился с {proc.returncode}:\n{proc.stderr[-2000:]}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--no-gradle", action="store_true", help="не собирать манифесты (взять готовые из build/)")
    args = parser.parse_args(argv)
    if not args.no_gradle:
        run_gradle()
    problems = []
    for variant in ("release", "debug"):
        path = manifest_path(variant)
        if not path.is_file():
            problems.append(f"нет объединённого манифеста {path.relative_to(REPO)}")
            continue
        text = path.read_text(encoding="utf-8")
        if variant == "release":
            source = BOOT_RECEIVER_SOURCE.read_text(encoding="utf-8") if BOOT_RECEIVER_SOURCE.is_file() else ""
            problems += check_release(text, source) + check_app_attributes(text)
        else:
            problems += check_debug(text)
    if NETWORK_CONFIG.is_file():
        problems += check_network_config(NETWORK_CONFIG.read_text(encoding="utf-8"))
    else:
        problems.append(f"нет {NETWORK_CONFIG.relative_to(REPO)}")
    for p in problems:
        print(p, file=sys.stderr)
    if problems:
        return 1
    print("check_manifest: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
