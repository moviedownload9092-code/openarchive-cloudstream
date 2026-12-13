#!/usr/bin/env bash
# Usage: ./push.sh https://github.com/USER/REPO.git
set -euo pipefail

REPO_URL="${1:-}"
if [ -z "$REPO_URL" ]; then
  echo "Usage: ./push.sh https://github.com/USER/REPO.git"
  exit 1
fi

SLUG="${REPO_URL#https://github.com/}"
SLUG="${SLUG%.git}"

if [ "$SLUG" = "$REPO_URL" ] || [ -z "$SLUG" ]; then
  echo "GitHub URL chahiye, jaise: https://github.com/USER/REPO.git"
  exit 1
fi

cd "$(dirname "$0")"

# repo.json ka placeholder apne repo se replace karo
python3 - "$SLUG" <<'PY'
import json, sys
slug = sys.argv[1]
path = "repo.json"
data = json.load(open(path))
data["pluginLists"] = [
    u.replace("yourname/your-repo", slug) for u in data.get("pluginLists", [])
]
with open(path, "w") as f:
    json.dump(data, f, indent=2, ensure_ascii=False)
    f.write("\n")
PY

git add repo.json
if ! git diff --cached --quiet; then
  git commit -m "Set repo URL"
fi

# purana origin hatao, naya lagao
git remote remove origin 2>/dev/null || true
git remote add origin "$REPO_URL"

git branch -M main
git push -u origin main

echo
echo "Push ho gaya. Ab GitHub Actions check karo:"
echo "  ${REPO_URL%.git}/actions"
