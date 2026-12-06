-- Space UUIDs refer to Workspace. Template bodies use the native editor's block encoding.
CREATE TABLE document_templates (
    id UUID PRIMARY KEY,
    space_id UUID NOT NULL REFERENCES spaces (id),
    template_version INT NOT NULL CHECK (template_version >= 1),
    template_name VARCHAR(198) NOT NULL,
    body TEXT NOT NULL
);

CREATE INDEX ix_document_templates_space_name ON document_templates (space_id, template_name, id);

-- The shared write journal points to this result by template ID and version.
CREATE TABLE template_save_results (
    template_id UUID NOT NULL REFERENCES document_templates (id),
    space_id UUID NOT NULL,
    template_version INT NOT NULL CHECK (template_version >= 1),
    template_name VARCHAR(198) NOT NULL,
    body TEXT NOT NULL,
    PRIMARY KEY (template_id, template_version)
);

-- Document transfers use both indexes to keep originals in the template's space.
CREATE TABLE template_asset_references (
    template_id UUID NOT NULL REFERENCES document_templates (id) ON DELETE CASCADE,
    asset_id UUID NOT NULL REFERENCES assets (id),
    PRIMARY KEY (template_id, asset_id)
);

CREATE INDEX ix_template_asset_references_asset ON template_asset_references (asset_id);

CREATE TABLE template_saved_asset_references (
    template_id UUID NOT NULL,
    template_version INT NOT NULL,
    asset_id UUID NOT NULL REFERENCES assets (id),
    PRIMARY KEY (template_id, template_version, asset_id),
    CONSTRAINT fk_template_saved_asset_references_result FOREIGN KEY (template_id, template_version)
        REFERENCES template_save_results (template_id, template_version) ON DELETE CASCADE
);

CREATE INDEX ix_template_saved_asset_references_asset ON template_saved_asset_references (asset_id);
