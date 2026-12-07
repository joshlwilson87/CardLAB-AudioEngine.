"""Fail closed on unexpected privileges in the packaged status-only manifest."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

A = "{http://schemas.android.com/apk/res/android}"
SERVICE = "com.sanshiro.sealEx.companion.CompanionStatusService"

def check(path, expected_package):
    root = ET.parse(path).getroot()
    package = root.attrib["package"]
    assert package == expected_package, package
    app = root.find("application")
    assert app is not None
    assert app.get(A+"name") == "android.app.Application"
    if expected_package == "com.cardlab.audioengine":
        assert app.get(A+"debuggable") != "true"
    assert app.get(A+"allowBackup") == "false"
    assert app.get(A+"usesCleartextTraffic") == "false"
    permission = package + ".permission.IMPORT_AUDIO"
    declared = root.findall("permission")
    assert any(p.get(A+"name") == permission and p.get(A+"protectionLevel") in ("signature", "0x2", "2") for p in declared)
    forbidden = {
        "ACCESS_NETWORK_STATE", "FOREGROUND_SERVICE",
        "FOREGROUND_SERVICE_SPECIAL_USE", "POST_NOTIFICATIONS",
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
        "MANAGE_EXTERNAL_STORAGE", "REQUEST_INSTALL_PACKAGES",
        "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
    }
    requested = {p.get(A+"name", "") for p in root if p.tag.startswith("uses-permission")}
    assert "android.permission.INTERNET" in requested, requested
    assert not requested.intersection({"android.permission."+p for p in forbidden}), requested
    exported = []
    for component in app:
        if component.tag not in ("activity", "activity-alias", "service", "receiver", "provider"):
            continue
        name = component.get(A+"name", "")
        assert name not in ("androidx.startup.InitializationProvider", "androidx.profileinstaller.ProfileInstallReceiver", "androidx.compose.ui.tooling.PreviewActivity"), name
        if component.get(A+"enabled") == "false":
            continue
        assert not any(c.get(A+"name") == "android.intent.category.LAUNCHER" for c in component.findall("intent-filter/category")), name
        is_exported = component.get(A+"exported")
        if is_exported == "true" or (is_exported is None and component.findall("intent-filter")):
            exported.append((component.tag, name))
            assert component.get(A+"permission") == permission, name
    assert exported == [("service", SERVICE)], exported
    print(f"Restricted audio packaged manifest passed: {path}")

if __name__ == "__main__":
    expected = sys.argv[1]
    assert expected in ("com.cardlab.audioengine.debug", "com.cardlab.audioengine")
    paths = [Path(p) for p in sys.argv[2:]]
    assert paths, "No packaged manifests found"
    for path in paths:
        check(path, expected)
