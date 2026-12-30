-- 주문을 대기열에 넣는다. 키 4개(주문 정보, 가격별 FIFO, 가격 목록, 가격별 잔량)를 한 번에 바꾼다.
-- ARGV: orderId, stockId, side, price, quantity
-- 반환: 1 = 넣음, 0 = 이미 있는 주문 (같은 요청이 다시 온 것)
local orderId, stockId, side, price, quantity = ARGV[1], ARGV[2], ARGV[3], ARGV[4], tonumber(ARGV[5])
local orderKey = 'ob:order:' .. orderId
if redis.call('EXISTS', orderKey) == 1 then
    return 0
end
local book = 'ob:' .. stockId .. ':' .. side
redis.call('HSET', orderKey, 'stock_id', stockId, 'side', side, 'price', price, 'remaining', quantity)
redis.call('RPUSH', book .. ':' .. price, orderId)
redis.call('ZADD', book, tonumber(price), price)
redis.call('HINCRBY', book .. ':total-unit', price, quantity)
return 1
