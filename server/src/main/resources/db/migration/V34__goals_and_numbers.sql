-- Goals the director sets (a number to reach by a date), the studio's active-student count by day (so Today can show the
-- change against last month), and directors who turned the weekly email off.
create table goals (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    kind        text not null check (kind in ('students', 'revenue', 'retention', 'trials', 'fill', 'tickets')),
    production  text,               -- for 'tickets': which show
    target      numeric not null,   -- in the kind's unit: a count, cents, or a percent (0-100)
    start_value numeric not null,   -- where it stood when the goal was set, for the progress bar
    starts      date not null,
    ends        date not null check (ends > starts)
);
create index goals_studio on goals (studio_id);

create table studio_numbers (
    studio_id       bigint not null references studios (id),
    day             date not null,
    active_students integer not null,
    primary key (studio_id, day)
);

create table weekly_email_off (
    studio_id bigint not null references studios (id),
    admin_id  text not null,
    primary key (studio_id, admin_id)
);
