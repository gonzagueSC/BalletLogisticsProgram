-- The years whose payment statements were announced to a studio's families (emailed once, in January).
create table statement_years (
    studio_id  bigint not null references studios (id),
    year       int not null,
    sent_at    timestamptz not null default now(),
    primary key (studio_id, year)
);
