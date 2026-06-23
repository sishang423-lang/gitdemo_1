-- ============================================================
-- 秒杀下单 Lua 脚本（原子操作）
-- ============================================================
-- KEYS[1] = seckill:stock:{voucherId}   库存 key
-- KEYS[2] = seckill:order:{voucherId}   已下单用户 Set
-- ARGV[1] = userId                      当前用户 ID
--
-- 返回值：
--   0 = 抢购成功
--   1 = 库存不足
--   2 = 重复下单（一人一单）
-- ============================================================

local stockKey = KEYS[1]
local orderKey = KEYS[2]
local userId   = ARGV[1]

-- 步骤1：判断库存是否充足
local stock = redis.call('GET', stockKey)
if not stock or tonumber(stock) <= 0 then
    return 1   -- 库存不足
end

-- 步骤2：判断用户是否已经抢过（一人一单）
local exists = redis.call('SISMEMBER', orderKey, userId)
if exists == 1 then
    return 2   -- 重复下单
end

-- 步骤3：扣库存
redis.call('DECR', stockKey)

-- 步骤4：标记用户已抢（防重复）
redis.call('SADD', orderKey, userId)

-- 成功
return 0
