#!/bin/sh
# Creates the public repo and pushes. Needs GH_TOKEN (repo scope).
set -e
GH_TOKEN="${GH_TOKEN:?set GH_TOKEN}"
REPO="${REPO:-sawti}"
OWNER="${OWNER:-monjezapp-bot}"
cd "$(dirname "$0")/.."
if ! git remote get-url origin >/dev/null 2>&1; then
  curl -s -X POST https://api.github.com/user/repos -H "Authorization: token $GH_TOKEN" \
    -H "Content-Type: application/json" \
    -d "{\"name\":\"$REPO\",\"private\":false,\"description\":\"Sawti - offline Arabic voice control for Android (Vosk + AccessibilityService)\"}" > /tmp/ghrepo.json
  git remote add origin "https://x-access-token:$GH_TOKEN@github.com/$OWNER/$REPO.git"
fi
git push -u origin HEAD:main
echo "pushed: https://github.com/$OWNER/$REPO"
