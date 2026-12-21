-- Two-step sign-in: a code from an authenticator app after the password.
-- secret: the app's shared secret, sealed with the studio's key; backup_codes: SHA-256 of the unused one-time codes;
-- last_step: the newest 30-second step accepted, so a code can't be used twice.
create table two_step (
    studio_id    bigint not null references studios (id),
    admin_id     text   not null,
    secret       bytea  not null,
    backup_codes text[] not null,
    last_step    bigint not null default 0,
    enabled      timestamptz not null default now(),
    primary key (studio_id, admin_id)
);

-- Browsers that may skip the code for 30 days: the SHA-256 of a random token kept in a cookie.
create table two_step_devices (
    token_hash text primary key,
    studio_id  bigint not null references studios (id),
    admin_id   text   not null,
    expires    timestamptz not null
);
create index two_step_devices_admin on two_step_devices (studio_id, admin_id);

-- The operator's own two-step (one operator): the secret sealed with the master key.
create table operator_two_step (
    id           smallint primary key default 1 check (id = 1),
    secret       bytea  not null,
    backup_codes text[] not null,
    last_step    bigint not null default 0
);
