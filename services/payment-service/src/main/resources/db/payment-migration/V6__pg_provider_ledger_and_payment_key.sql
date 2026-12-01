-- 결제 승인과 환불의 원장 보관금을 결제에 저장된 PG로 귀속한다.
ALTER TABLE ledger_entry ADD COLUMN pg_provider VARCHAR(32);

UPDATE ledger_entry e
SET pg_provider = p.pg_provider
FROM ledger_journal j, payment p
WHERE e.journal_id = j.id AND e.account = 'PG_CUSTODY'
  AND j.ref_type = 'PAYMENT_APPROVED' AND j.ref_id = CAST(p.id AS VARCHAR);

UPDATE ledger_entry e
SET pg_provider = p.pg_provider
FROM ledger_journal j, refund r, payment p
WHERE e.journal_id = j.id AND e.account = 'PG_CUSTODY'
  AND j.ref_type = 'REFUND_SUCCEEDED' AND j.ref_id = CAST(r.id AS VARCHAR)
  AND r.payment_id = p.id;

ALTER TABLE ledger_entry ADD CONSTRAINT ck_ledger_pg_provider
    CHECK (account <> 'PG_CUSTODY' OR pg_provider IS NOT NULL);

ALTER TABLE payment DROP CONSTRAINT payment_pg_payment_key_key;
ALTER TABLE payment ADD CONSTRAINT uq_payment_pg_provider_key UNIQUE (pg_provider, pg_payment_key);
