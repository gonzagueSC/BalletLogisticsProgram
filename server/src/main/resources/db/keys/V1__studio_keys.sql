-- Each studio's data key, encrypted with the master key. This database lives apart from the studios' one and keeps
-- only short-lived backups, so a deleted studio's key (and with it every copy of its data) is gone for good once they
-- expire. studio_id is studios.id in the other database.
create table studio_keys (
    studio_id bigint primary key,
    wrapped   bytea not null,
    created   timestamptz not null default now()
);
