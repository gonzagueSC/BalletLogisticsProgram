-- Injuries and modifications: what a student can and can't do while injured, so every teacher sees it before class.
-- Staff with Injuries (PTs, chosen teachers) record and clear them; every teacher role can read them. An injury
-- doesn't put the student on medical leave by itself. Personal details are sealed.
create table injuries (
    id             bigint generated always as identity primary key,
    studio_id      bigint not null references studios (id),
    student        text not null,
    area           text not null,                     -- body area, like "Left ankle"
    what           bytea not null,                    -- sealed: what happened
    modifications  bytea not null,                    -- sealed: what to do instead, like "No jumps, barre only"
    started        date not null,
    expected_back  date,
    cleared        date,                              -- set when the student is back to full class
    entered_by     text not null,
    created        timestamptz not null default now()
);
create index injuries_student on injuries (studio_id, student);
