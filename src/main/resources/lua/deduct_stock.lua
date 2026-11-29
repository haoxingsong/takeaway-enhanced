-- 库存原子预减脚本
-- KEYS[1]：库存 key
-- ARGV[1]：本次扣减数量
-- 返回：>=0 扣减成功并返回剩余库存；-1 key 不存在（未预热）；-2 库存不足
local stock = tonumber(redis.call('GET', KEYS[1]))
if stock == nil then
    return -1
end
local num = tonumber(ARGV[1])
if stock < num then
    return -2
end
redis.call('DECRBY', KEYS[1], num)
return stock - num
