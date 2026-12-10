-- Report cards, one per student per term: a 1-5 grade for each skill the studio lists for the student's level, a
-- teacher's comment (sealed) and an optional level recommendation; attendance for the term is filled in when shown.
-- Teachers write them; staff with Students publish a level, which shows them in the portal and emails the families.
create table report_skills (
    studio_id  bigint not null references studios (id),
    level      text not null,
    skill      text not null,
    position   integer not null default 0,
    primary key (studio_id, level, skill)
);

create table report_cards (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    student         text not null,
    term_id         bigint not null references terms (id) on delete cascade,
    comment         bytea,                            -- sealed
    recommendation  text,                             -- a level the teacher recommends, or null
    updated_by      text not null,
    updated_at      timestamptz not null default now(),
    published_at    timestamptz,
    unique (studio_id, student, term_id)
);

create table report_grades (
    card_id  bigint not null references report_cards (id) on delete cascade,
    skill    text not null,
    grade    integer not null check (grade between 1 and 5),
    primary key (card_id, skill)
);
