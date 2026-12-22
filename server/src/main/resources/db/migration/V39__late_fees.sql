-- Late fees on overdue tuition. The studio's rule: a flat amount or a percent of the overdue charge, after a grace
-- period from the charge's date (its due date), with a warning email a few days before.
create table late_fee_rules (
    studio_id   bigint primary key references studios (id),
    active      boolean not null default false,
    mode        text not null default 'flat' check (mode in ('flat', 'percent')),
    amount      numeric(10, 2) not null default 0 check (amount >= 0),   -- dollars for flat, percent for percent
    grace_days  int not null default 10 check (grace_days between 0 and 120),
    warn_days   int not null default 3 check (warn_days between 0 and 30)
);

-- One row per overdue charge (a tuition entry): warned, then charged once (fee is the fee's tuition entry), or waived
-- with a reason. A late fee is never a charge that gets a fee of its own.
create table late_fees (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    charge      text not null,       -- the overdue tuition entry
    student_id  text not null,
    due_on      date not null,
    cents       bigint not null,     -- the fee
    status      text not null check (status in ('warned', 'charged', 'waived')),
    fee         text,                -- the fee's tuition entry, once charged
    reason      text check (length(reason) <= 500),
    decided_by  text,
    created     timestamptz not null default now(),
    unique (studio_id, charge)
);
