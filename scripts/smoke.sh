#!/usr/bin/env bash
# Checks the whole gateway from the outside. Uses only the fake provider, so it costs nothing.
# Run it from the project folder:  bash scripts/smoke.sh
URL=${URL:-http://localhost:8080}
ADMIN=${SENTINEL_ADMIN_TOKEN:-$(grep '^SENTINEL_ADMIN_TOKEN=' .env | cut -d= -f2-)}
PSQL=${PSQL:-docker compose exec -T postgres psql}          # deploy/check.sh sets this one and the one above
failed=0

value() { sed -E "s/.*\"$1\":\"?([^\",}]+).*/\1/"; }          # reads one field from small JSON
check() {                                                     # check "name" "expected" "got"
  if [[ "$3" == *"$2"* ]]; then echo "PASS  $1"; else echo "FAIL  $1  (expected $2, got: ${3:0:200})"; failed=1; fi
}
admin() { curl -s -X POST "$URL/admin/$1" -H "X-Admin-Token: $ADMIN" -H "Content-Type: application/json" -d "$2"; }
chat()  { curl -sN -w ' HTTP %{http_code}' "$URL/v1/chat/completions" -H "Authorization: Bearer $1" \
            -H "Content-Type: application/json" -d "$2"; }
say()   { echo "{\"model\":\"$1\",\"stream\":$2,\"max_tokens\":100,\"messages\":[{\"role\":\"user\",\"content\":\"$3\"}]}"; }

team=$(admin teams "{\"name\":\"smoke-$(date +%s)\",\"monthlyTokenLimit\":100000}" | value teamId)
app=$(admin "teams/$team/apps" '{"name":"bot","monthlyTokenLimit":5000,"requestsPerMinute":60,"burst":8}' | value appId)
key=$(admin "apps/$app/keys" '{}' | value key)
check "a key was created"                 "sk-sent-"       "$key"

check "a wrong key is refused"            "HTTP 401"       "$(chat wrong-key "$(say fake-chat false hi)")"
check "an unknown model is refused"       "HTTP 404"       "$(chat "$key" "$(say no-such-model false hi)")"
check "broken JSON is refused"            "HTTP 400"       "$(chat "$key" '{oops')"
check "a normal call works"               "HTTP 200"       "$(chat "$key" "$(say fake-chat false hi)")"
check "a stream ends with [DONE]"         "data: [DONE]"   "$(chat "$key" "$(say fake-chat true hi)")"
check "a provider crash becomes 502"      "HTTP 502"       "$(chat "$key" "$(say fake-chat false FAKE_500)")"
check "a broken stream tells the app"     "stream_broken"  "$(chat "$key" "$(say fake-chat true FAKE_BROKEN)")"
check "a too big call is stopped"         "budget_exceeded" \
      "$(chat "$key" '{"model":"fake-chat","max_tokens":6000,"messages":[{"role":"user","content":"hi"}]}')"

# 15 calls at the same moment, but the burst is only 8.
codes=$(for i in $(seq 15); do chat "$key" "$(say fake-chat false hi)" & done; wait)
check "too many calls at once get 429"    "HTTP 429"       "$codes"

sleep 3
rows=$($PSQL -U sentinel -tAc "SELECT count(*) FROM usage_event WHERE team_id = $team")
served=$(( 4 + $(grep -o 'HTTP 200' <<< "$codes" | wc -l) ))   # 4 = the single calls above that reached the provider
check "every provider call is in the database" "= $served ="   "= $(echo $rows) ="

[[ $failed == 0 ]] && echo "ALL GOOD" || { echo "SOMETHING FAILED"; exit 1; }
