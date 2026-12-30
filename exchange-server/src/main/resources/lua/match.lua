-- 시세 1건으로 대기 주문을 체결한다.
-- 매수(BUY) 대기 주문은 실제 매도 호가(quotePrice) 이상을 부른 것부터, 매도(SELL)는 실제 매수 호가 이하를 부른 것부터 체결한다.
-- 순서: 가격 우선(매수는 비싼 주문, 매도는 싼 주문 먼저) → 같은 가격은 먼저 온 주문(FIFO).
-- 체결 수량 합계는 실제 호가 잔량(quoteQuantity)을 넘지 않는다. 남는 주문은 대기열에 그대로 둔다.
-- 꺼내기, 잔량 차감, 빈 가격 정리를 스크립트 하나로 실행해 중간 상태가 다른 요청에 보이지 않는다.
--
-- 체결 1건마다 security-server 로 보낼 내용을 전달 대기 목록(outbox:executions)에 같은 스크립트 안에서 넣는다.
-- 대기열에서 주문을 빼는 것과 전달할 내용을 남기는 것이 따로 실행되면, 그 사이에 서버가 죽었을 때
-- 주문은 대기열에서 사라졌는데 체결은 어디에도 없는 상태가 된다.
--
-- ARGV: stockId, side(BUY|SELL), quotePrice, quoteQuantity, batchId
-- 반환: { orderId, 체결수량, orderId, 체결수량, ... }  (체결가는 전부 quotePrice, 체결 id 는 batchId:순번)
local stockId, side = ARGV[1], ARGV[2]
local quotePrice, left = tonumber(ARGV[3]), tonumber(ARGV[4])
local batchId = ARGV[5]
local book = 'ob:' .. stockId .. ':' .. side
local totals = book .. ':total-unit'
local fills = {}

while left > 0 do
    local best
    if side == 'BUY' then
        best = redis.call('ZREVRANGE', book, 0, 0)[1]
        if not best or tonumber(best) < quotePrice then break end
    else
        best = redis.call('ZRANGE', book, 0, 0)[1]
        if not best or tonumber(best) > quotePrice then break end
    end

    local listKey = book .. ':' .. best
    local orderId = redis.call('LINDEX', listKey, 0)
    if not orderId then
        -- 주문이 하나도 없는 가격은 목록에서 지운다
        redis.call('ZREM', book, best)
        redis.call('HDEL', totals, best)
    else
        local orderKey = 'ob:order:' .. orderId
        local remaining = tonumber(redis.call('HGET', orderKey, 'remaining'))
        local fill = math.min(remaining, left)
        left = left - fill

        if fill == remaining then
            redis.call('LPOP', listKey)
            redis.call('DEL', orderKey)
        else
            redis.call('HSET', orderKey, 'remaining', remaining - fill)
        end
        if redis.call('HINCRBY', totals, best, -fill) <= 0 then
            redis.call('HDEL', totals, best)
        end
        if redis.call('LLEN', listKey) == 0 then
            redis.call('ZREM', book, best)
        end

        local fillText = string.format('%.0f', fill)
        local executionId = batchId .. ':' .. (#fills / 2)
        redis.call('RPUSH', 'outbox:executions',
            executionId .. '|' .. orderId .. '|' .. side .. '|' .. ARGV[3] .. '|' .. fillText)
        fills[#fills + 1] = orderId
        fills[#fills + 1] = fillText
    end
end
return fills
