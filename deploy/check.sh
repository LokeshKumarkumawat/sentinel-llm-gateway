#!/usr/bin/env bash
# Runs both smoke tests against the cluster, through a tunnel. Costs nothing: it uses the fake provider.
set -euo pipefail
cd "$(dirname "$0")/.."
kubectl -n sentinel port-forward svc/sentinel 18080:80 > /dev/null & one=$!
kubectl -n sentinel port-forward svc/fake-llm 18089:8080 > /dev/null & two=$!
trap 'kill $one $two 2> /dev/null' EXIT
curl -s > /dev/null --retry 20 --retry-connrefused --retry-delay 1 http://localhost:18080/v1/models
curl -s > /dev/null --retry 20 --retry-connrefused --retry-delay 1 http://localhost:18089/__admin/health

SENTINEL_ADMIN_TOKEN=$(kubectl -n sentinel get secret sentinel-secrets -o jsonpath='{.data.SENTINEL_ADMIN_TOKEN}' | base64 -d)
export SENTINEL_ADMIN_TOKEN URL=http://localhost:18080 FAKE=http://localhost:18089
export PSQL="kubectl -n sentinel exec -i postgres-0 -- psql"
bash scripts/smoke.sh
bash scripts/smoke2.sh
