#!/usr/bin/env bash
# Breaks one helper after the other while calls are running, and then counts: is there a bill for every answer?
# Needs: the app, "docker compose up -d", and "docker compose --profile load up -d fake-llm-fast".
set -u
sql() { docker compose exec -T postgres psql -U sentinel -tAc "$1"; }
step() { echo "[$(date +%T)] $1"; }

SENTINEL_ADMIN_TOKEN=$(grep '^SENTINEL_ADMIN_TOKEN=' .env | cut -d= -f2-)
export SENTINEL_ADMIN_TOKEN
report=$(mktemp)
step "60 seconds with 50 calls per second start now"
docker compose --profile load run --rm -T k6 run -q /scripts/steady.js > "$report" 2>&1 &
load=$!

sleep 10; step "Redis stops";  docker compose stop -t 1 redis 2> /dev/null
sleep 10; step "Redis is back"; docker compose start redis 2> /dev/null
sleep 10; step "Kafka stops";  docker compose stop -t 1 kafka 2> /dev/null
sleep 10; step "Kafka is back"; docker compose start kafka 2> /dev/null
wait "$load"
grep -E '^(HTTP_|P50|P99|MAX)' "$report"
team=$(grep -o 'TEAM=[0-9]*' "$report" | head -1 | cut -d= -f2)
answers=$(grep '^HTTP_200=' "$report" | cut -d= -f2)

step "Waiting for the last bills, at most 2 minutes"
for _ in $(seq 24); do
  bills=$(sql "SELECT count(*) FROM usage_event WHERE team_id = $team AND status = 'OK'")
  [[ "$bills" -ge "$answers" ]] && break
  sleep 5
done
echo "answers: $answers   bills: $bills"
if [[ "$answers" == "$bills" ]]; then echo "NO BILL LOST, NONE DOUBLE"; else echo "THE NUMBERS DIFFER"; exit 1; fi
