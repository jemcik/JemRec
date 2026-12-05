"""Take one folder's results out of CodeQL's SARIF before it is uploaded.

WHY. libadb/, the embedded ADB client, is built from upstream's sources since
1.14 (libadb/PATCHES.md), so CodeQL's traced build compiles it and reads it;
as JitPack's AAR, a library and not a compile, it was never read. What is
there is upstream's code, kept as at its tag but for JemRec's marked patch,
and it holds what the security queries are written to catch on purpose: a
trust manager that accepts any certificate (SslUtils: ADB's TLS takes trust
from the pairing; libadb/lint.xml) and RSA without padding (AndroidPubkey:
ADB's signature, padded by hand; libadb/PATCHES.md). The folder's other
results go unread with them. So CodeQL's results stay what they were before
1.14: the app's and the recorder's code. JemRec's patch in libadb/ is held by
its tests (OpenTest, VerbatimTest) instead.

How: a configuration's paths-ignore does not narrow an analysis where code is
built - "you must specify appropriate build steps in the workflow" (GitHub
Docs, "Customizing your advanced setup for code scanning", read 2026-12-05);
and the build must compile libadb, as the app needs it. The analyze action's
upload: failure-only is there "for users post-processing the SARIF file
before uploading it" (codeql-action's analyze/action.yml, v4 as pinned in
codeql.yml), and advanced-security/filter-sarif's README runs the same three
steps: analyze to a folder, filter, upload-sarif. This filters by whole
folders, in the standard library, and says what it took out.

Usage: python3 tools/sarif_without.py SARIF_DIR FOLDER...

Every *.sarif in SARIF_DIR is rewritten without the results whose first
location is a file in one of the FOLDERs (a path from the repository's root,
as CodeQL writes it). A result it cannot place is kept: shown, not hidden.
A line per file says how many went, by rule. No SARIF file at all fails.
"""
import collections
import glob
import json
import os
import sys


def location_of(result):
    """The repository path of a result's first location, or None."""
    try:
        uri = result["locations"][0]["physicalLocation"]["artifactLocation"]["uri"]
    except (KeyError, IndexError, TypeError):
        return None
    return uri[2:] if isinstance(uri, str) and uri.startswith("./") else uri


def folders_of(names):
    """FOLDER arguments as path prefixes: 'libadb' and 'libadb/' alike, never
    'libadb-other/'."""
    return tuple(name.strip("/") + "/" for name in names)


def without(sarif, folders):
    """[sarif] with the results in [folders] taken out; and a Counter of
    those, by rule."""
    gone = collections.Counter()
    for run in sarif.get("runs", []):
        kept = []
        for result in run.get("results", []):
            uri = location_of(result)
            if isinstance(uri, str) and uri.startswith(folders):
                gone[result.get("ruleId", "(no rule)")] += 1
            else:
                kept.append(result)
        if "results" in run:
            run["results"] = kept
    return sarif, gone


def main(argv):
    if len(argv) < 3:
        print(next(p for p in __doc__.split("\n\n") if p.startswith("Usage:")), file=sys.stderr)
        return 2
    folders = folders_of(argv[2:])
    files = sorted(glob.glob(os.path.join(argv[1], "*.sarif")))
    if not files:
        print(f"sarif_without: no .sarif in {argv[1]}", file=sys.stderr)
        return 1
    for path in files:
        with open(path, encoding="utf-8") as f:
            sarif = json.load(f)
        sarif, gone = without(sarif, folders)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(sarif, f)
        said = ", ".join(f"{rule} {n}" for rule, n in sorted(gone.items())) or "none"
        print(f"sarif_without: {os.path.basename(path)}: {sum(gone.values())} result(s) in "
              f"{' '.join(folders)} taken out ({said})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
