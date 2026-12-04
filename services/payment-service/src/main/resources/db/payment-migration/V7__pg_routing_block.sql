-- PG별 새 결제 차단 플래그(PAY-ROUTE-05). 운영자가 내부 API로 켜고 끄고, 모든 인스턴스가 PG를 고를 때 읽는다.
-- 행이 없으면 꺼진 것이다. updated_at은 마지막으로 켜거나 끈 DB 시각이다.
CREATE TABLE pg_routing_block (
    pg_provider VARCHAR(32)              PRIMARY KEY,
    blocked     BOOLEAN                  NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL
);
