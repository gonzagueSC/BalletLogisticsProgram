-- Costume fittings, scheduled by staff with Costumes for a production's role: the whole role (cast and covers) or the
-- dancers chosen. Each dancer gets an outcome (fits, needs alterations, ready) and notes; the history stays. Families
-- get an email with the date and time; fittings show on the schedule in a column of their own.
create table fittings (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    production  text not null,
    role        text not null,
    day         date not null,
    starts      time not null,
    ends        time not null,
    room        text not null default '' check (length(room) <= 60),
    seamstress  text not null default '' check (length(seamstress) <= 100),
    notes       text not null default '' check (length(notes) <= 500),
    created_by  text not null,
    created     timestamptz not null default now(),
    check (ends > starts)
);
create index fittings_day on fittings (studio_id, day);

create table fitting_dancers (
    studio_id   bigint not null references studios (id),
    fitting_id  bigint not null references fittings (id) on delete cascade,
    student_id  text not null,
    outcome     text check (outcome in ('Fits', 'Needs alterations', 'Ready')),
    notes       text not null default '' check (length(notes) <= 300),
    primary key (studio_id, fitting_id, student_id)
);
