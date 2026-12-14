import importlib.util
import pathlib
import unittest
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location("guard", pathlib.Path(__file__).with_name("verify-manifest.py"))
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)


class ManifestTests(unittest.TestCase):
    def setUp(self):
        self.raw = (pathlib.Path(__file__).resolve().parents[1] / "app/src/main/AndroidManifest.xml").read_text()

    def test_source(self):
        guard.verify(ET.fromstring(self.raw))

    def test_source_mutations(self):
        raw = self.raw
        mutations = {
            "network permission": raw.replace("<queries>", '<uses-permission android:name="android.permission.INTERNET"/><queries>'),
            "health permission": raw.replace("<queries>", '<uses-permission-sdk-23 android:name="android.permission.health.READ_STEPS"/><queries>'),
            "backup": raw.replace('android:allowBackup="false"', 'android:allowBackup="true"'),
            "cleartext": raw.replace('android:usesCleartextTraffic="false"', 'android:usesCleartextTraffic="true"'),
            "exported receiver": raw.replace("</application>", '<receiver android:name=".Unexpected" android:exported="true"/></application>'),
            "implicit provider": raw.replace("</application>", '<provider android:name=".Unexpected"/></application>'),
            "disabled launcher": raw.replace('android:exported="true"', 'android:exported="false"'),
            "private startup provider": raw.replace("</application>", '<provider android:name=".Unexpected" android:exported="false"/></application>'),
            "additional filter": raw.replace('</activity>', '<intent-filter><action android:name="android.intent.action.VIEW"/></intent-filter></activity>'),
            "launcher data": raw.replace('</intent-filter>', '<data android:scheme="https"/></intent-filter>'),
            "shared UID": raw.replace('<manifest ', '<manifest android:sharedUserId="example.shared" '),
            "instrumentation": raw.replace('<queries>', '<instrumentation android:name=".Unexpected"/><queries>'),
            "application hook": raw.replace('<application ', '<application android:name=".Unexpected" '),
            "network config": raw.replace('<application ', '<application android:networkSecurityConfig="@xml/network" '),
        }
        for name, bad in mutations.items():
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.assertNotEqual(raw, bad)
                guard.verify(ET.fromstring(bad))

    def test_reject_custom_component_factory(self):
        bad = self.raw.replace('<application ', '<application android:appComponentFactory="org.example.UnreviewedFactory" ')
        self.assertNotEqual(self.raw, bad)
        with self.assertRaisesRegex(ValueError, "unreviewed application-level hook"):
            guard.verify(ET.fromstring(bad))

    def test_packaged(self):
        raw = self.raw.replace('<manifest ', '<manifest package="org.pcc.health.capability" ').replace('<queries>', '<uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/><queries>')
        guard.verify(ET.fromstring(raw), packaged=True)
        for name, bad in {
            "wrong package": raw.replace('package="org.pcc.health.capability"', 'package="org.example.other"'),
            "missing package": raw.replace(' package="org.pcc.health.capability"', ''),
            "wrong target SDK": raw.replace('targetSdkVersion="36"', 'targetSdkVersion="35"'),
            "missing SDK": raw.replace('<uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>', ''),
        }.items():
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.assertNotEqual(raw, bad)
                guard.verify(ET.fromstring(bad), packaged=True)


if __name__ == "__main__":
    unittest.main()
