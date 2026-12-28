"""Take three kinds of result out of CodeQL's SARIF before it is uploaded:
those in a folder of upstream's code, those about variables only the Kotlin
compiler made, and those of two queries in the code they cannot judge.

WHY THE FOLDER. libadb/, the embedded ADB client, is built from upstream's
sources since 1.14 (libadb/PATCHES.md), so CodeQL's traced build compiles it
and reads it; as JitPack's AAR, a library and not a compile, it was never
read. What is there is upstream's code, kept as at its tag but for JemRec's
marked patch, and it holds what the security queries are written to catch on
purpose: a trust manager that accepts any certificate (SslUtils: ADB's TLS
takes trust from the pairing; libadb/lint.xml) and RSA without padding
(AndroidPubkey: ADB's signature, padded by hand; libadb/PATCHES.md). The
folder's other results go unread with them. So CodeQL's results stay what
they were before 1.14: the app's and the recorder's code. JemRec's patch in
libadb/ is held by its tests (OpenTest, VerbatimTest) instead.

WHY THE COMPILER'S VARIABLES. For a data object's equals(), the Kotlin
compiler makes a variable of its own, tmp0_other_with_cast, which nothing
reads, and CodeQL's java/local-variable-is-never-read reports it, with no
line, which GitHub shows as line 1. All 13 alerts that query raised here were
that variable (39 to 153, 2026-10-25 to 2026-12-05), the 12 before 153
dismissed by hand, and a new one came whenever a data object was added or
moved. GitHub has the report, and fixing it "isn't a current product
priority" (github/codeql#22987, 2026-11-03). The query stays on for the
variables the source declares: in the app's Kotlin it is the only check of
one never read - Kotlin 2.4.21 warned on neither of two planted, its extended
checkers on too, and lint 32.5.3 has no such check (its checks read) - while
Error Prone's UnusedVariable fails the recorder's Java on one (both planted,
2026-12-05).

WHY TWO QUERIES IN PART OF THE CODE (OUT_OF_PLACE). Until 2026-12-28 such
alerts were dismissed by hand, for the same reason again whenever a line
changed.
java/whitespace-contradicts-precedence, in Kotlin: it takes the spaces round
an operator to be the columns between its operands less the length of Java's
operator (WhitespaceContradictsPrecedence.ql, github/codeql main, read
2026-12-28). Kotlin writes `and` where Java writes `&`, so the two letters
more pass for spaces, brackets or none; and in `start + (n + 1) * A.B` the
columns are off too. All 25 of its results on main were such lines, evenly
spaced and grouped as meant (f7329dc, 2026-12-28), and so were the 39
dismissed. What goes with them: a Kotlin line that is in fact spaced against
its grouping, `a+b * c`, which may mean its author took the grouping for
another, and which nothing else here reports. In the recorder's Java the
columns are Java's, and the query stays on.
java/useless-null-check, in the recorder: NullAway fails errorProne, a gate of
CI's, on a @Nullable used unchecked, and does not see what CodeQL does - that a
decision is given only when there is one to use. All three of its results
on main were checks NullAway asks for, and so were all six of its alerts
(111 to 172); without them errorProne fails (two tried, 2026-11-13). NullAway
reads the recorder's own package, not scrcpy's files beside it, and so does
this. What goes with them: a check no tool asks for, which may be of the wrong
variable. In the app, where no NullAway runs, the query stays on.

How: a configuration's paths-ignore does not narrow an analysis where code is
built - "you must specify appropriate build steps in the workflow" (GitHub
Docs, "Customizing your advanced setup for code scanning", read 2026-12-05);
and the build must compile libadb, as the app needs it. A query filter is
whole queries, no narrower. The analyze action's upload: failure-only is
there "for users post-processing the SARIF file before uploading it"
(codeql-action's analyze/action.yml, v4 as pinned in codeql.yml), and
advanced-security/filter-sarif's README runs the same three steps: analyze
to a folder, filter, upload-sarif. This filters by whole folders, by the
compiler's own name and by a query with its files, in the standard library,
and says what it took out.

Usage: python3 tools/sarif_without.py SARIF_DIR FOLDER...

Every *.sarif in SARIF_DIR is rewritten without the results whose first
location is a file in one of the FOLDERs (a path from the repository's root,
as CodeQL writes it), without java/local-variable-is-never-read's results
that name only the compiler's variables, and without the two queries' results
in the code they cannot judge. A result it cannot place, or that names any
other variable, is kept: shown, not hidden. Three lines per file say how many
went, by rule. No SARIF file at all fails.
"""
import collections
import glob
import json
import os
import re
import sys

