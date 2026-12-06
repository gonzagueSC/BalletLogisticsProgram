-- Trial classes booked by newcomers on the studio's public trial page (the website embed opens it): a class and date
-- from the levels that take trial students and fit the child's age, never in a full class. Booked right away (paid by
-- card first when the studio charges for trials); the parent, and the teacher, are emailed, and the family gets a
-- follow-up the day after. No kiosk check-in: afterwards staff record what happened (became a student, no more trials,
-- or didn't come). A newcomer is the same parent email or phone plus the same child's first name, kept as keyed
-- fingerprints so the limit works on sealed details.
create table trial_settings (
    studio_id    bigint primary key references studios (id),
    price        bigint not null default 0 check (price >= 0),
    max_trials   integer not null default 1 check (max_trials between 1 and 10),
    days_ahead   integer not null default 21 check (days_ahead between 1 and 90),
    waiver_form  text                                 -- one of the studio's forms, signed with a typed name; null: none
);

create table trial_levels (
    studio_id  bigint not null references studios (id),
    level      text not null,
    min_age    integer check (min_age between 0 and 99),
    max_age    integer check (max_age between 0 and 99),
    primary key (studio_id, level)
);

create table trials (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    class_name      text not null,
    class_date      date not null,
    class_time      text not null default '',
    level           text not null,
    first_name      bytea not null,                   -- sealed, like everything personal below
    last_name       bytea not null,
    birth           bytea not null,                   -- ISO date
    experience      bytea,
    parent_name     bytea not null,
    email           bytea not null,
    phone           bytea,
    heard           bytea,                            -- how they heard about the studio
    email_key       text not null,                    -- fingerprints of email + first name and phone + first name
    phone_key       text,
    waiver_form     text,
    waiver_version  integer,
    waiver_name     bytea,
    waiver_signed   timestamptz,
    status          text not null default 'pending' check (status in ('pending', 'booked', 'cancelled')),
    outcome         text check (outcome in ('student', 'no_more', 'no_show')),
    price           bigint not null default 0,
    stripe_session  text unique,
    payment_intent  text,
    student_id      text,
    decided_by      text,
    created         timestamptz not null default now()
);
create index trials_class on trials (studio_id, class_name, class_date);
create index trials_email_key on trials (studio_id, email_key);
create index trials_phone_key on trials (studio_id, phone_key);
