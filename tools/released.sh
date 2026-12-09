#!/usr/bin/env bash
# Whether a version is released: a GitHub Release, published, under its tag
# - 1.16 or v1.16 - that has its APK, jemrec-<version>.apk. A tag alone is not a release - a run that failed
# after making the tag leaves one with nothing to install - and finishing that
# release is up to release.yml.
#
#   tools/released.sh 1.15      exit 0 released, 1 not, 3 could not tell
#
# "Not" only on GitHub's own answer: no release by that tag (HTTP 404), or
# one without the APK. Anything else - GitHub not reached, a bad token, a
# rate limit, GitHub's own error - is 3, with what gh said on stderr, and
# each caller decides: build.yml's `version` has R8 run again, the safe
# side; release.yml's `decide` fails, as reading it as "not released" there
# released the version again over the published APK. Until 1.16.1 both
# were 1. gh exits 1 for a failed request, whatever the failure (4 when not
# signed in, 2 when cancelled: cli.github.com/manual/gh_help_exit-codes), so
# what it says tells them apart, measured with gh 2.106.1 on 2026-12-07:
# "gh: Not Found (HTTP 404)" for no such release, "gh: Bad credentials
# (HTTP 401)" for a bad token, and a connection error with no HTTP status
# for GitHub not reached.
# Both spellings of the version are asked for, 1.16 and v1.16: a release
# made under either is the version released (release.yml accepts both tag
# styles), and asking for one alone let a hand tag spelled the other way
# build it again beside the first (1.16.1's review). Released if either has
# the APK; not, if both are GitHub's "no"; could not tell otherwise.
# A draft is not a release: GitHub's by-tag answer leaves drafts out (REST
# "Get a release by tag name": published releases only), and nobody can
# install from one. release.yml's publish step looks for drafts itself.
# Needs gh, with GH_TOKEN in the environment on CI, in a checkout of the
# repository ({owner}/{repo} is gh's, from the checkout's remote).
set -o pipefail
[ $# = 1 ] && [ -n "${1#v}" ] || { echo "usage: $0 VERSION" >&2; exit 2; }
said=$(mktemp) || exit 3
trap 'rm -f "$said"' EXIT
unknown=
for tag in "${1#v}" "v${1#v}"; do
  if names=$(gh api "repos/{owner}/{repo}/releases/tags/$tag" --jq '.assets[].name' 2>"$said"); then
    grep -qxF "jemrec-${1#v}.apk" <<<"$names" && exit 0
  elif ! grep -qF "(HTTP 404)" "$said"; then
    echo "released.sh: could not tell whether $tag is released - gh said: $(head -c 300 "$said")" >&2
    unknown=1
  fi
done
[ -z "$unknown" ] || exit 3
exit 1
