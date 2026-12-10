-- Meetings between families and teachers (or the director): a teacher opens slots (in person or by video, with the
-- teacher's own link, optionally in a studio room), or staff with Schedules open conference slots for several teachers;
-- families book one in the portal. Either side can cancel up to 24 hours before, which opens the slot again. Both are
-- emailed on booking and cancelling, and reminded the day before. The family's note is sealed.
create table meeting_slots (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    teacher     text not null,                        -- the admin's ID
    starts      timestamptz not null,
    minutes     integer not null check (minutes between 5 and 240),
    mode        text not null check (mode in ('in_person', 'video')),
    link        text,                                 -- the teacher's video link
    room        text,
    account     text,                                 -- the portal account that booked it, or null while open
    student     text,
    note        bytea,                                -- sealed
    booked_at   timestamptz,
    created_by  text not null
);
create index meeting_slots_starts on meeting_slots (studio_id, starts);
