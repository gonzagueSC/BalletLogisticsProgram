-- Studios paid by check or cash (billing 'free': no Stripe subscription): paid up to and including paid_until; reminders
-- 14 and 3 days before, then 7 days' grace, then read-only until the next payment is recorded. Nothing is deleted.
alter table studios add column paid_until date;
alter table studios add column plan text check (plan in ('monthly', 'yearly'));

-- Payments by check or cash, recorded by the operator; they count in revenue.
create table offline_payments (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    paid_on      date   not null,
    amount_cents bigint not null check (amount_cents > 0 and amount_cents < 100000000),
    method       text   not null check (method in ('check', 'cash')),
    check_number text   check (length(check_number) <= 40),
    recorded_by  text   not null,
    recorded     timestamptz not null default now()
);
create index offline_payments_studio on offline_payments (studio_id, paid_on);

-- Who used a studio in a week, for the operator's counts ("a:ADMIN-0001", "p:12"): never names, only counted.
create table active_weeks (
    studio_id bigint not null references studios (id),
    who       text   not null,
    week      date   not null,
    primary key (studio_id, week, who)
);

-- The days the operator's daily summary went to Google Chat, so it goes once a day.
create table ops_summaries (day date primary key);
