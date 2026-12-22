-- Campuses (buildings). A studio's first campus is made, named after the studio, the first time one is needed; each
-- one past the first adds to the PointeHQ bill. Rooms (the Studios list in Settings) belong to a campus through
-- room_campuses; a room with no row is in the first campus.
create table campuses (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    name        text not null check (length(name) between 1 and 60),
    created     timestamptz not null default now()
);
create unique index campuses_name on campuses (studio_id, lower(name));

create table room_campuses (
    studio_id   bigint not null references studios (id),
    room        text not null,
    campus_id   bigint not null references campuses (id),
    primary key (studio_id, room)
);

-- Storage locations (stock and costumes; inside a campus or outside, as a rented unit) and meeting areas (fittings,
-- meetings with teachers; always in a campus).
create table locations (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    kind        text not null check (kind in ('storage', 'meeting')),
    name        text not null check (length(name) between 1 and 60),
    campus_id   bigint references campuses (id),
    check (kind = 'storage' or campus_id is not null)
);
create unique index locations_name on locations (studio_id, kind, lower(name));

-- Minutes to get from one campus to another (either way), typed once per pair; a teacher booked at two campuses with
-- less time between is warned about.
create table travel_times (
    studio_id   bigint not null references studios (id),
    a           bigint not null references campuses (id) on delete cascade,
    b           bigint not null references campuses (id) on delete cascade,
    minutes     int not null check (minutes between 0 and 600),
    primary key (studio_id, a, b),
    check (a < b)
);

-- A kiosk at one campus shows only that campus's classes; no row shows everything.
create table kiosk_campuses (
    studio_id   bigint not null references studios (id),
    kiosk       text not null,
    campus_id   bigint not null references campuses (id),
    primary key (studio_id, kiosk)
);
