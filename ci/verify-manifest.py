"""Fail closed on unreviewed manifest capabilities in the source or packaged H2 APK."""
import argparse
import xml.etree.ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "org.pcc.health.capability"
ACTIVITY = "org.pcc.health.MainActivity"


def verify(root, *, packaged=False):
    if root.tag != "manifest":
        raise ValueError("not an Android manifest")
    if (packaged or "package" in root.attrib) and root.get("package") != PACKAGE:
        raise ValueError("unexpected application identity")
    if any(root.get(A + field) is not None for field in ("sharedUserId", "sharedUserLabel")):
        raise ValueError("shared application identity forbidden")
    for child in root:
        if child.tag.startswith("uses-permission") or child.tag in {
            "permission", "permission-group", "permission-tree", "uses-sdk-library",
            "uses-static-library", "instrumentation",
        }:
            raise ValueError("unexpected manifest permission, library or instrumentation")
    if packaged:
        sdk = root.findall("uses-sdk")
        if len(sdk) != 1 or sdk[0].get(A + "minSdkVersion") != "28" or sdk[0].get(A + "targetSdkVersion") != "36":
            raise ValueError("unexpected packaged SDK bounds")
    apps = root.findall("application")
    if len(apps) != 1:
        raise ValueError("exactly one application required")
    app = apps[0]
    if app.get(A + "allowBackup") != "false" or app.get(A + "usesCleartextTraffic") != "false":
        raise ValueError("required application restrictions absent")
    if any(app.get(A + field) is not None for field in ("name", "backupAgent", "networkSecurityConfig", "manageSpaceActivity", "appComponentFactory")):
        raise ValueError("unreviewed application-level hook or configuration")
    # H2 needs only one launcher. Do not implicitly trust private components from dependencies:
    # a non-exported provider can still initialise on process startup. Review actual merge first.
    components = [c for c in app if c.tag in {"activity", "activity-alias", "service", "receiver", "provider"}]
    if len(components) != 1:
        raise ValueError("unexpected application component")
    activity = components[0]
    if activity.tag != "activity" or activity.get(A + "name") != ACTIVITY or activity.get(A + "exported") != "true":
        raise ValueError("exact expected launcher required")
    filters = activity.findall("intent-filter")
    expected = {("action", "android.intent.action.MAIN"), ("category", "android.intent.category.LAUNCHER")}
    if len(filters) != 1 or len(filters[0]) != 2 or {(c.tag, c.get(A + "name")) for c in filters[0]} != expected:
        raise ValueError("unexpected launcher intent filter")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest")
    parser.add_argument("--packaged", action="store_true")
    args = parser.parse_args()
    verify(ET.parse(args.manifest).getroot(), packaged=args.packaged)
    print("PASS manifest identity, SDK bounds (packaged), permissions, backup, cleartext and launcher")
