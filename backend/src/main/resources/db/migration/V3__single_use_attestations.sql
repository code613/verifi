-- A new request requires its own operator attestation. Keep every historical order,
-- including orders that shared an attestation before this rule was enforced.
ALTER TABLE screening_consents ADD COLUMN used_for_order boolean NOT NULL DEFAULT false;

UPDATE screening_consents c
SET used_for_order = true
WHERE EXISTS (SELECT 1 FROM screening_orders o WHERE o.consent_id = c.id);
