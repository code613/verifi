-- Keep mock processing separate from the actual order and its provider status.
ALTER TABLE screening_orders ADD CONSTRAINT screening_orders_organization_order UNIQUE (organization_id, id);

CREATE TABLE local_provider_simulations (
    organization_id uuid NOT NULL,
    order_id uuid NOT NULL,
    submitted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    submitted_by uuid NOT NULL,
    completed_at timestamptz,
    completed_by uuid,
    PRIMARY KEY (organization_id, order_id),
    FOREIGN KEY (organization_id, order_id) REFERENCES screening_orders(organization_id, id),
    FOREIGN KEY (organization_id, submitted_by) REFERENCES portal_users(organization_id, id),
    FOREIGN KEY (organization_id, completed_by) REFERENCES portal_users(organization_id, id),
    CHECK ((completed_at IS NULL) = (completed_by IS NULL)),
    CHECK (completed_at >= submitted_at)
);
