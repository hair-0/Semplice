"""Check Android resources without compiling or connecting a device."""
from collections import Counter
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
RES = MAIN / "res"
ANDROID = "{http://schemas.android.com/apk/res/android}"
PLACEHOLDER = re.compile(r"%(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([sdfxc])", re.I)


def placeholders(element):
    return Counter(PLACEHOLDER.findall("".join(element.itertext()).replace("%%", "")))


class AppResourcesTest(unittest.TestCase):
    def translations(self, directory):
        result = {}
        for file in (RES / directory).glob("*.xml"):
            for item in ET.parse(file).getroot():
                if item.tag not in {"string", "plurals"} or item.get("translatable") == "false":
                    continue
                key = (item.tag, item.attrib["name"])
                self.assertNotIn(key, result, file)
                if item.tag == "plurals":
                    other = item.find("item[@quantity='other']")
                    self.assertIsNotNone(other, key)
                    arguments = placeholders(other)
                    for variant in item:
                        self.assertEqual(arguments, placeholders(variant), (directory, key))
                else:
                    arguments = placeholders(item)
                result[key] = (file.name, arguments)
        return result

    def test_english_and_chinese_are_paired_by_file_and_format_arguments(self):
        default = self.translations("values")
        chinese = self.translations("values-zh-rCN")
        self.assertTrue(default)
        self.assertSetEqual(set(default), set(chinese))
        for key in default:
            with self.subTest(key=key):
                self.assertEqual(default[key], chinese[key])

    def test_local_data_is_excluded_from_automatic_transfers(self):
        app = ET.parse(MAIN / "AndroidManifest.xml").find("application")
        self.assertEqual("false", app.get(ANDROID + "allowBackup"))
        self.assertEqual("false", app.get(ANDROID + "fullBackupContent"))
        rules = app.attrib[ANDROID + "dataExtractionRules"]
        self.assertTrue(rules.startswith("@xml/"))
        root = ET.parse(RES / (rules[1:] + ".xml")).getroot()
        domains = {"root", "file", "database", "sharedpref"}
        excluded = domains | {"device_" + domain for domain in domains} | {"external"}
        for kind in ("cloud-backup", "device-transfer"):
            self.assertEqual(excluded, {e.get("domain") for e in root.findall(f"{kind}/exclude[@path='.']")})


if __name__ == "__main__":
    unittest.main()
