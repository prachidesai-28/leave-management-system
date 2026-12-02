-- Module: platform.identity / platform.audit / platform.notifications / platform.events / platform.modules
-- Version range V1_x is owned by the platform core.

CREATE TABLE organization (
    id            UUID PRIMARY KEY,
    name          VARCHAR(200) NOT NULL,
    slug          VARCHAR(80)  NOT NULL UNIQUE,
    timezone      VARCHAR(64)  NOT NULL DEFAULT 'UTC',
    working_days  VARCHAR(40)  NOT NULL DEFAULT 'MONDAY,TUESDAY,WEDNESDAY,THURSDAY,FRIDAY',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version       BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE app_user (
    id                  UUID PRIMARY KEY,
    organization_id     UUID         NOT NULL REFERENCES organization(id),
    email               VARCHAR(254) NOT NULL,
    password_hash       VARCHAR(100) NOT NULL,
    display_name        VARCHAR(200) NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISABLED')),
    failed_login_count  INT          NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    last_login_at       TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_app_user_email ON app_user (lower(email));
CREATE INDEX ix_app_user_org ON app_user (organization_id);

CREATE TABLE role (
    code         VARCHAR(50)  PRIMARY KEY,
    name         VARCHAR(100) NOT NULL,
    description  VARCHAR(500)
);

-- Permissions are registered by modules at startup (see ModuleRegistryService).
CREATE TABLE permission (
    code         VARCHAR(100) PRIMARY KEY,
    module_id    VARCHAR(100) NOT NULL,
    description  VARCHAR(500) NOT NULL,
    sensitive    BOOLEAN      NOT NULL DEFAULT FALSE
);

CREATE TABLE role_permission (
    role_code        VARCHAR(50)  NOT NULL REFERENCES role(code),
    permission_code  VARCHAR(100) NOT NULL,
    PRIMARY KEY (role_code, permission_code)
);

CREATE TABLE user_role (
    user_id    UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    role_code  VARCHAR(50) NOT NULL REFERENCES role(code),
    granted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    granted_by UUID,
    PRIMARY KEY (user_id, role_code)
);

CREATE TABLE refresh_token (
    id           UUID PRIMARY KEY,
    user_id      UUID         NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    family_id    UUID         NOT NULL,
    token_hash   VARCHAR(64)  NOT NULL UNIQUE,
    expires_at   TIMESTAMPTZ  NOT NULL,
    revoked_at   TIMESTAMPTZ,
    replaced_by  UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    user_agent   VARCHAR(300)
);
CREATE INDEX ix_refresh_token_family ON refresh_token (family_id);
CREATE INDEX ix_refresh_token_user ON refresh_token (user_id);

CREATE TABLE audit_log (
    id               UUID PRIMARY KEY,
    organization_id  UUID,
    actor_user_id    UUID,
    actor_type       VARCHAR(20)  NOT NULL CHECK (actor_type IN ('USER','SYSTEM','AI_ASSISTED')),
    action           VARCHAR(100) NOT NULL,
    resource_type    VARCHAR(100),
    resource_id      VARCHAR(100),
    details          JSONB,
    correlation_id   VARCHAR(64),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_org_time ON audit_log (organization_id, created_at DESC);
CREATE INDEX ix_audit_resource ON audit_log (resource_type, resource_id);

CREATE TABLE notification (
    id                 UUID PRIMARY KEY,
    organization_id    UUID         NOT NULL REFERENCES organization(id),
    recipient_user_id  UUID         NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    template_key       VARCHAR(100) NOT NULL,
    title              VARCHAR(300) NOT NULL,
    body               TEXT         NOT NULL,
    link               VARCHAR(500),
    dedupe_key         VARCHAR(200) UNIQUE,
    read_at            TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_notification_recipient ON notification (recipient_user_id, created_at DESC);

CREATE TABLE notification_delivery (
    id               UUID PRIMARY KEY,
    notification_id  UUID         NOT NULL REFERENCES notification(id) ON DELETE CASCADE,
    channel          VARCHAR(30)  NOT NULL,
    status           VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING','DELIVERED','FAILED','DEAD')),
    attempts         INT          NOT NULL DEFAULT 0,
    last_error       VARCHAR(500),
    next_attempt_at  TIMESTAMPTZ,
    delivered_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_notification_delivery_due ON notification_delivery (status, next_attempt_at);

-- Transactional outbox for domain events.
CREATE TABLE event_outbox (
    id               UUID PRIMARY KEY,
    organization_id  UUID,
    event_type       VARCHAR(100) NOT NULL,
    event_version    INT          NOT NULL,
    source_module    VARCHAR(100) NOT NULL,
    aggregate_type   VARCHAR(100) NOT NULL,
    aggregate_id     VARCHAR(100) NOT NULL,
    payload          JSONB        NOT NULL,
    correlation_id   VARCHAR(64),
    occurred_at      TIMESTAMPTZ  NOT NULL,
    fanned_out_at    TIMESTAMPTZ
);
CREATE INDEX ix_outbox_pending ON event_outbox (occurred_at) WHERE fanned_out_at IS NULL;
CREATE INDEX ix_outbox_type ON event_outbox (event_type, occurred_at DESC);

CREATE TABLE event_delivery (
    id               UUID PRIMARY KEY,
    event_id         UUID         NOT NULL REFERENCES event_outbox(id) ON DELETE CASCADE,
    consumer_id      VARCHAR(150) NOT NULL,
    status           VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING','DELIVERED','FAILED','DEAD','SKIPPED')),
    attempts         INT          NOT NULL DEFAULT 0,
    last_error       VARCHAR(500),
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    delivered_at     TIMESTAMPTZ,
    UNIQUE (event_id, consumer_id)
);
CREATE INDEX ix_event_delivery_due ON event_delivery (status, next_attempt_at);

CREATE TABLE module_registration (
    module_id       VARCHAR(100) PRIMARY KEY,
    name            VARCHAR(200) NOT NULL,
    version         VARCHAR(40)  NOT NULL,
    api_version     VARCHAR(20)  NOT NULL,
    description     VARCHAR(1000),
    kind            VARCHAR(20)  NOT NULL CHECK (kind IN ('CORE','BUSINESS','EXAMPLE','PLANNED')),
    status          VARCHAR(20)  NOT NULL CHECK (status IN ('ACTIVE','INACTIVE','FAILED','PLANNED')),
    installed_at    TIMESTAMPTZ,
    activated_at    TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    failure_reason  VARCHAR(1000),
    version_lock    BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE module_dependency (
    module_id      VARCHAR(100) NOT NULL REFERENCES module_registration(module_id) ON DELETE CASCADE,
    depends_on     VARCHAR(100) NOT NULL,
    version_range  VARCHAR(40)  NOT NULL,
    PRIMARY KEY (module_id, depends_on)
);

CREATE TABLE integration_configuration (
    id                     UUID PRIMARY KEY,
    organization_id        UUID          NOT NULL REFERENCES organization(id),
    connector_type         VARCHAR(60)   NOT NULL,
    name                   VARCHAR(150)  NOT NULL,
    base_url               VARCHAR(500),
    enabled                BOOLEAN       NOT NULL DEFAULT FALSE,
    credentials_ciphertext TEXT,
    webhook_secret_ciphertext TEXT,
    settings               JSONB         NOT NULL DEFAULT '{}'::jsonb,
    timeout_ms             INT           NOT NULL DEFAULT 5000,
    max_retries            INT           NOT NULL DEFAULT 2,
    rate_limit_per_minute  INT           NOT NULL DEFAULT 30,
    last_test_status       VARCHAR(20),
    last_test_at           TIMESTAMPTZ,
    last_error             VARCHAR(500),
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version                BIGINT        NOT NULL DEFAULT 0,
    UNIQUE (organization_id, name)
);

CREATE TABLE integration_event_log (
    id              UUID PRIMARY KEY,
    integration_id  UUID         NOT NULL REFERENCES integration_configuration(id) ON DELETE CASCADE,
    direction       VARCHAR(10)  NOT NULL CHECK (direction IN ('OUTBOUND','INBOUND')),
    status          VARCHAR(20)  NOT NULL,
    summary         VARCHAR(500) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_integration_log ON integration_event_log (integration_id, created_at DESC);

-- Default role definitions. Role->permission grants are seeded here; permission rows are
-- registered by each module descriptor at startup.
INSERT INTO role (code, name, description) VALUES
 ('EMPLOYEE', 'Employee', 'Self-service leave and profile access'),
 ('MANAGER', 'Manager', 'Reviews and decides leave for their reporting line'),
 ('HR_ADMIN', 'HR Administrator', 'Routine HR administration for the organization'),
 ('PLATFORM_ADMIN', 'Platform Administrator', 'Platform settings, modules, integrations and AI providers');

INSERT INTO role_permission (role_code, permission_code) VALUES
 ('EMPLOYEE','leave.self'),
 ('EMPLOYEE','ai.assistant.use'),
 ('EMPLOYEE','notification.self'),
 ('MANAGER','leave.team.read'),
 ('MANAGER','leave.team.decide'),
 ('MANAGER','leave.calendar.team'),
 ('MANAGER','leave.report.team'),
 ('MANAGER','employee.team.read'),
 ('HR_ADMIN','employee.org.read'),
 ('HR_ADMIN','employee.manage'),
 ('HR_ADMIN','leave.org.read'),
 ('HR_ADMIN','leave.org.decide'),
 ('HR_ADMIN','leave.calendar.org'),
 ('HR_ADMIN','leave.report.org'),
 ('HR_ADMIN','leave.report.export'),
 ('HR_ADMIN','leave.config.manage'),
 ('HR_ADMIN','leave.balance.adjust'),
 ('HR_ADMIN','leave.exception.manage'),
 ('HR_ADMIN','leave.medical.read'),
 ('HR_ADMIN','audit.read'),
 ('HR_ADMIN','ai.hr.tools'),
 ('HR_ADMIN','ai.action.confirm'),
 ('HR_ADMIN','ai.features.manage'),
 ('HR_ADMIN','ai.usage.read'),
 ('HR_ADMIN','notification.send'),
 ('PLATFORM_ADMIN','module.manage'),
 ('PLATFORM_ADMIN','integration.manage'),
 ('PLATFORM_ADMIN','ai.provider.manage'),
 ('PLATFORM_ADMIN','ai.usage.read'),
 ('PLATFORM_ADMIN','platform.health.read'),
 ('PLATFORM_ADMIN','platform.users.manage'),
 ('PLATFORM_ADMIN','audit.read');
