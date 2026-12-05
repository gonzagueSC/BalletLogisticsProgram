-- Volunteers: anyone with an account here (a parent, an adult student, or someone who signed up on the volunteer page)
-- whom the studio approves. family_id: the family whose required hours they count toward; for_text: who they said they
-- volunteer for when signing up, until the studio links the family. The background check is marked by staff allowed to.
create table volunteers (
    studio_id      bigint not null references studios (id),
    account        text not null,              -- the account (PARENT-0001)
    phone          bytea,                      -- sealed
    for_text       bytea,                      -- sealed
    family_id      bigint,
    status         text not null default 'pending' check (status in ('pending', 'approved', 'declined')),
    decided_by     text,
    decided        timestamptz,
    checked_on     date,
    check_expires  date,
    checked_by     text,
    joined         timestamptz not null default now(),
    primary key (studio_id, account)
);

-- The admin roles (besides the top role) that may mark background checks.
create table background_check_roles (
    studio_id  bigint not null references studios (id),
    role_id    text not null,
    primary key (studio_id, role_id)
);

-- Venues: where a show happens, kept for the next show there (its dressing rooms and trainings come along).
create table venues (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    name       text not null
);
create table show_venues (
    studio_id   bigint not null references studios (id),
    production  text not null,
    venue_id    bigint not null references venues (id) on delete cascade,
    primary key (studio_id, production)
);

-- Trainings a volunteer finishes before working: for every show, one show, or every show at one venue. kind: sign (one
-- of the studio's forms, signed with a typed name), read (a link to open and confirm), course (done elsewhere: proof
-- uploaded, or marked done by staff).
create table trainings (
    id            bigint generated always as identity primary key,
    studio_id     bigint not null references studios (id),
    name          text not null,
    kind          text not null check (kind in ('sign', 'read', 'course')),
    scope         text not null check (scope in ('all', 'show', 'venue')),
    scope_name    text not null default '',   -- the production, or the venue's id
    form_id       text,
    link          text,
    instructions  text not null default '',
    retired       boolean not null default false
);
create table training_done (
    studio_id    bigint not null references studios (id),
    training_id  bigint not null references trainings (id) on delete cascade,
    account      text not null,
    how          text not null check (how in ('signed', 'confirmed', 'proof', 'staff')),
    typed_name   bytea,                       -- sealed, for a signed one
    proof_file   bigint,                      -- an uploaded file, for a course
    by_admin     text,
    at           timestamptz not null default now(),
    primary key (training_id, account)
);

-- A show's jobs (costume changer, seamstress, chaperone...), how many people each performance needs (null: no set
-- number), and the hours one shift counts for.
create table volunteer_jobs (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    production  text not null,
    name        text not null,
    needed      integer check (needed > 0),
    hours       numeric(5, 2) not null default 3 check (hours > 0)
);

-- A volunteer's shift: a job at one performance. checked_in: they came (marked by whoever runs the event).
create table volunteer_shifts (
    studio_id    bigint not null references studios (id),
    job_id       bigint not null references volunteer_jobs (id) on delete cascade,
    performance  text not null,
    account      text not null,
    checked_in   timestamptz,
    checked_by   text,
    primary key (job_id, performance, account)
);

-- The volunteer hours each family owes for a show, and the fee per missing hour (0: none). charged: when the fee was added.
create table volunteer_requirements (
    studio_id     bigint not null references studios (id),
    production    text not null,
    hours         numeric(5, 2) not null default 0 check (hours >= 0),
    fee_per_hour  bigint not null default 0 check (fee_per_hour >= 0),
    charged       timestamptz,
    primary key (studio_id, production)
);
