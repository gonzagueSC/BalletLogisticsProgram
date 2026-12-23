-- Season registration: families register each dancer for the coming season in the portal, between its opening and
-- closing dates, once the season's forms are signed. An optional fee per dancer (capped per family) is charged on
-- registering. Staff see who hasn't registered and send reminders; nothing is removed by itself.
create table seasons (
    id               bigint generated always as identity primary key,
    studio_id        bigint not null references studios (id),
    name             text not null check (length(name) between 1 and 100),
    starts           date not null,
    ends             date not null,
    opens            date not null,
    closes           date not null,
    levels           text not null default '',   -- level names, one per line; none: every level
    forms            text not null default '',   -- form IDs, one per line
    fee_cents        bigint not null default 0 check (fee_cents between 0 and 100000000),
    family_cap_cents bigint check (family_cap_cents between 1 and 100000000),
    created          timestamptz not null default now(),
    check (ends >= starts and closes >= opens)
);
create index seasons_studio on seasons (studio_id, opens);

create table season_registrations (
    studio_id     bigint not null references studios (id),
    season        bigint not null references seasons (id),
    student_id    text not null,
    family_id     bigint not null,
    cents         bigint not null,       -- the fee charged (after the family cap)
    entry         text,                  -- the tuition entry of the fee, if any
    registered_by text not null,         -- the portal account
    at            timestamptz not null default now(),
    primary key (studio_id, season, student_id)
);
