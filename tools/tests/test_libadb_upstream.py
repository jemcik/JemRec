"""tools/libadb_upstream.py: what counts as upstream having moved.

The listings are cut from `git ls-remote --heads --tags` output for
libadb-android (2026-12-05: 3 of its 10 tags), with a change made in each
test.
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import libadb_upstream as up  # noqa: E402

TAG_COMMIT = "c849886ebc6d48e7b46d967e78a6bb65c90c3b74"
LISTED = f"""{TAG_COMMIT}\trefs/heads/master
d5576de687cad652085b961922fd92a353533200\trefs/tags/1.0.0
7f97d4ebbf97e16afe186c37dbdeaf889bb4d13b\trefs/tags/3.1.0
{TAG_COMMIT}\trefs/tags/3.1.1
"""


class Recorded(unittest.TestCase):
    def test_the_repositorys_own_record_reads(self):
        with open(up.RECORD, encoding="utf-8") as f:
            tag, looked, looked_tag = up.recorded(f.read())
        self.assertEqual(tag, "3.1.1")
        self.assertRegex(looked, "^[0-9a-f]{40}$")
        self.assertIsNotNone(up.version(looked_tag))

    def test_a_record_without_a_looked_at_line_is_refused(self):
        head = f"# libadb-android, tag 3.1.1 (commit {TAG_COMMIT}): the SHA-256\n"
        master = f"# Upstream's master looked at: {TAG_COMMIT} (2026-12-05), the tag itself.\n"
        newest = "# Upstream's newest tag looked at: 3.1.1 (2026-12-05)\n"
        for text in (head + master, head + newest):
            with self.assertRaises(ValueError):
                up.recorded(text)


class News(unittest.TestCase):
    def test_nothing_past_the_record_says_nothing(self):
        self.assertEqual(up.news(LISTED, "3.1.1", TAG_COMMIT, "3.1.1"), [])

    def test_a_newer_tag_is_said(self):
        said = up.news(LISTED + "aaaa\trefs/tags/3.2.0\naaaa\trefs/tags/3.2.0^{}\n", "3.1.1", TAG_COMMIT, "3.1.1")
        self.assertEqual(said, ["upstream has tag 3.2.0, past 3.1.1 vendored and 3.1.1 looked at"])

    def test_a_tag_it_cannot_order_is_said(self):
        said = up.news(LISTED + "aaaa\trefs/tags/3.2.0-beta1\n", "3.1.1", TAG_COMMIT, "3.1.1")
        self.assertEqual(said, ["upstream has a tag this cannot order: 3.2.0-beta1"])

    def test_a_merge_upstream_moves_master_and_is_said(self):
        moved = LISTED.replace(f"{TAG_COMMIT}\trefs/heads/master", "b" * 40 + "\trefs/heads/master")
        self.assertEqual(up.news(moved, "3.1.1", TAG_COMMIT, "3.1.1"),
                         [f"upstream's master is at {'b' * 40}, past {TAG_COMMIT} looked at"])

    def test_master_looked_at_and_taken_nothing_from_says_nothing(self):
        moved = LISTED.replace(f"{TAG_COMMIT}\trefs/heads/master", "b" * 40 + "\trefs/heads/master")
        self.assertEqual(up.news(moved, "3.1.1", "b" * 40, "3.1.1"), [])

    def test_a_newer_tag_looked_at_and_taken_nothing_from_says_nothing(self):
        listed = LISTED + "aaaa\trefs/tags/3.2.0\n"
        self.assertEqual(up.news(listed, "3.1.1", TAG_COMMIT, "3.2.0"), [])
        self.assertEqual(up.news(listed + "cccc\trefs/tags/3.3.0\n", "3.1.1", TAG_COMMIT, "3.2.0"),
                         ["upstream has tag 3.3.0, past 3.1.1 vendored and 3.2.0 looked at"])

    def test_a_tag_it_cannot_order_looked_at_says_nothing(self):
        listed = LISTED + "aaaa\trefs/tags/3.2.0-beta1\n"
        self.assertEqual(up.news(listed, "3.1.1", TAG_COMMIT, "3.2.0-beta1"), [])

    def test_no_master_is_said(self):
        said = up.news(LISTED.replace("refs/heads/master", "refs/heads/main"), "3.1.1", TAG_COMMIT, "3.1.1")
        self.assertEqual(said, ["upstream has no master branch any more"])


if __name__ == "__main__":
    unittest.main()
