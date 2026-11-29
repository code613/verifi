CREATE TABLE sandbox_applicant_invitations (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    email varchar(254) NOT NULL CHECK (email = lower(trim(email)) AND email LIKE '%@example.invalid'),
    token_hash char(64) NOT NULL UNIQUE,
    issued_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    applicant_id uuid,
    CHECK (expires_at > created_at),
    CHECK (revoked_at IS NULL OR applicant_id IS NULL),
    FOREIGN KEY (organization_id, issued_by) REFERENCES portal_users(organization_id, id),
    FOREIGN KEY (organization_id, applicant_id) REFERENCES screening_applicants(organization_id, id),
    UNIQUE (organization_id, email)
);

CREATE TABLE sandbox_authorization_files (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    applicant_id uuid NOT NULL,
    purpose varchar(20) NOT NULL CHECK (purpose IN ('EMPLOYMENT', 'TENANT')),
    file_bytes bytea NOT NULL CHECK (octet_length(file_bytes) BETWEEN 1 AND 6144),
    uploaded_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, applicant_id) REFERENCES screening_applicants(organization_id, id),
    FOREIGN KEY (organization_id, uploaded_by) REFERENCES portal_users(organization_id, id),
    UNIQUE (organization_id, applicant_id, purpose)
);
