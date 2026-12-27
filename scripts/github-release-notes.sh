#!/usr/bin/env bash
# Prints the GitHub release notes for the current version as Markdown: feat, fix and refactor
# commits since the previous release, grouped by type, newest first. Without an argument they are
# the app's notes, which leave out kasio's features and refactors. With "kasio" they are kasio's,
# from commits with the kasio scope only. CI runs it when creating a release; run it locally to
# preview. Needs the full history and tags (fetch-depth: 0).
# With GITHUB_REPOSITORY set (CI does) it also links the compare view and, through the gh CLI,
# credits the author of each commit that came from someone else's pull request.
set -euo pipefail
cd "$(dirname "$0")/.."
component=${1:-app}
source scripts/release-range.sh

# There is no earlier tag to compare kasio's first release with
if [ "$component" = kasio ] && [ -z "$prev" ]; then
	cat <<'NOTES'
First release of kasio, on Maven Central as `xyz.d1n0:kasio`.

- Scan for nearby watches with `Watch.scanner`, and connect with `Watch`.
- Read and write the watch settings: clock, home and world time zones, alarms, timer, reminders
  and watch settings.
- Demo watch (`Watch.demo()`) for apps and tests, without a watch.
- Logging through `KasioLog`, which takes any Kermit `Logger`.
- `@DelicateKasioApi` marks the APIs that can make kasio assume the wrong watch.
- Targets: Android, iOS (arm64, simulator arm64 and x64) and macOS (arm64).
NOTES
	exit 0
fi

# A fix in kasio usually fixes the app too, so only its features and refactors are left out
if [ "$component" = kasio ]; then
	subjects=$(grep -E '^\S+ [a-z]+\(kasio\)!?: ' <<<"$subjects" || true)
else
	subjects=$(grep -vE '^\S+ (feat|refactor)\(kasio\)!?: ' <<<"$subjects" || true)
fi

repo=${GITHUB_REPOSITORY:-}
owner=${repo%%/*}
credits=$([ -n "$repo" ] && command -v gh >/dev/null && echo yes || true)

# credit: appends " by @login" before the hash of lines whose commit came from a pull request
# opened by someone other than the repo owner, bots excluded
credit() {
	local line sha login
	while IFS= read -r line; do
		if [ -n "$credits" ]; then
			sha=${line##*(}
			sha=$(git rev-parse "${sha%)}")
			login=$(gh api "repos/$repo/commits/$sha/pulls" --jq '.[0].user.login // empty' || true)
			if [ -n "$login" ] && [ "${login,,}" != "${owner,,}" ] && [[ "$login" != *"[bot]" ]]; then
				line="${line% (*} by @$login (${line##* (}"
			fi
		fi
		printf '%s\n' "$line"
	done
}

# section TYPE TITLE: a heading and one bullet per commit of that type, nothing if there are none
section() {
	local lines
	lines=$(grep -E "^\S+ $1(\(.+\))?!?: " <<<"$subjects" || true)
	[ -n "$lines" ] || return 0
	printf '## %s\n\n' "$2"
	# "abc1234 feat(scope)!: thing" -> "- **scope:** Thing (abc1234)", GitHub links the hash
	sed -E \
		-e "s/^(\S+) $1(\((.+)\))?(!?): (.)(.*)$/- **\3:** \u\5\6 (\1)\4/" \
		-e 's/^- \*\*:\*\* /- /' \
		-e 's/ \((\S+)\)!$/ **(breaking)** (\1)/' \
		<<<"$lines" | credit
	printf '\n'
}

section feat Features
section fix Fixes
section refactor Refactoring

if [ -n "$prev" ] && [ -n "$repo" ]; then
	echo "**Full changelog**: https://github.com/$repo/compare/$prev...$name"
fi
