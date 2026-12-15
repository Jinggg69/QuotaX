-- 一个令牌对应 interval 毫秒的积累量，未满一个令牌的进度也保留。
local interval = tonumber(ARGV[2])
local capacity = tonumber(ARGV[1]) * interval
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local state = redis.call('HMGET', KEYS[1], 'credit', 'updated')
local updated = tonumber(state[2]) or now
local credit = tonumber(state[1]) or capacity
local elapsed = math.max(0, now - updated)
credit = math.min(capacity, credit + elapsed)

local wait = 0
if credit >= interval then
    credit = credit - interval
else
    wait = interval - credit + math.max(0, updated - now)
end
redis.call('HSET', KEYS[1], 'credit', credit, 'updated', math.max(now, updated))
redis.call('PEXPIRE', KEYS[1], capacity)
return wait
