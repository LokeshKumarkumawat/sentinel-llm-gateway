#!/usr/bin/env bash
# Replaces all API pods while calls are running, and counts the failed calls. The answer must be zero.
set -euo pipefail
kubectl -n sentinel port-forward svc/sentinel 18080:80 > /dev/null & tunnel=$!
trap 'kill $tunnel 2> /dev/null; kubectl -n sentinel delete pod rolling-check --ignore-not-found --wait=false > /dev/null' EXIT
curl -s > /dev/null --retry 20 --retry-connrefused --retry-delay 1 http://localhost:18080/v1/models
token=$(kubectl -n sentinel get secret sentinel-secrets -o jsonpath='{.data.SENTINEL_ADMIN_TOKEN}' | base64 -d)
admin() { curl -s "http://localhost:18080/admin/$1" -H "X-Admin-Token: $token" -H "Content-Type: application/json" -d "$2"; }
value() { sed -E "s/.*\"$1\":\"?([^\",}]+).*/\1/"; }
team=$(admin teams "{\"name\":\"rolling-$(date +%s)\",\"monthlyTokenLimit\":100000000}" | value teamId)
app=$(admin "teams/$team/apps" '{"name":"bot","monthlyTokenLimit":100000000,"requestsPerMinute":100000,"burst":1000}' | value appId)
key=$(admin "apps/$app/keys" '{}' | value key)

kubectl apply -f - > /dev/null <<YAML
apiVersion: v1
kind: Pod
metadata: { name: rolling-check, namespace: sentinel, labels: { sentinel-client: "true" } }
spec:
  restartPolicy: Never
  automountServiceAccountToken: false
  securityContext: { runAsNonRoot: true, runAsUser: 100, seccompProfile: { type: RuntimeDefault } }
  containers:
    - name: curl
      image: curlimages/curl:8.17.0
      securityContext: { allowPrivilegeEscalation: false, capabilities: { drop: [ALL] } }
      command: [sh, -c]
      args:
        - |
          sleep 5      # k3s needs a moment until the network rules of a new pod work
          for worker in 1 2 3 4; do
            ( end=\$((\$(date +%s) + 90))
              while [ \$(date +%s) -lt \$end ]; do
                curl -s -o /dev/null -m 20 -w '%{http_code}\n' http://sentinel/v1/chat/completions \\
                  -H 'Authorization: Bearer $key' -H 'Content-Type: application/json' \\
                  -d '{"model":"fake-chat","max_tokens":50,"messages":[{"role":"user","content":"hi"}]}'
              done ) &
          done
          wait
YAML
kubectl -n sentinel wait --for=condition=Ready pod/rolling-check --timeout=120s > /dev/null
sleep 10
echo "Calls are running. Now all API pods are replaced, one after the other."
kubectl -n sentinel rollout restart deployment/sentinel-api
kubectl -n sentinel rollout status deployment/sentinel-api --timeout=5m
kubectl -n sentinel wait --for=jsonpath='{.status.phase}'=Succeeded pod/rolling-check --timeout=3m > /dev/null
echo "Answers by HTTP code:"
kubectl -n sentinel logs rolling-check | sort | uniq -c
