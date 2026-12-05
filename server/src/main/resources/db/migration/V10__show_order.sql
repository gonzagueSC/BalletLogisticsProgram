-- The recital wizard: a production's show in order. A piece is one dance or scene (or the intermission) holding some of
-- the production's roles; long_enough marks a piece long enough for a full quick change during it; a pinned piece keeps
-- its place when the others are dragged around. Productions are known by name, as on the desktop.
create table show_pieces (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    production   text not null,
    position     integer not null,
    name         text not null,
    intermission boolean not null default false,
    long_enough  boolean not null default false,
    pinned       boolean not null default false
);
create index show_pieces_production on show_pieces (studio_id, production, position);

create table piece_roles (
    studio_id  bigint not null references studios (id),
    piece_id   bigint not null references show_pieces (id) on delete cascade,
    role       text not null,
    primary key (piece_id, role)
);

-- N: fewer pieces than this between a dancer's two appearances (in different costumes) is a tight quick change.
create table show_settings (
    studio_id   bigint not null references studios (id),
    production  text not null,
    gap         integer not null default 2 check (gap between 0 and 20),
    primary key (studio_id, production)
);

-- A tight quick change the director decided is fine (say, the dancer leaves the earlier piece before it ends).
create table quick_change_overrides (
    studio_id   bigint not null references studios (id),
    production  text not null,
    student_id  text not null,
    from_piece  bigint not null references show_pieces (id) on delete cascade,
    to_piece    bigint not null references show_pieces (id) on delete cascade,
    by_admin    text not null,
    at          timestamptz not null default now(),
    primary key (studio_id, production, student_id, from_piece, to_piece)
);
