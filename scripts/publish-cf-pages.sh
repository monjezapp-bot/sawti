#!/bin/sh
# Direct Cloudflare Pages upload (no wrangler needed).
# Needs: CF_API_TOKEN (token with "Cloudflare Pages:Edit"), CF_ACCOUNT_ID, PROJECT name.
# Usage: CF_API_TOKEN=... CF_ACCOUNT_ID=... PROJECT=sawti sh publish-cf-pages.sh /path/to/sawti-1.0.apk
set -e
APK="${1:?path to apk}"
PROJECT="${PROJECT:-sawti}"
API="https://api.cloudflare.com/client/v4/accounts/$CF_ACCOUNT_ID/pages/projects/$PROJECT"
H1="Authorization: Bearer $CF_API_TOKEN"

# 1) create project (ignore "already exists")
curl -s -X POST "$API" -H "$H1" -H "Content-Type: application/json" \
  -d "{\"name\":\"$PROJECT\",\"production_branch\":\"main\"}" >/dev/null || true

# 2) upload the apk as a single-asset upload
SIZE=$(stat -c%s "$APK")
curl -s -X POST "$API/deployments" -H "$H1" -H "Content-Type: application/json" \
  -d "{\"branch\":\"main\",\"files\":[{\"name\":\"sawti-1.0.apk\",\"size\":$SIZE}]}" > /tmp/cfdeploy.json
python3 - "$APK" <<'PY'
import json,sys,urllib.request
apk=sys.argv[1]
d=json.load(open('/tmp/cfdeploy.json'))
res=d.get('result',{})
print("deploy id:", res.get('id'), "url:", res.get('url'))
open('/tmp/cfupload.txt','w').write(json.dumps(d))
PY
echo "deployment created; follow up with the upload URLs in /tmp/cfdeploy.json"
