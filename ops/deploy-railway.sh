#!/usr/bin/env bash
# From a CRM-new checkout with the Railway CLI signed in:
# bash ops/deploy-railway.sh [frontend|backend|all] [--apply]
# Uses the remote deployment branch, never uncommitted files.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
target=${1:-all}
mode=${2:---dry-run}
case "$target" in
  frontend|backend) services=("$target");;
  all) services=(backend frontend);;
  *) echo "Expected frontend, backend or all" >&2; exit 2;;
esac
[[ $# -le 2 && ( "$mode" == --dry-run || "$mode" == --apply ) ]] || exit 2
branch=deploy/railway-shop
project=3603a750-82a4-425a-8d97-ce1016d85f62
environment=production
url=https://frontend-production-7018361c.up.railway.app
case "$(git remote get-url origin)" in
  https://github.com/vamsikrishna-VK31/CRM-new|https://github.com/vamsikrishna-VK31/CRM-new.git|git@github.com:vamsikrishna-VK31/CRM-new.git) ;;
  *) echo "Unexpected origin. Use the official CRM-new checkout." >&2; exit 2;;
esac
git fetch --no-tags origin "refs/heads/$branch"
rev=$(git rev-parse --verify 'FETCH_HEAD^{commit}')
printf 'CRM-New %s | %s | %s | %s\n' "$environment" "$branch" "$rev" "${services[*]}"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
# Keep service root directories as configured on Railway.
git archive "$rev" backend frontend | tar -x -C "$tmp"
for service in "${services[@]}"; do test -s "$tmp/$service/Dockerfile"; done
if [[ "$mode" == --dry-run ]]; then
  echo "Dry run complete. Add --apply after the target to deploy."
  exit 0
fi
command -v railway >/dev/null
cd "$tmp"
for service in "${services[@]}"; do
  railway up --project "$project" --environment "$environment" --service "$service" \
    --message "CRM-New $branch $rev $service"
done
curl --fail --silent --show-error --retry 5 --max-time 15 "$url/ready" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'
curl --fail --silent --show-error --max-time 15 "$url/shop/index.html" | grep -q 'id="cart"'
echo "CRM-New readiness and storefront checks passed."
