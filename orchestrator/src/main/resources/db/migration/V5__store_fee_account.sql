ALTER TABLE payments
    ADD COLUMN fee_account_id UUID;

UPDATE payments
SET fee_account_id = CASE currency
    WHEN 'EGP' THEN '${feeAccountEgp}'::uuid
    WHEN 'USD' THEN '${feeAccountUsd}'::uuid
END
WHERE fee_account_id IS NULL;

ALTER TABLE payments
    ALTER COLUMN fee_account_id SET NOT NULL;

ALTER TABLE payments
    ADD CONSTRAINT payments_currency_chk
    CHECK (currency IN ('EGP', 'USD'));
