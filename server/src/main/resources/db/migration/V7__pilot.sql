-- The pilot: problems and ideas people report from inside a studio, and the server's own errors, both read on the
-- operator's page (/ops). A report's text is sealed with its studio's key; it records the role (admin or parent) and
-- the page, never who. Errors keep only what went wrong and where (never exception messages, which can carry data),
-- with repeats counted on one row.

create table reports (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    kind       text not null check (kind in ('problem', 'idea')),
    role       text not null check (role in ('admin', 'parent')),
    page       text not null check (length(page) <= 200),
    message    bytea not null,
    created    timestamptz not null default now(),
    done       timestamptz
);
create index reports_open on reports (created desc) where done is null;

create table server_errors (
    id       bigint generated always as identity primary key,
    what     text not null check (length(what) <= 300),
    first_at timestamptz not null default now(),
    last_at  timestamptz not null default now(),
    count    integer not null default 1
);
create index server_errors_what on server_errors (what, last_at desc);
