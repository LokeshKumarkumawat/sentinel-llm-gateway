-- One atomic step: check the rate limit, check both budgets, then reserve tokens.
-- KEYS: 1 rate bucket, 2 team used, 3 app used, 4 reservation
-- ARGV: 1 requests per minute, 2 burst, 3 team limit, 4 app limit,
--       5 tokens to reserve, 6 seconds to keep monthly counters, 7 seconds to keep the reservation
-- Returns {code, value}: 1 = allowed, 2 = too fast (value = wait in ms),
--                        3 = team budget finished, 4 = app budget finished (value = tokens left)

-- Use the clock of Redis, not of the pod. Pods can have different clocks.
local t = redis.call('TIME')
local now = t[1] * 1000 + math.floor(t[2] / 1000)

local per_ms = tonumber(ARGV[1]) / 60000
local burst = tonumber(ARGV[2])
local saved = redis.call('HMGET', KEYS[1], 'tokens', 'at')
local tokens = tonumber(saved[1]) or burst
local at = tonumber(saved[2]) or now
tokens = math.min(burst, tokens + math.max(0, now - at) * per_ms)
if tokens < 1 then
  return {2, math.ceil((1 - tokens) / per_ms)}
end

local reserve = tonumber(ARGV[5])
local team_left = tonumber(ARGV[3]) - tonumber(redis.call('GET', KEYS[2]) or '0')
if reserve > team_left then return {3, math.max(0, team_left)} end
local app_left = tonumber(ARGV[4]) - tonumber(redis.call('GET', KEYS[3]) or '0')
if reserve > app_left then return {4, math.max(0, app_left)} end

-- Every check passed. Only now do we write.
redis.call('HSET', KEYS[1], 'tokens', tostring(tokens - 1), 'at', now)
redis.call('PEXPIRE', KEYS[1], math.ceil(burst / per_ms) + 1000)
redis.call('INCRBY', KEYS[2], reserve)
redis.call('EXPIRE', KEYS[2], ARGV[6])
redis.call('INCRBY', KEYS[3], reserve)
redis.call('EXPIRE', KEYS[3], ARGV[6])
redis.call('SET', KEYS[4], reserve, 'EX', ARGV[7])
return {1, reserve}

