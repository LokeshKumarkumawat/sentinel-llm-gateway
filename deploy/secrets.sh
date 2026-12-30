#!/usr/bin/env bash
# Makes the namespace and the secrets. The random ones are never shown. Safe to run again: it changes nothing.
set -euo pipefail
openssl version > /dev/null    # stop here if it is missing
kubectl apply -f "$(dirname "$0")/namespace.yaml"
if [[ -n "$(kubectl -n sentinel get secret sentinel-secrets --ignore-not-found -o name)" ]]; then
  echo "The secrets exist already. Nothing changed."
  exit 0
fi
random() { openssl rand -hex 24; }
ask() { local value; read -rsp "$1 (or only Enter for none): " value < /dev/tty; echo > /dev/tty; printf '%s' "$value" | base64 | tr -d '\n'; }

# The values go through a pipe, not as arguments. Arguments are visible to every program on the machine.
kubectl create -f - <<YAML
apiVersion: v1
kind: Secret
metadata: { name: sentinel-secrets, namespace: sentinel }
stringData:
  POSTGRES_PASSWORD: "$(random)"
  GRAFANA_DB_PASSWORD: "$(random)"
  GRAFANA_ADMIN_PASSWORD: "$(random)"
  SENTINEL_ADMIN_TOKEN: "$(random)"
  SENTINEL_AUDIT_KEY: "$(random)"
data:
  GEMINI_API_KEY: "$(ask 'Gemini API key')"
  GROQ_API_KEY: "$(ask 'Groq API key')"
YAML
