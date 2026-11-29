-- Null identifies an independently provisioned account. Positive values revoke older demo sessions.
ALTER TABLE portal_users ADD COLUMN sandbox_generation bigint
    CHECK (sandbox_generation IS NULL OR (sandbox_generation > 0 AND role = 'MEMBER'));
