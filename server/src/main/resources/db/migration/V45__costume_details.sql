-- Costume pieces in detail (the pieces themselves, with type and measurements, stay in the studio's costume list):
-- description, condition, the original ballet, a suggested damage fee, color + material pairs, tags, sets of pieces,
-- alterations, check-outs and rentals (in from others, or out to them, with dates that block use).
create table costume_lists (
    studio_id  bigint not null references studios (id),
    kind       text not null check (kind in ('color', 'material', 'ballet')),
    name       text not null check (length(name) between 1 and 60)
);
create unique index costume_lists_once on costume_lists (studio_id, kind, lower(name));

create table costume_pieces (
    studio_id    bigint not null references studios (id),
    piece        text not null,
    description  text not null default '' check (length(description) <= 300),
    ballet       text,
    condition    text not null default 'Good' check (condition in ('New', 'Good', 'Worn', 'Needs repair', 'Retired')),
    damage_cents bigint check (damage_cents between 0 and 100000000),   -- suggested damage fee
    primary key (studio_id, piece)
);

create table costume_colors (
    studio_id  bigint not null references studios (id),
    piece      text not null,
    color      text not null,
    material   text not null,
    primary key (studio_id, piece, color, material)
);

create table costume_tags (
    studio_id  bigint not null references studios (id),
    piece      text not null,
    tag        text not null check (length(tag) between 1 and 40)
);
create unique index costume_tags_once on costume_tags (studio_id, piece, lower(tag));

create table costume_sets (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    name       text not null check (length(name) between 1 and 100)
);
create unique index costume_sets_once on costume_sets (studio_id, lower(name));

create table costume_set_pieces (
    studio_id  bigint not null references studios (id),
    set_id     bigint not null references costume_sets (id) on delete cascade,
    piece      text not null,
    primary key (studio_id, set_id, piece)
);

create table costume_alterations (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    piece      text not null,
    what       text not null check (length(what) between 1 and 300),
    changes    text not null default '',       -- "Waist: 24 → 25", the old value kept
    done_by    text not null check (length(done_by) between 1 and 100),
    finished   date,
    created    timestamptz not null default now()
);

create table costume_checkouts (
    id               bigint generated always as identity primary key,
    studio_id        bigint not null references studios (id),
    piece            text not null,
    student_id       text,                     -- a dancer, or nobody for a loose check-out (taken_by says who)
    taken_by         text not null check (length(taken_by) between 1 and 100),
    out_on           date not null,
    due_on           date not null,
    returned_on      date,
    return_condition text check (return_condition in ('New', 'Good', 'Worn', 'Needs repair', 'Retired')),
    damage_cents     bigint check (damage_cents between 0 and 100000000),
    damage_entry     text,                     -- the tuition entry of the damage fee
    created_by       text not null,
    check (due_on >= out_on)
);
create unique index costume_checkouts_open on costume_checkouts (studio_id, piece) where returned_on is null;

create table costume_rentals (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    piece       text not null,
    direction   text not null check (direction in ('in', 'out')),
    party       text not null check (length(party) between 1 and 100),   -- rented from, or rented to
    cents       bigint not null default 0 check (cents between 0 and 100000000),
    starts      date not null,
    due         date not null,
    returned    date,
    check (due >= starts)
);
