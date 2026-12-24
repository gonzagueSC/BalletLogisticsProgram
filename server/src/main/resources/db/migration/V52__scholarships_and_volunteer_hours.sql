-- Scholarships: a fund (a named budget for a period), awards from it to students, and each award's use on a tuition
-- charge. Volunteer hours: a requirement per family for a period, hours logged by families or staff (confirmed by a
-- teacher or staff), and what the studio decided for a family that fell short.

-- A fund: a budget in cents for a period; contract_form, when set, is the form an awarded family signs before the award
-- comes off any tuition.
create table scholarship_funds (
    id            bigint generated always as identity primary key,
    studio_id     bigint not null references studios (id),
    name          text not null check (length(name) between 1 and 80),
    starts        date not null,
    ends          date not null,
    budget        bigint not null check (budget >= 0),
    contract_form text,
    created_by    text not null,
    created       timestamptz not null default now(),
    check (ends >= starts),
    unique (studio_id, name)
);

-- An award: a percent off each tuition charge, or a fixed amount (cents) off each charge, optionally capped in total.
-- It comes off tuition charged for cycles that start between starts and ends. reason is sealed. extra_hours: volunteer
-- hours the award adds to the family's requirement. paper_signed: staff recorded the contract was signed on paper.
create table scholarship_awards (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    fund_id         bigint not null references scholarship_funds (id),
    student_id      text not null,
    percent         numeric(5, 2) check (percent > 0 and percent <= 100),
    amount          bigint check (amount > 0),
    cap             bigint check (cap > 0),
    starts          date not null,
    ends            date not null,
    extra_hours     numeric(6, 2) not null default 0 check (extra_hours >= 0),
    reason          bytea,
    status          text not null default 'active' check (status in ('active', 'paused', 'ended')),
    paper_signed    timestamptz,
    paper_signed_by text,
    awarded_by      text not null,
    awarded         timestamptz not null default now(),
    changed_by      text,
    changed         timestamptz,
    check ((percent is null) <> (amount is null)),
    check (ends >= starts),
    unique (studio_id, fund_id, student_id)
);

-- What an award took off one tuition charge (once per cycle, so a second press can't take it twice).
create table scholarship_uses (
    studio_id  bigint not null references studios (id),
    award_id   bigint not null references scholarship_awards (id),
    cycle      text not null,
    student_id text not null,
    cents      bigint not null check (cents > 0),
    used_by    text not null,
    used       timestamptz not null default now(),
    primary key (award_id, cycle)
);

-- Hours each family owes in a period; fee_per_hour is what staff may charge for each missing hour (0: no fee offered).
create table volunteer_periods (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    name         text not null check (length(name) between 1 and 80),
    starts       date not null,
    ends         date not null,
    hours        numeric(6, 2) not null check (hours >= 0),
    fee_per_hour bigint not null default 0 check (fee_per_hour >= 0),
    created_by   text not null,
    created      timestamptz not null default now(),
    check (ends >= starts),
    unique (studio_id, name)
);

-- Hours someone in a family worked, logged by a parent, the student or staff. The worker is a student of the family or a
-- parent's account. what is sealed. Staff and teachers' own logs are confirmed when made.
create table volunteer_hour_logs (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    family_id    bigint not null,
    student_id   text,
    parent_id    text,
    worked_on    date not null,
    hours        numeric(5, 2) not null check (hours > 0 and hours <= 24),
    what         bytea not null,
    logged_by    text not null,
    logged_as    text not null check (logged_as in ('parent', 'student', 'staff')),
    status       text not null default 'pending' check (status in ('pending', 'confirmed', 'declined')),
    decided_by   text,
    decided      timestamptz,
    created      timestamptz not null default now(),
    check ((student_id is null) <> (parent_id is null))
);
create index volunteer_hour_logs_family on volunteer_hour_logs (studio_id, family_id, worked_on);

-- What staff decided for a family short of a period's hours: a fee charged (cents), its scholarships paused, or excused.
create table volunteer_hour_outcomes (
    studio_id  bigint not null references studios (id),
    period_id  bigint not null references volunteer_periods (id),
    family_id  bigint not null,
    outcome    text not null check (outcome in ('charged', 'paused', 'excused')),
    cents      bigint not null default 0,
    decided_by text not null,
    decided    timestamptz not null default now(),
    primary key (period_id, family_id)
);
