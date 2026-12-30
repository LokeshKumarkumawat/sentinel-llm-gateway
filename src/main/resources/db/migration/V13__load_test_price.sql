-- A price for the load test model, so the bills of a load test can be checked too.
INSERT INTO model_price (provider, model, valid_from, input_usd_per_million, output_usd_per_million)
VALUES ('fake-fast', 'load-chat', '2026-01-01T00:00:00Z', 1.00, 2.00);
