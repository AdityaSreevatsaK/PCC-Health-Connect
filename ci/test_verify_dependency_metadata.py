import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("guard", Path(__file__).with_name("verify-dependency-metadata.py"))
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)
XML = '''<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><configuration><verify-metadata>true</verify-metadata><verify-signatures>false</verify-signatures></configuration><components><component group="fixture" name="plugin" version="1"><artifact name="plugin.jar"><sha256 value="''' + "a" * 64 + '''"/></artifact></component></components></verification-metadata>'''


class MetadataTests(unittest.TestCase):
    def test_policy(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "metadata.xml"
            p.write_text(XML)
            self.assertEqual(len(guard.checked_hashes(p)), 1)
            for label, bad in {
                "trusted group": XML.replace("</configuration>", '<trusted-artifacts><trust group="fixture"/></trusted-artifacts></configuration>'),
                "metadata off": XML.replace("<verify-metadata>true", "<verify-metadata>false"),
                "alternate checksum": XML.replace("</artifact>", '<sha256 value="' + "b" * 64 + '"/></artifact>'),
                "no checksum": XML.replace("sha256", "sha1"),
                "duplicate component": XML.replace("</components>", XML[XML.index("<component group"):XML.index("</components>")] + "</components>"),
                "empty": XML[:XML.index("<component group")] + "</components></verification-metadata>",
            }.items():
                with self.subTest(label=label), self.assertRaises(ValueError):
                    p.write_text(bad)
                    guard.checked_hashes(p)
            p.write_text(XML)
            link = Path(tmp) / "link.xml"
            link.symlink_to(p)
            with self.assertRaises(ValueError):
                guard.checked_hashes(link)

    def test_seed(self):
        with tempfile.TemporaryDirectory() as tmp:
            seed = Path(tmp) / "seed.xml"
            generated = Path(tmp) / "generated.xml"
            seed.write_text(XML)
            generated.write_text(XML.replace("</component>", '<artifact name="new.jar"><sha256 value="' + "c" * 64 + '"/></artifact></component>'))
            guard.preserve_seed(seed, generated)
            generated.write_text(XML.replace("a" * 64, "b" * 64))
            with self.assertRaises(ValueError):
                guard.preserve_seed(seed, generated)


if __name__ == "__main__":
    unittest.main()
