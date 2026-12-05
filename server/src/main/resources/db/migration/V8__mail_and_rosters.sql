-- Email: every message waits here until it's sent (Resend), so a slow or failed send never loses it and a scheduled
-- reminder is never sent twice (once: the sender's own key for it, unique per studio). The message itself (address,
-- reply-to, subject, text) is sealed with the studio's key and cleared once sent.
create table mail_outbox (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    once       text,
    from_name  text not null,             -- "Riverside Ballet": shown as "Riverside Ballet via PointeHQ"
    message    bytea,                     -- sealed; null once sent
    status     text not null default 'queued' check (status in ('queued', 'sent', 'failed', 'skipped')),
    tries      integer not null default 0,
    next_try   timestamptz not null default now(),
    error      text,                      -- why the last try failed: a status code or error kind, never the message
    queued     timestamptz not null default now(),
    sent       timestamptz,
    unique (studio_id, once)
);
create index mail_outbox_due on mail_outbox (next_try) where status = 'queued';

-- Class rosters. A student is in every class of their level; these rows are only the differences an admin made: added
-- to a class outside their level (enrolled) or taken out of one in it (not enrolled). Classes are named, as attendance
-- and the kiosk name them, so a class keeps its roster when it's paused or edited.
create table roster_changes (
    studio_id  bigint not null references studios (id),
    class_name text not null,
    student_id text not null,
    enrolled   boolean not null,
    changed    timestamptz not null default now(),
    primary key (studio_id, class_name, student_id)
);

-- The most students a room holds, a level's classes take, or one class takes (the class's own limit wins).
create table class_limits (
    studio_id  bigint not null references studios (id),
    kind       text not null check (kind in ('room', 'level', 'class')),
    name       text not null,
    most       integer not null check (most > 0),
    primary key (studio_id, kind, name)
);

-- Students in review for promotion: they may join classes one level above their own.
create table promotion_reviews (
    studio_id  bigint not null references studios (id),
    student_id text not null,
    since      timestamptz not null default now(),
    primary key (studio_id, student_id)
);
