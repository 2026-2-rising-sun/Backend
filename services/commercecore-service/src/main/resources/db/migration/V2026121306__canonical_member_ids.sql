-- 표기만 다른 UUID는 같은 회원이다. 기존 복합 유일 키 충돌이나 잘못된 ID는
-- PostgreSQL 트랜잭션 전체를 롤백해 주문·쿠폰·환불 이력을 보존한다.
DO $$
DECLARE
    member_table text;
    constraint_name text;
    uuid_pattern constant text := '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$';
BEGIN
    FOREACH member_table IN ARRAY ARRAY['cart_item', 'orders', 'member_coupon', 'refund_request']
    LOOP
        constraint_name := 'ck_' || member_table || '_member_id';
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I CHECK (member_id COLLATE "C" ~ %L) NOT VALID',
                       member_table, constraint_name, uuid_pattern);
        EXECUTE format('UPDATE %I SET member_id = lower(member_id COLLATE "C") WHERE member_id COLLATE "C" <> lower(member_id COLLATE "C")',
                       member_table);
        EXECUTE format('ALTER TABLE %I VALIDATE CONSTRAINT %I', member_table, constraint_name);
    END LOOP;
END $$;
