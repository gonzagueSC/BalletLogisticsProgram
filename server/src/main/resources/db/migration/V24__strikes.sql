-- Strikes: staff mark one with a reason from the studio's list (late, dress code, no-show...) and an optional note.
-- They count per term (resetting when a new term starts) and, for a summer intensive, per intensive on their own.
-- Reaching the studio's limit flags the student; nothing else happens on its own. A removed strike keeps who removed
-- it and why. Families see their child's strikes and reasons in the portal; the note is staff-only and sealed.
create table strike_settings (
    studio_id  bigint primary key references studios (id),
    threshold  integer not null default 3 check (threshold between 1 and 20),
    reasons    text not null default 'Late|Missing dress code|No-show|Behavior'
);

create table strikes (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    student         text not null,
    reason          text not null,
    note            bytea,                            -- sealed, staff only
    intensive_id    bigint references intensives (id) on delete cascade,   -- null: regular classes
    given_by        text not null,
    given_at        timestamptz not null default now(),
    removed_at      timestamptz,
    removed_by      text,
    removed_reason  text
);
create index strikes_student on strikes (studio_id, student);
