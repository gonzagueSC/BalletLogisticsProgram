-- Covers: dancers who learn a role to step in, in order, per production role. For each performance staff record who
-- was replaced and by which cover. Covers show on rehearsal call lists; their families aren't told anything.
create table covers (
    studio_id   bigint not null references studios (id),
    production  text not null,
    role        text not null,
    student_id  text not null,
    position    int not null,
    primary key (studio_id, production, role, student_id)
);

create table cover_uses (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    production  text not null,
    performance text not null,
    role        text not null,
    replaced    text not null,      -- the cast dancer's student ID
    cover       text not null,      -- the cover's student ID
    marked_by   text not null,
    at          timestamptz not null default now(),
    unique (studio_id, production, performance, role, replaced)
);
