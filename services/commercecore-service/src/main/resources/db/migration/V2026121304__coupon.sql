CREATE TABLE coupon_definition (
    coupon_id VARCHAR(36) PRIMARY KEY,
    seller_id VARCHAR(36) NOT NULL,
    name VARCHAR(100) NOT NULL,
    fixed_discount BIGINT NOT NULL CHECK (fixed_discount > 0),
    issuance_limit INTEGER NOT NULL CHECK (issuance_limit > 0),
    issued_count INTEGER NOT NULL CHECK (issued_count BETWEEN 0 AND issuance_limit),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (starts_at < ends_at AND ends_at <= expires_at)
);

CREATE TABLE coupon_target (
    coupon_id VARCHAR(36) NOT NULL,
    sku_id BIGINT NOT NULL,
    PRIMARY KEY (coupon_id, sku_id)
);

CREATE TABLE member_coupon (
    id VARCHAR(36) PRIMARY KEY,
    coupon_id VARCHAR(36) NOT NULL,
    member_id VARCHAR(36) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('AVAILABLE', 'RESERVED', 'USED')),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (coupon_id, member_id)
);
