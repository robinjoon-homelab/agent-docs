CREATE TABLE lifecycle_definitions (
    id UUID PRIMARY KEY,
    space_id UUID REFERENCES spaces (id),
    definition_name TEXT NOT NULL,
    version INT NOT NULL CHECK (version > 0),
    start_state_id UUID NOT NULL
);

CREATE INDEX ix_lifecycle_definitions_space ON lifecycle_definitions (space_id);

CREATE TABLE lifecycle_states (
    id UUID PRIMARY KEY,
    definition_id UUID NOT NULL REFERENCES lifecycle_definitions (id),
    state_position INT NOT NULL CHECK (state_position >= 0),
    state_name TEXT NOT NULL,
    state_meaning TEXT NOT NULL,
    UNIQUE (definition_id, id)
);

CREATE TABLE lifecycle_assignments (
    document_id UUID PRIMARY KEY REFERENCES documents (id) ON DELETE CASCADE,
    definition_id UUID NOT NULL,
    state_id UUID NOT NULL,
    version INT NOT NULL CHECK (version > 0),
    FOREIGN KEY (definition_id, state_id) REFERENCES lifecycle_states (definition_id, id)
);

CREATE INDEX ix_lifecycle_assignments_state ON lifecycle_assignments (definition_id, state_id);

CREATE TABLE lifecycle_write_results (
    writer VARCHAR(60) NOT NULL,
    operation_id VARCHAR(100) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (writer, operation_id),
    FOREIGN KEY (writer, operation_id) REFERENCES write_operations (writer, operation_id) ON DELETE CASCADE
);

-- The product example is available in every visible space as a read-only source for a saved copy.
INSERT INTO lifecycle_definitions (id, space_id, definition_name, version, start_state_id)
VALUES ('2bfef01b-a5f9-4cc9-a586-8e5d2cda1801', NULL, '자료 읽기', 1, '7a800076-4571-49e4-9ae0-59f63cfc9c01');

INSERT INTO lifecycle_states (id, definition_id, state_position, state_name, state_meaning)
VALUES
    ('7a800076-4571-49e4-9ae0-59f63cfc9c01', '2bfef01b-a5f9-4cc9-a586-8e5d2cda1801', 0, '질문 수집', '읽기 전에 확인할 질문을 모읍니다.'),
    ('7a800076-4571-49e4-9ae0-59f63cfc9c02', '2bfef01b-a5f9-4cc9-a586-8e5d2cda1801', 1, '자료 대조', '읽은 자료에서 질문의 근거를 찾아 비교합니다.');
