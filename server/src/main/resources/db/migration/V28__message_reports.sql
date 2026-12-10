-- Reporting a message: a family reports a staff member's message, or staff report a family's, and the report goes to
-- the director (the top role), never the person who wrote it. The message stays visible, marked reported, until the
-- director marks the report reviewed with a note. The director can also pause one account's messaging.
create table message_reports (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    message_id   bigint not null references messages (id) on delete cascade,
    reported_by  text not null,                       -- the portal account, or the admin
    by_staff     boolean not null,
    reason       bytea not null,                      -- sealed
    created      timestamptz not null default now(),
    reviewed_at  timestamptz,
    reviewed_by  text,
    review_note  text
);
create index message_reports_open on message_reports (studio_id, reviewed_at);

create table message_pauses (
    studio_id  bigint not null references studios (id),
    account    text not null,
    reason     text not null,
    paused_by  text not null,
    paused_at  timestamptz not null default now(),
    primary key (studio_id, account)
);
