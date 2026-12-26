#!/usr/bin/env bash
# Draws the coverage badge and commits it to the `badges` branch, which the
# README shows it from.
#
#   .github/scripts/publish-coverage-badge.sh <coverage-dir>
#
# Run by ci.yml's `badge` job on master, with the figures that
# `./gradlew :app:coverageSummary` wrote, so the badge always describes master.
# Drawn here rather than by a badge service: no coverage upload to a third party.
#
# The branch holds nothing but the badge. Its commits say [skip ci], and ci.yml
# only builds master, so publishing never starts a build or a release.
# It is pushed as a new commit on the branch, never forced.
set -euo pipefail

dir="${1:?usage: publish-coverage-badge.sh <coverage-dir>}"
percent=$(cat "$dir/percent.txt")

# shields.io's thresholds, so it reads like every other badge.
color=$(awk -v p="$percent" 'BEGIN {
    if (p >= 90) print "#4c1"; else if (p >= 80) print "#97ca00";
    else if (p >= 70) print "#a4a61d"; else if (p >= 60) print "#dfb317";
    else if (p >= 50) print "#fe7d37"; else print "#e05d44" }')

label="coverage"
value="${percent}%"
# Verdana 11px averages about 7px a character; 10px of padding a side.
label_w=$(( ${#label} * 7 + 10 ))
value_w=$(( ${#value} * 7 + 10 ))
width=$(( label_w + value_w ))

work=$(mktemp -d)
trap 'git worktree remove --force "$work" >/dev/null 2>&1 || true' EXIT

# A worktree of this checkout, so the push uses the credentials
# actions/checkout configured for it.
if git fetch -q --depth 1 origin badges 2>/dev/null; then
    git worktree add -q --detach "$work" FETCH_HEAD
else
    git worktree add -q --detach "$work"
    git -C "$work" checkout -q --orphan badges-new
    git -C "$work" rm -rfq --ignore-unmatch .
fi

cat > "$work/coverage.svg" <<SVG
<svg xmlns="http://www.w3.org/2000/svg" width="$width" height="20" role="img" aria-label="$label: $value">
  <title>$label: $value</title>
  <linearGradient id="s" x2="0" y2="100%">
    <stop offset="0" stop-color="#bbb" stop-opacity=".1"/>
    <stop offset="1" stop-opacity=".1"/>
  </linearGradient>
  <clipPath id="r"><rect width="$width" height="20" rx="3" fill="#fff"/></clipPath>
  <g clip-path="url(#r)">
    <rect width="$label_w" height="20" fill="#555"/>
    <rect x="$label_w" width="$value_w" height="20" fill="$color"/>
    <rect width="$width" height="20" fill="url(#s)"/>
  </g>
  <g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" font-size="11">
    <text x="$(( label_w / 2 ))" y="15" fill="#010101" fill-opacity=".3">$label</text>
    <text x="$(( label_w / 2 ))" y="14">$label</text>
    <text x="$(( label_w + value_w / 2 ))" y="15" fill="#010101" fill-opacity=".3">$value</text>
    <text x="$(( label_w + value_w / 2 ))" y="14">$value</text>
  </g>
</svg>
SVG

cp "$dir/summary.json" "$work/coverage.json"
cat > "$work/README.md" <<'MD'
# badges

Written by `ci.yml` on every build of master
(`.github/scripts/publish-coverage-badge.sh`). Nothing else belongs here.
MD

git -C "$work" add coverage.svg coverage.json README.md
if git -C "$work" diff --cached --quiet; then
    echo "coverage unchanged at ${value}; nothing to publish"
    exit 0
fi

git -C "$work" \
    -c user.name="github-actions[bot]" \
    -c user.email="41898283+github-actions[bot]@users.noreply.github.com" \
    commit -qm "Coverage ${value} at ${GITHUB_SHA:-$(git rev-parse HEAD)}" -m "[skip ci]"
git -C "$work" push -q origin HEAD:refs/heads/badges
echo "published coverage ${value}"
