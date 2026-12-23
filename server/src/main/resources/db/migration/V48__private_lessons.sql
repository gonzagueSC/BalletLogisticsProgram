-- Private lessons. A family (or an adult student) requests a lesson any time, with a teacher or any teacher, for up to
-- three of its dancers, at the campuses they can reach; one-off or weekly until a date. The teacher accepts (a free
-- studio is assigned and each lesson charged) or declines with a reply; unanswered requests expire after 48 hours or at
-- the lesson's time. Each teacher sets their own price per length and their "not available" times.
create table lesson_settings (
    studio_id   bigint primary key references studios (id),
    by_card     boolean not null default false      -- a single lesson is held on the family's card at request
);

create table lesson_rates (
    studio_id   bigint not null references studios (id),
    teacher     text not null,                      -- the admin's ID
    minutes     integer not null check (minutes in (30, 45, 60)),
    cents       bigint not null check (cents between 1 and 100000),
    primary key (studio_id, teacher, minutes)
);

create table lesson_blocks (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    teacher     text not null,
    weekday     integer check (weekday between 1 and 7), -- every week on this day (1 = Monday)
    day         date,                                     -- or this one day
    starts      time not null,
    ends        time not null,
    check ((weekday is null) <> (day is null)),
    check (ends > starts)
);

create table lesson_requests (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    account     text not null,                      -- the portal account that asked
    teacher     text,                               -- asked for, or null: any teacher with a rate for the length
    taken_by    text,                               -- the teacher who accepted
    minutes     integer not null check (minutes in (30, 45, 60)),
    day         date not null,
    starts      time not null,
    until       date,                               -- weekly until this day, or null: once
    campuses    text not null default '',           -- the campuses they can go to, one per line; empty: any
    note        text not null default '' check (length(note) <= 500),
    reply       text not null default '' check (length(reply) <= 500),
    declined    text not null default '',           -- for any teacher: who declined it, one per line
    status      text not null check (status in ('holding', 'pending', 'accepted', 'declined', 'expired', 'cancelled')),
    held        bigint,                             -- cents held on the card, when paid by card
    stripe_session text,
    payment_intent text,
    created     timestamptz not null default now()
);
create index lesson_requests_open on lesson_requests (studio_id, status);

create table lesson_request_students (
    studio_id   bigint not null references studios (id),
    request_id  bigint not null references lesson_requests (id) on delete cascade,
    student_id  text not null,
    primary key (studio_id, request_id, student_id)
);

create table lessons (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    request_id  bigint not null references lesson_requests (id) on delete cascade,
    teacher     text not null,
    room        text not null,
    day         date not null,
    starts      time not null,
    ends        time not null,
    cents       bigint not null,
    charged_to  text not null,                      -- the student whose account carries the charge
    status      text not null default 'on' check (status in ('on', 'cancelled')),
    credited    boolean not null default false
);
create index lessons_day on lessons (studio_id, day);
