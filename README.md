# Sentinel

One safe door between a company's apps and every AI model.

Apps change only their base URL. Sentinel checks who is calling, hides personal data, answers repeated
questions from a cache, chooses a model, switches when a provider fails, and records the cost of every call.

## What works today
- OpenAI-compatible chat (normal and streaming) and embeddings
- Gemini and Groq, with automatic failover and a circuit breaker per provider
- The model name `auto`: easy prompts go to a cheap model, hard ones to a strong model
- Masks email, phone, PAN, Aadhaar and card numbers, and puts them back into the answer, also inside a stream
- A semantic cache per app, with a second check that keeps "enable" and "disable" apart
- Rate limits and token budgets that stay correct with many gateway pods (atomic Redis Lua)
- Usage events through Kafka into PostgreSQL, and two Grafana boards: cost and safety
- Blocks common prompt-injection patterns, and keeps an audit log that shows if anyone changed it

## Measured
| What | Result | How to repeat it |
|---|---|---|
| Leaks in 500 generated prompts with personal data | 0 leaks (936 values) | `./mvnw test -Dtest=PiiMaskerTest` |
| Wrong cache answers in 55 look-alike pairs | 0 (7 of 25 repeats found) | `./mvnw test -Dtest=SameQuestionTest` |
| Time to switch to another provider | under 1 second | `./mvnw test -Dtest=FailoverClientTest` |


## Run it
```bash
cp .env.example .env      # then put your own secrets in it
docker compose up -d
./mvnw spring-boot:run    # the first start downloads a 90 MB embedding model
bash scripts/smoke.sh && bash scripts/smoke2.sh
```

## Known limits
- Names, street addresses and data inside images are not masked.
- The prompt-injection rules stop simple attacks, not clever ones.
- The embedding model of the cache is made for English.
- If a pod dies during a call, its reserved tokens stay in the counter. The budget stops a little early, never late.
- Not ready for the internet yet: no TLS, and the admin API is on the same port.

## Next
Load and chaos tests, tracing, Kubernetes and the cloud.
