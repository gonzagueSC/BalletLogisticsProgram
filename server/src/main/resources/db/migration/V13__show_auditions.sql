-- Show auditions (separate from the company auditions): one audition class where each dancer tries out for the roles
-- they chose. Numbers go out in sign-up order (paid sign-ups, when there's a fee). Judges score each dancer against the
-- rubric; each role weighs the categories its own way, and the best for a role are recommended (never cast for the
-- director). Callbacks are an optional second round, per role, with a time; the callback list and the cast list are
-- each published to the portal once.
create table show_auditions (
    id                   bigint generated always as identity primary key,
    studio_id            bigint not null references studios (id),
    name                 text not null,
    production           text,                         -- the show it casts (null: an intensive's audition)
    held_on              date,
    details              text not null default '',     -- when and where, as the studio writes it
    outside              boolean not null default false,  -- outside dancers may sign up on a public link
    fee                  bigint not null default 0 check (fee >= 0),   -- cents, paid by outside dancers
    open                 boolean not null default true,   -- sign-ups open
    judges               text not null default '',     -- names, comma-separated
    rubric               text not null default '[]',   -- [{"name": "Technique", "max": 10}, ...]
    callbacks_published  timestamptz,
    cast_published       timestamptz
);

create table audition_roles (
    studio_id     bigint not null references studios (id),
    audition_id   bigint not null references show_auditions (id) on delete cascade,
    role          text not null,
    spots         integer not null default 1 check (spots > 0),   -- how many the role needs: that many are recommended
    weights       text not null default '{}',                     -- {"Acting": 2}: categories not listed weigh 1
    primary key (audition_id, role)
);

create table auditioners (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    audition_id  bigint not null references show_auditions (id) on delete cascade,
    number       integer,                    -- in sign-up order; set once paid when there's a fee
    student_id   text,                       -- a student of the studio, or null for an outside dancer
    account      text,                       -- the portal account that signed them up, if any
    name         bytea not null,             -- sealed
    email        bytea,                      -- sealed (outside dancers)
    phone        bytea,                      -- sealed (outside dancers)
    video        text,                       -- a link, for auditions by video
    paid         boolean not null default true,
    withdrawn    boolean not null default false,
    signed_up    timestamptz not null default now(),
    unique (audition_id, number)
);

create table auditioner_roles (
    studio_id      bigint not null references studios (id),
    auditioner_id  bigint not null references auditioners (id) on delete cascade,
    role           text not null,
    primary key (auditioner_id, role)
);

-- One judge's marks for one dancer in one round (1: the audition, 2: callbacks); a dancer's score is the judges' average.
create table audition_marks (
    studio_id      bigint not null references studios (id),
    auditioner_id  bigint not null references auditioners (id) on delete cascade,
    round          integer not null check (round in (1, 2)),
    judge          text not null,
    scores         text not null,            -- {"Technique": 8, ...}
    notes          bytea,                    -- sealed
    at             timestamptz not null default now(),
    primary key (auditioner_id, round, judge)
);

create table callbacks (
    studio_id      bigint not null references studios (id),
    audition_id    bigint not null references show_auditions (id) on delete cascade,
    role           text not null,
    auditioner_id  bigint not null references auditioners (id) on delete cascade,
    slot           text not null default '',  -- "Saturday 2:30 PM"
    primary key (audition_id, role, auditioner_id)
);
