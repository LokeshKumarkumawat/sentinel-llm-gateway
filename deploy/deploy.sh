#!/usr/bin/env bash
# Usage: bash deploy/deploy.sh laptop dev      or: bash deploy/deploy.sh cloud <git commit>
set -euo pipefail
cd "$(dirname "$0")/.."
target=${1:?laptop or cloud}
tag=${2:?the tag of the image}
echo "Cluster: $(kubectl config current-context)   Version: $tag"
bash deploy/prepare.sh
helm upgrade --install sentinel deploy/helm/sentinel --namespace sentinel \
  -f "deploy/helm/values-$target.yaml" --set-string "image.tag=$tag" --wait --timeout 10m \
  || { echo "The deploy failed. If an old version was running, it still is. Go back to it with: helm -n sentinel rollback sentinel"; exit 1; }
kubectl -n sentinel get pods
