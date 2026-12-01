-- Families: the students billed together (siblings), each with one "owes" account in the ledger (family_id
-- "FAMILY-<id>"). Every student is in exactly one family; a student starts in their own and the studio merges siblings.

create table families (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    name       bytea,  -- sealed; null: named after its students
    created    timestamptz not null default now()
);

create table family_students (
    studio_id  bigint not null references studios (id),
    student_id text not null,
    family_id  bigint not null references families (id),
    primary key (studio_id, student_id)
);
create index family_students_family on family_students (family_id);
