-- Summer intensives: a program of their own (dates, levels, sessions, a price or a price per level). Dancers apply on a
-- public link, by video link or for the in-person audition, paying the application fee by card. Applications are the
-- intensive's audition's dancers (numbered, judged with the same rubric pages); the studio accepts, waitlists or
-- declines each with an email and a PDF letter, and places accepted dancers in levels. An accepted dancer becomes a
-- student of the studio (status "Intensive") with a portal account, and the price goes on their balance.
create table intensives (
    id               bigint generated always as identity primary key,
    studio_id        bigint not null references studios (id),
    name             text not null,
    starts           date,
    ends             date,
    apply_by         text not null default 'either' check (apply_by in ('video', 'in_person', 'either')),
    application_fee  bigint not null default 0 check (application_fee >= 0),
    price            bigint not null default 0 check (price >= 0),
    deposit          bigint not null default 0 check (deposit >= 0),   -- named in the acceptance letter
    details          text not null default '',
    open             boolean not null default true,
    audition_id      bigint not null references show_auditions (id) on delete cascade
);

create table intensive_levels (
    studio_id     bigint not null references studios (id),
    intensive_id  bigint not null references intensives (id) on delete cascade,
    name          text not null,
    price         bigint check (price >= 0),        -- null: the intensive's price
    capacity      integer check (capacity > 0),
    seq           bigint generated always as identity,  -- the order added: most advanced first
    primary key (intensive_id, name)
);

create table intensive_sessions (
    id            bigint generated always as identity primary key,
    studio_id     bigint not null references studios (id),
    intensive_id  bigint not null references intensives (id) on delete cascade,
    level         text,                              -- null: every level
    day           date not null,
    time          text not null default '',          -- "9:00 AM – 12:00 PM"
    title         text not null
);

create table intensive_applications (
    auditioner_id  bigint primary key references auditioners (id) on delete cascade,
    studio_id      bigint not null references studios (id),
    intensive_id   bigint not null references intensives (id) on delete cascade,
    first_name     bytea not null,                   -- sealed, like everything personal below
    last_name      bytea not null,
    birth          bytea not null,                   -- ISO date
    parent_name    bytea,
    experience     bytea,
    how            text not null check (how in ('video', 'in_person')),
    decision       text check (decision in ('accepted', 'waitlisted', 'declined')),
    level          text,
    decided_by     text,
    decided        timestamptz,
    student_id     text,                             -- the student made on acceptance
    charged        boolean not null default false    -- the price went on their balance (once)
);