# CodeQL's message for each variable never read, "Variable '<its type> <its
# name>' is never read." (UnreadLocal.ql, CodeQL 2.27.6), when the variable is
# the one the Kotlin compiler makes for a data object's equals(). One result a
# variable in CodeQL's own SARIF; GitHub's copy of it joins those at one place
# with new lines.
UNREAD = "java/local-variable-is-never-read"
COMPILER_MADE = re.compile(r"Variable '\S+ tmp\d+_other_with_cast' is never read\.")

# The queries that cannot judge part of the code, and which files those are:
# see WHY TWO QUERIES above.
OUT_OF_PLACE = {
    "java/whitespace-contradicts-precedence": lambda uri: uri.endswith(".kt"),
    "java/useless-null-check": lambda uri: uri.startswith("shellserver/src/com/jemcik/jemrec/shell/"),
}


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


def compiler_made(result):
    """Whether [result] is the unread-variable query's about the Kotlin
    compiler's own variables and nothing else: a line of its message that
    names any other variable keeps it."""
    if result.get("ruleId") != UNREAD:
        return False
    message = result.get("message")
    text = message.get("text") if isinstance(message, dict) else None
    return isinstance(text, str) and all(COMPILER_MADE.fullmatch(line) for line in text.split("\n"))


def out_of_place(result):
    """Whether [result] is from a query that cannot judge the file it is in."""
    uri = location_of(result)
    judged_wrong = OUT_OF_PLACE.get(result.get("ruleId"))
    return isinstance(uri, str) and judged_wrong is not None and judged_wrong(uri)


def taken_out(sarif, goes):
    """Rewrites [sarif] without the results [goes] says go; a Counter of
    those, by rule."""
    gone = collections.Counter()
    for run in sarif.get("runs", []):
        kept = []
        # SARIF's null results, a tool that did not run, stay as they are.
        if run.get("results") is None:
            continue
        for result in run["results"]:
            if goes(result):
                gone[result.get("ruleId", "(no rule)")] += 1
            else:
                kept.append(result)
        run["results"] = kept
    return gone


def without(sarif, folders):
    """[sarif] with the results in [folders] taken out; and a Counter of
    those, by rule."""
    def in_folders(result):
        uri = location_of(result)
        return isinstance(uri, str) and uri.startswith(folders)
    return sarif, taken_out(sarif, in_folders)


def without_compiler_made(sarif):
    """[sarif] with the results about the Kotlin compiler's own variables
    taken out (compiler_made); and a Counter of those, by rule."""
    return sarif, taken_out(sarif, compiler_made)


def without_out_of_place(sarif):
    """[sarif] with the results of the queries that cannot judge the file
    taken out (out_of_place); and a Counter of those, by rule."""
    return sarif, taken_out(sarif, out_of_place)


def said(gone):
    return ", ".join(f"{rule} {n}" for rule, n in sorted(gone.items())) or "none"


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
        sarif, made = without_compiler_made(sarif)
        sarif, wrong = without_out_of_place(sarif)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(sarif, f)
        name = os.path.basename(path)
        print(f"sarif_without: {name}: {sum(gone.values())} result(s) in "
              f"{' '.join(folders)} taken out ({said(gone)})")
        print(f"sarif_without: {name}: {sum(made.values())} result(s) about the Kotlin "
              f"compiler's own variables taken out ({said(made)})")
        print(f"sarif_without: {name}: {sum(wrong.values())} result(s) of queries that "
              f"cannot judge the file taken out ({said(wrong)})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
