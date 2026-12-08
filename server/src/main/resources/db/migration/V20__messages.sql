-- Messages between the studio and each portal account (a parent, or an adult student with their own account): one
-- conversation per account, like texting. Staff with Messages write to whole levels or to one student's family; every
-- account gets its own copy, and its replies stay between it and the studio. Bodies are sealed like other personal data.
create table messages (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    account     text not null,                -- the portal account, PARENT-00001
    from_staff  boolean not null,
    author      text not null,                -- who wrote it: the admin's name as shown then, or the account
    body        bytea not null,               -- sealed
    sent        timestamptz not null default now()
);
create index messages_conversation on messages (studio_id, account, id);

-- How far each side has read a conversation: the last message ID seen.
create table message_reads (
    studio_id     bigint not null references studios (id),
    account       text not null,
    staff_read    bigint not null default 0,
    account_read  bigint not null default 0,
    primary key (studio_id, account)
);
