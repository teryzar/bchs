CREATE TABLE app_user (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    login         text    NOT NULL UNIQUE,
    password_hash text    NOT NULL,
    operator      boolean NOT NULL DEFAULT false,
    admin         boolean NOT NULL DEFAULT false,
    enabled       boolean NOT NULL DEFAULT true
);

CREATE TABLE audit_log (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at         timestamptz NOT NULL DEFAULT now(),
    user_login text        NOT NULL,
    action     text        NOT NULL,
    person_id  bigint,
    day        date,
    old_value  text,
    new_value  text
);
CREATE INDEX audit_log_person_day_idx ON audit_log (person_id, day);
