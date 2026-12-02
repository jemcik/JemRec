"""The store's texts within F-Droid's limits (fastlane/metadata/android).

F-Droid cuts a longer one without a word: fdroidserver's update.py
(_set_localized_text_entry, read 2026-12-02) keeps text[:limit] of each file,
read as text, the limits its config's char_limits - name 50, summary 80,
description 4000, whatsNew 500 - so characters, not bytes; a name's and a
summary's newlines stripped first. Nothing held them here but a rule in
CLAUDE.md, with full_description.txt 5 short of its limit and 1.13.5's
changelog 492 of 500 (2026-12-02).
"""
import glob
import os
import unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
METADATA = os.path.join(ROOT, "fastlane", "metadata", "android")
# The file, F-Droid's char_limits key, its limit, and whether it is read as
# one line (its newlines stripped).
LIMITS = {
    "title.txt": ("name", 50, True),
    "short_description.txt": ("summary", 80, True),
    "full_description.txt": ("description", 4000, False),
}
WHATS_NEW = 500


def read(path):
    # As fdroidserver opens it: text, a byte it cannot decode replaced.
    with open(path, encoding="utf-8", errors="replace") as text:
        return text.read()


class StoreText(unittest.TestCase):
    def locales(self):
        found = sorted(d for d in os.listdir(METADATA) if os.path.isdir(os.path.join(METADATA, d)))
        self.assertIn("en-US", found)
        return found

    def test_each_text_within_its_limit(self):
        for locale in self.locales():
            for name, (key, limit, one_line) in LIMITS.items():
                path = os.path.join(METADATA, locale, name)
                if not os.path.exists(path):
                    continue
                text = read(path)
                length = len(text.strip("\n") if one_line else text)
                self.assertLessEqual(length, limit, f"{locale}/{name}: F-Droid's {key} is cut at {limit}")

    def test_each_changelog_within_its_limit(self):
        changelogs = glob.glob(os.path.join(METADATA, "*", "changelogs", "*.txt"))
        self.assertTrue(changelogs)
        for path in changelogs:
            self.assertLessEqual(len(read(path)), WHATS_NEW,
                                 f"{os.path.relpath(path, METADATA)}: F-Droid's whatsNew is cut at {WHATS_NEW}")


if __name__ == "__main__":
    unittest.main()
