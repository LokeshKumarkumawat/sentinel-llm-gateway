# Sentinel

One safe door between a company's apps and every AI model.

Apps change only their base URL. Sentinel checks who is calling, stops teams that are too fast or
over budget, passes the answer on token by token, and records the cost of every call.

## What works today
- OpenAI-compatible `/v1/chat/completions`, normal and streaming
- Gemini, Groq and a free fake provider for tests
- API keys per app (only the hash is stored)
- Rate limits and monthly token budgets that stay correct with many gateway pods (atomic Redis Lua)
- A choice per team for a Redis outage: refuse calls, or allow them with a local limit
- Usage events through Kafka into PostgreSQL, saved exactly once by primary key
- A Grafana cost board per team, app, feature and model

## Run it
```bash
cp .env.example .env      # then put your own passwords in it
docker compose up -d
./mvnw spring-boot:run
bash scripts/smoke.sh     # needs no AI key and costs nothing
```

## Known limits
- If a pod dies during a call, its reserved tokens stay in the counter. The budget stops a little early, never late.
- Chat only. Embeddings are not supported yet.
- Not ready for the internet yet: no TLS, and the admin API is on the same port.

## Next
PII masking, semantic cache, smart routing with failover, then load tests and the cloud.
