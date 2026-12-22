-- A closure notice sent with a message to everyone: shown in the portal and on the kiosk until its last day.
create table closures (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    notice     text not null check (length(notice) between 1 and 300),
    until      date not null,
    created_by text not null,
    created    timestamptz not null default now()
);
create index closures_studio on closures (studio_id, until);
