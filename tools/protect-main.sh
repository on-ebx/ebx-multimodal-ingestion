#!/usr/bin/env bash
# Protects the default branch of the repository with a GitHub ruleset: changes reach main only through a pull request
# approved by a code owner (.github/CODEOWNERS); no force push, no deletion. Repository administrators may bypass it,
# so the maintainer can still push his own release commits.
# Run once by a repository administrator:  tools/protect-main.sh [owner/repo]   (needs the GitHub CLI, signed in)
set -euo pipefail
REPO="${1:-on-ebx/ebx-multimodal-ingestion}"
NAME="Protect main"
if gh api "repos/$REPO/rulesets" --jq '.[].name' | grep -qx "$NAME"; then
	echo "The ruleset \"$NAME\" already exists on $REPO: change it in Settings > Rules > Rulesets."
	exit 0
fi
gh api -X POST "repos/$REPO/rulesets" --input - <<JSON
{
  "name": "$NAME",
  "target": "branch",
  "enforcement": "active",
  "conditions": { "ref_name": { "include": ["~DEFAULT_BRANCH"], "exclude": [] } },
  "bypass_actors": [ { "actor_id": 5, "actor_type": "RepositoryRole", "bypass_mode": "always" } ],
  "rules": [
    { "type": "deletion" },
    { "type": "non_fast_forward" },
    { "type": "pull_request", "parameters": {
        "required_approving_review_count": 1,
        "require_code_owner_review": true,
        "dismiss_stale_reviews_on_push": true,
        "require_last_push_approval": true,
        "required_review_thread_resolution": true } }
  ]
}
JSON
echo "Ruleset \"$NAME\" created on $REPO."
