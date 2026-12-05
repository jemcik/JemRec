"""Whether libadb's upstream has moved past the copy in libadb/.

WHY. libadb/ is upstream's source, built here since 1.14 with JemRec's patch
(libadb/PATCHES.md), so Dependabot, which proposes every other library's
updates, never sees a new libadb - nor a fix merged upstream, such as the
pull requests PATCHES.md weighs. AOSP does the same for its own vendored code:
each project under external/ records its upstream in a METADATA file, and its
external_updater tool looks for newer versions (its README,
android.googlesource.com/platform/tools/external_updater, read 2026-12-05).
Here the record is libadb/UPSTREAM.sha256's header: the tag vendored, its
commit, the newest tag looked at and the last commit of upstream's master
looked at. A weekly workflow (.github/workflows/libadb-upstream.yml) runs
this, and its failure reaches the maintainer by GitHub's mail.

Usage: python3 tools/libadb_upstream.py

Fails, saying what is new, when upstream has a tag past both the vendored one
and the newest looked at, a tag it cannot order, or a master past the one
looked at. Then: rebase onto the new tag (libadb/PATCHES.md, "Rebasing onto a
new tag"), or, having looked and taken nothing, move the "looked at" lines to
that tag and master's commit. Standard library and git only.
"""
import os
import re
import subprocess
import sys

UPSTREAM = "https://github.com/MuntashirAkon/libadb-android"
RECORD = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "libadb", "UPSTREAM.sha256")

TAG_LINE = re.compile(r"^# libadb-android, tag (\S+) \(commit ([0-9a-f]{40})\)")
LOOKED_LINE = re.compile(r"^# Upstream's master looked at: ([0-9a-f]{40}) \((\d{4}-\d{2}-\d{2})\)")
LOOKED_TAG_LINE = re.compile(r"^# Upstream's newest tag looked at: (\S+) \((\d{4}-\d{2}-\d{2})\)")


def recorded(text):
    """(tag vendored, master looked at, newest tag looked at) from
    UPSTREAM.sha256's header."""
    tag = looked = looked_tag = None
    for line in text.splitlines():
        if m := TAG_LINE.match(line):
            tag = m.group(1)
        elif m := LOOKED_LINE.match(line):
            looked = m.group(1)
        elif m := LOOKED_TAG_LINE.match(line):
            looked_tag = m.group(1)
    if tag is None or looked is None or looked_tag is None:
        raise ValueError("UPSTREAM.sha256 names no tag, no master looked at, or no tag looked at")
    return tag, looked, looked_tag


def version(tag):
    """A tag as numbers to order by, or None for one that is not X.Y.Z."""
    m = re.fullmatch(r"v?(\d+)\.(\d+)\.(\d+)", tag)
    return tuple(int(n) for n in m.groups()) if m else None


def news(ls_remote, tag, looked, looked_tag):
    """What `git ls-remote --heads --tags` printed that is past the record:
    a line for each, none when nothing is. A tag is past it when it is past
    both the tag vendored and the newest looked at."""
    master = None
    tags = []
    for line in ls_remote.splitlines():
        sha, _, ref = line.partition("\t")
        if ref == "refs/heads/master":
            master = sha
        elif ref.startswith("refs/tags/") and not ref.endswith("^{}"):
            tags.append(ref[len("refs/tags/"):])
    said = []
    if master is None:
        said.append("upstream has no master branch any more")
    elif master != looked:
        said.append(f"upstream's master is at {master}, past {looked} looked at")
    known = [v for v in (version(tag), version(looked_tag)) if v is not None]
    for name in tags:
        theirs = version(name)
        if theirs is None:
            if name not in (tag, looked_tag):
                said.append(f"upstream has a tag this cannot order: {name}")
        elif known and theirs > max(known):
            said.append(f"upstream has tag {name}, past {tag} vendored and {looked_tag} looked at")
    return said


def main():
    with open(RECORD, encoding="utf-8") as f:
        tag, looked, looked_tag = recorded(f.read())
    listed = subprocess.run(["git", "ls-remote", "--heads", "--tags", UPSTREAM],
                            capture_output=True, text=True, timeout=60, check=True).stdout
    said = news(listed, tag, looked, looked_tag)
    for line in said:
        print(f"libadb_upstream: {line}")
    if said:
        print("libadb_upstream: libadb/PATCHES.md says what to do")
        return 1
    print(f"libadb_upstream: nothing past tag {max(tag, looked_tag, key=lambda t: version(t) or ())}"
          f" and master {looked[:7]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
