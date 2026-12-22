-- A substitute asked for one class on one day. The class's day change holds who teaches; this keeps who was asked,
-- by whom, and a decline's reason (kept for the studio and, later, payroll).
create table substitutes (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    class_name  text not null,
    day         date not null,
    teacher     text not null,   -- the substitute, as the studio's teacher list names them
    usual       text not null,   -- the class's teachers that day before the substitute
    status      text not null default 'asked' check (status in ('asked', 'declined', 'replaced')),
    reason      text check (length(reason) <= 500),
    asked_by    text not null,   -- the admin's ID
    created     timestamptz not null default now()
);
create index substitutes_day on substitutes (studio_id, day);
