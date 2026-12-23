-- A production's fee for dancers: one amount for everyone, with optional amounts per role (role '' is everyone's).
-- A dancer is charged once per production, when first cast: their roles' largest amount, or everyone's.
create table production_fees (
    studio_id   bigint not null references studios (id),
    production  text not null,
    role        text not null default '',
    cents       bigint not null check (cents between 0 and 100000000),
    primary key (studio_id, production, role)
);

create table production_fee_charges (
    studio_id   bigint not null references studios (id),
    production  text not null,
    student_id  text not null,
    cents       bigint not null,
    entry       text,
    at          timestamptz not null default now(),
    primary key (studio_id, production, student_id)
);
