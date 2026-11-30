-- Studios, and each studio's data as documents: one row per file of the desktop app's data layout, so the same rules,
-- migrations and importer work unchanged. Never edit an applied migration; add V2__..., V3__... instead.

create table studios (
    id         bigint generated always as identity primary key,
    subdomain  text not null unique check (subdomain ~ '^[a-z0-9]([a-z0-9-]{0,38}[a-z0-9])?$'),
    name       text not null default '',
    -- importing: being loaded, not served yet; suspended: kept but not served (unpaid, closed)
    status     text not null default 'importing' check (status in ('importing', 'active', 'suspended')),
    created    timestamptz not null default now()
);

create table documents (
    studio_id  bigint not null references studios (id),
    -- the path inside the studio's data, like Data/.AdminDetails/bookings; "C" collation so prefix searches use the index
    path       text collate "C" not null check (path <> '' and path not like '/%' and path not like '%..%'),
    content    text not null,
    version    bigint not null default 1,
    updated    timestamptz not null default now(),
    primary key (studio_id, path)
);
