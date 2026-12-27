-- US dollars per 1 million tokens. Checked on 26 Dec 2026. Check again before you trust them.
INSERT INTO model_price (provider, model, valid_from, input_usd_per_million, output_usd_per_million)
VALUES ('fake', 'fake-chat', '2026-01-01T00:00:00Z', 1.00, 2.00),
       ('gemini', 'gemini-3.1-flash-lite', '2026-01-01T00:00:00Z', 0.25, 1.50),
       ('gemini', 'gemini-3.8-flash', '2026-01-01T00:00:00Z', 0.75, 3.75),
       ('gemini', 'gemini-3.8-flash', '2027-01-01T00:00:00Z', 1.50, 7.50), -- the price doubles in 2027
       ('groq', 'openai/gpt-oss-20b', '2026-01-01T00:00:00Z', 0.17, 0.36);

