CREATE TABLE markets (
    code VARCHAR(10) PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    region VARCHAR(100) NOT NULL,
    currency_code VARCHAR(3) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE user_accounts (
    id UUID PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(30) NOT NULL CHECK (role IN ('ADMIN', 'CONTRIBUTOR')),
    avatar_url VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE claimants (
    id UUID PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(255) NOT NULL,
    contact_number VARCHAR(40) NOT NULL,
    address_line1 VARCHAR(255) NOT NULL,
    address_line2 VARCHAR(255),
    city VARCHAR(120) NOT NULL,
    pin_code VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE policies (
    id UUID PRIMARY KEY,
    insurance_name VARCHAR(200) NOT NULL,
    insurance_type VARCHAR(30) NOT NULL CHECK (insurance_type IN ('GOLD_TIER', 'PLATINUM_TIER', 'TITANIUM_TIER')),
    market VARCHAR(10) NOT NULL REFERENCES markets(code),
    currency VARCHAR(3) NOT NULL,
    total_insured_sum NUMERIC(15, 2) NOT NULL CHECK (total_insured_sum >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE claims (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES user_accounts(id),
    claimant_id UUID NOT NULL REFERENCES claimants(id),
    policy_id UUID NOT NULL REFERENCES policies(id),
    claiming_asset VARCHAR(40) NOT NULL CHECK (
        claiming_asset IN ('CARS', 'BIKES', 'COMMERCIAL_VEHICLES', 'HOMES', 'OFFICES', 'FACTORIES')
    ),
    incident_type VARCHAR(40) NOT NULL CHECK (
        incident_type IN ('ROAD_ACCIDENT', 'VEHICLE_THEFT', 'FLOOD_DAMAGE', 'FIRE', 'NATURAL_DISASTER', 'BURGLARY', 'BURST_PIPES')
    ),
    incident_inspection_authority VARCHAR(50) NOT NULL CHECK (
        incident_inspection_authority IN ('POLICE', 'FIRE_SAFETY', 'LICENSED_MOTOR_SURVEYOR', 'OTHER_OFFICIALS')
    ),
    incident_location VARCHAR(500) NOT NULL,
    settlement_type VARCHAR(50) NOT NULL CHECK (
        settlement_type IN ('CASHLESS_GARAGE_REPAIR', 'BILL_REIMBURSEMENT', 'REPAIR_COSTS', 'REPLACEMENT_VALUE_OF_LOST_ITEMS')
    ),
    director_name VARCHAR(150) NOT NULL,
    director_email VARCHAR(255) NOT NULL,
    claim_adjuster_name VARCHAR(150) NOT NULL,
    claim_adjuster_email VARCHAR(255) NOT NULL,
    estimated_total_repair_costs NUMERIC(15, 2) NOT NULL CHECK (estimated_total_repair_costs >= 0),
    total_insured_sum NUMERIC(15, 2) NOT NULL CHECK (total_insured_sum >= 0),
    partner_repair_company VARCHAR(200) NOT NULL,
    repair_contact_name VARCHAR(150) NOT NULL,
    repair_contact_number VARCHAR(40) NOT NULL,
    repair_contact_email VARCHAR(255) NOT NULL,
    repair_company_full_address VARCHAR(500) NOT NULL,
    status VARCHAR(40) NOT NULL CHECK (
        status IN (
            'SUBMITTED',
            'PENDING_DIRECTOR_APPROVAL',
            'PENDING_FINANCE_APPROVAL',
            'DENIED',
            'CUSTOMER_CLAIM_PENDING',
            'CUSTOMER_CLAIM_SUCCESSFUL'
        )
    ),
    denial_reason VARCHAR(500),
    rejection_comment VARCHAR(2000),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE claim_documents (
    id UUID PRIMARY KEY,
    claim_id UUID NOT NULL REFERENCES claims(id) ON DELETE CASCADE,
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(150) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes >= 0),
    storage_uri VARCHAR(1000) NOT NULL,
    console_url VARCHAR(1000) NOT NULL,
    uploaded_by_user_id UUID NOT NULL REFERENCES user_accounts(id),
    uploaded_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE claim_events (
    id UUID PRIMARY KEY,
    claim_id UUID NOT NULL REFERENCES claims(id) ON DELETE CASCADE,
    from_status VARCHAR(40) CHECK (
        from_status IS NULL OR from_status IN (
            'SUBMITTED',
            'PENDING_DIRECTOR_APPROVAL',
            'PENDING_FINANCE_APPROVAL',
            'DENIED',
            'CUSTOMER_CLAIM_PENDING',
            'CUSTOMER_CLAIM_SUCCESSFUL'
        )
    ),
    to_status VARCHAR(40) NOT NULL CHECK (
        to_status IN (
            'SUBMITTED',
            'PENDING_DIRECTOR_APPROVAL',
            'PENDING_FINANCE_APPROVAL',
            'DENIED',
            'CUSTOMER_CLAIM_PENDING',
            'CUSTOMER_CLAIM_SUCCESSFUL'
        )
    ),
    actor_user_id UUID NOT NULL REFERENCES user_accounts(id),
    workflow_role_acted VARCHAR(40) NOT NULL CHECK (
        workflow_role_acted IN (
            'SUBMITTER',
            'ADJUSTER',
            'DIRECTOR',
            'FINANCE',
            'PARTNER_REPAIRER',
            'ADMIN_OVERRIDE',
            'SYSTEM'
        )
    ),
    action VARCHAR(100) NOT NULL,
    comment VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_policies_market ON policies (market);
CREATE INDEX idx_claims_owner_status ON claims (owner_user_id, status);
CREATE INDEX idx_claims_owner_created ON claims (owner_user_id, created_at DESC);
CREATE INDEX idx_claims_owner_asset ON claims (owner_user_id, claiming_asset);
CREATE INDEX idx_claims_owner_adjuster ON claims (owner_user_id, claim_adjuster_email);
CREATE INDEX idx_claims_policy ON claims (policy_id);
CREATE INDEX idx_claims_claimant ON claims (claimant_id);
CREATE INDEX idx_claim_documents_claim_id ON claim_documents (claim_id, uploaded_at DESC);
CREATE INDEX idx_claim_events_claim_id ON claim_events (claim_id, created_at ASC);

CREATE OR REPLACE FUNCTION prevent_claim_event_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'claim_events is an immutable append-only audit log';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_claim_events_no_update
    BEFORE UPDATE ON claim_events
    FOR EACH ROW
    EXECUTE FUNCTION prevent_claim_event_mutation();
