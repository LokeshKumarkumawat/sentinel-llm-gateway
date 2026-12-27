-- After the call: replace the reserved tokens with the real number.
-- KEYS: 1 reservation, 2 team used, 3 app used, 4 team alert flag, 5 app alert flag
-- ARGV: 1 real tokens, 2 team limit, 3 app limit, 4 seconds to keep the alert flags
-- Returns {settled, team used, app used, send team alert, send app alert}

-- GETDEL works only once, so settling twice changes nothing.
local reserved = redis.call('GETDEL', KEYS[1])
if not reserved then return {0, 0, 0, 0, 0} end

local diff = tonumber(ARGV[1]) - tonumber(reserved)
local team_used = redis.call('INCRBY', KEYS[2], diff)
local app_used = redis.call('INCRBY', KEYS[3], diff)

-- SET ... NX succeeds only the first time, so each alert is sent once a month.
local function alert(used, limit, flag)
  if used >= tonumber(limit) * 0.8 and redis.call('SET', flag, '1', 'NX', 'EX', ARGV[4]) then return 1 end
  return 0
end
return {1, team_used, app_used, alert(team_used, ARGV[2], KEYS[4]), alert(app_used, ARGV[3], KEYS[5])}

