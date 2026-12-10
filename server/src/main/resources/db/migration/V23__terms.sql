-- Terms: the studio's own periods, like "Fall 2026: Sep 1 - Dec 19". Strikes reset each term and report cards are
-- written per term. Independent of tuition cycles and schedule seasons (copying the schedule can create one).
create table terms (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    name       text not null,
    first_day  date not null,
    last_day   date not null check (last_day >= first_day),
    unique (studio_id, name)
);
