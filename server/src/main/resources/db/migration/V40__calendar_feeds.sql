-- A secret calendar link per parent ('parent:<id>') or staff member ('admin:<id>'). The hash finds it; the link
-- itself is sealed with the studio's key so its page can show it again. Resetting replaces both.
create table calendar_feeds (
    studio_id   bigint not null references studios (id),
    owner       text not null,
    token_hash  text not null unique,
    token       bytea not null,
    created     timestamptz not null default now(),
    primary key (studio_id, owner)
);
