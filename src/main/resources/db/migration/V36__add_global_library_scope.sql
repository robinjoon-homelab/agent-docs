ALTER TABLE document_templates ALTER COLUMN space_id DROP NOT NULL;
ALTER TABLE template_save_results ALTER COLUMN space_id DROP NOT NULL;

-- All V35 definitions without a space were built-in examples.
ALTER TABLE lifecycle_definitions ADD COLUMN built_in BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE lifecycle_definitions SET built_in = TRUE WHERE space_id IS NULL;
ALTER TABLE lifecycle_definitions ADD CONSTRAINT ck_lifecycle_builtin_global CHECK (NOT built_in OR space_id IS NULL);

ALTER TABLE connections ADD COLUMN manage_global_library BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE authorization_requests ADD COLUMN manage_global_library BOOLEAN NOT NULL DEFAULT FALSE;
