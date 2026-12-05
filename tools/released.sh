#!/usr/bin/env bash
# Whether a version is released: a GitHub Release by its name that has its
# APK, jemrec-<version>.apk. A tag alone is not a release - a run that failed
# after making the tag leaves one with nothing to install - and finishing that
# release is up to release.yml.
#
#   tools/released.sh 1.15      exit 0 released, 1 not (or GitHub not reached)
#
# Not reached counts as not released, as release.yml's own check did before
# it moved here: build.yml's `version` then has R8 run again, the safe side;
# release.yml's `decide` goes on to release, and where the version's tag is
# already on a commit at that version it builds that commit again and
# uploads its APK over the published one (--clobber). A "v" before the number
# is read as release.yml reads it.
# Needs gh, with GH_TOKEN in the environment on CI.
set -o pipefail
[ $# = 1 ] && [ -n "$1" ] || { echo "usage: $0 VERSION" >&2; exit 2; }
names=$(gh release view "$1" --json assets --jq '.assets[].name' 2>/dev/null) || exit 1
grep -qxF "jemrec-${1#v}.apk" <<<"$names"
