-- Payroll, record-only: PointeHQ works out what each staff member earned in a pay period, the director approves it and
-- it's marked paid (posted to Books as Payroll). The money itself moves outside (bank, check, cash, a payroll service).
create table pay_settings (
    studio_id    bigint primary key references studios (id),
    period       text not null default 'biweekly' check (period in ('weekly', 'biweekly', 'semimonthly', 'monthly')),
    anchor       date not null default date '2027-01-04',  -- a first day of a weekly or 2-week period
    lesson_share integer not null default 0 check (lesson_share between 0 and 100) -- the studio's percent of each private lesson
);

-- How each person is paid, sealed (kind hourly, salary or office; rate per hour, yearly salary, weekly hours).
create table pay_setups (
    studio_id   bigint not null references studios (id),
    admin       text not null,
    terms       bytea not null,
    primary key (studio_id, admin)
);

create table pay_periods (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    starts      date not null,
    ends        date not null,
    status      text not null default 'open' check (status in ('open', 'approved', 'paid')),
    approved_by text,
    approved    timestamptz,
    paid_how    text,
    paid_by     text,
    paid        timestamptz,
    unique (studio_id, starts),
    check (ends >= starts)
);

create table pay_lines (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    period_id   bigint not null references pay_periods (id) on delete cascade,
    admin       text not null,
    kind        text not null check (kind in ('class', 'rehearsal', 'substitute', 'meeting', 'salary', 'office', 'masterclass', 'lesson', 'bonus', 'reimbursement', 'deduction')),
    source      text,              -- what an automatic line came from (a class on a day...); null for one-off lines
    about       text not null,
    day         date,
    minutes     integer,
    cents       bigint not null,
    reason      text,              -- why staff changed or added it
    changed_by  text,
    flag        text,              -- the person's note that it looks wrong
    unique (period_id, admin, source)
);
create index pay_lines_period on pay_lines (studio_id, period_id, admin);

-- A studio teacher teaching a masterclass, for a flat fee on their pay.
alter table masterclasses add column studio_teacher text, add column studio_fee bigint not null default 0 check (studio_fee between 0 and 10000000);
