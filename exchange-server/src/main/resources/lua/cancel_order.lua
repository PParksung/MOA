-- 주문을 대기열에서 뺀다.
-- ARGV: orderId
-- 반환: 빠진 잔량, 없는 주문이면 -1 (이미 전량 체결됐거나 취소된 것)
local orderId = ARGV[1]
local orderKey = 'ob:order:' .. orderId
local order = redis.call('HMGET', orderKey, 'stock_id', 'side', 'price', 'remaining')
if not order[1] then
    return -1
end
local book = 'ob:' .. order[1] .. ':' .. order[2]
local price, remaining = order[3], tonumber(order[4])
local listKey = book .. ':' .. price
redis.call('LREM', listKey, 1, orderId)
if redis.call('HINCRBY', book .. ':total-unit', price, -remaining) <= 0 then
    redis.call('HDEL', book .. ':total-unit', price)
end
if redis.call('LLEN', listKey) == 0 then
    redis.call('ZREM', book, price)
end
redis.call('DEL', orderKey)
return remaining
