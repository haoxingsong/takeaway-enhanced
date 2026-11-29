-- 固定窗口限流脚本
-- KEYS[1]：计数 key
-- ARGV[1]：窗口内最大请求数
-- ARGV[2]：窗口秒数
-- 返回：1 放行；0 限流
local count = redis.call('INCR', KEYS[1])
if count == 1 then
    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
end
if count > tonumber(ARGV[1]) then
    return 0
end
return 1
