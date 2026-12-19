-- 쿠폰 신청 접수 전 수량·중복 확인. CouponClaimGate가 부른다.
-- KEYS[1]: commercecore:coupon:{couponId}:claimed (ZSet. 값 = 회원 ID, 점수 = 접수 시각 ms 또는 0(처리 끝))
-- ARGV: 회원 ID, 발급 한도, DB 발급 수, 지금(ms), 키 만료 시각(ms)
-- 반환: ACCEPTED | DUPLICATE | SOLD_OUT
if redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  return 'DUPLICATE'
end
-- 통과 인원(처리 끝 + 대기 중)이 한도에 닿았으면 소진이다. 키를 잃은 뒤에도 이미 발급한 만큼은 막도록 DB 발급 수와 큰 쪽을 쓴다.
local passed = math.max(redis.call('ZCARD', KEYS[1]), tonumber(ARGV[3]))
if passed >= tonumber(ARGV[2]) then
  return 'SOLD_OUT'
end
redis.call('ZADD', KEYS[1], ARGV[4], ARGV[1])
redis.call('PEXPIREAT', KEYS[1], ARGV[5])
return 'ACCEPTED'
