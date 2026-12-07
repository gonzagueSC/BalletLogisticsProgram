-- One-time links for staff accounts, sent by email: an invite to become an admin (the person chooses their username,
-- name and password) and a password reset. Only a hash of each link's secret is kept; a link expires and works once.
-- (Parents' links use their account's own sign-up link, as before.)
create table account_links (
    token_hash  text primary key,                    -- sha256 of the secret in the link
    studio_id   bigint not null references studios (id),
    kind        text not null check (kind in ('admin-invite', 'admin-reset')),
    admin_id    text,                                -- a reset: whose password
    email       bytea,                               -- an invite: the address, sealed
    role_id     text,                                -- an invite: the role they get
    made_by     text,                                -- the admin who invited
    expires     timestamptz not null,
    used        timestamptz
);
create index account_links_studio on account_links (studio_id);
