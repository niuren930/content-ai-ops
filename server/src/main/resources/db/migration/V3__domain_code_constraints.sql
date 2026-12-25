UPDATE membership
SET role_code = upper(trim(role_code))
WHERE role_code IS NOT NULL;

UPDATE asset
SET status = upper(trim(status))
WHERE status IS NOT NULL;

ALTER TABLE membership
    ADD CONSTRAINT membership_role_code_check
    CHECK (role_code IN ('OWNER', 'ADMIN', 'OPERATOR', 'PRODUCER', 'REVIEWER', 'VIEWER')) NOT VALID;

ALTER TABLE asset
    ADD CONSTRAINT asset_status_check
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'WITHDRAWN')) NOT VALID;
