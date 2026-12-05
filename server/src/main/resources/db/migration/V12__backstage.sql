-- Backstage. A venue's dressing rooms (kept with the venue for its next show), each with a recommended capacity.
create table dressing_rooms (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    venue_id   bigint not null references venues (id) on delete cascade,
    name       text not null,
    capacity   integer check (capacity > 0)
);

-- Who's where for a show: dancers in a dressing room (they count toward its capacity), volunteers in one or in general
-- backstage (room null; volunteers never count, they don't need a seat).
create table dressing_assignments (
    studio_id   bigint not null references studios (id),
    production  text not null,
    kind        text not null check (kind in ('dancer', 'volunteer')),
    person      text not null,
    room_id     bigint references dressing_rooms (id) on delete cascade,
    primary key (studio_id, production, kind, person),
    check (kind = 'volunteer' or room_id is not null)
);

-- The piece on stage now, per performance, moved along by whoever runs backstage.
create table backstage_now (
    studio_id    bigint not null references studios (id),
    production   text not null,
    performance  text not null,
    position     integer not null default 0 check (position >= 0),
    primary key (studio_id, production, performance)
);
