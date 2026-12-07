-- Tuition by classes a week. The studio bills monthly, quarterly or both (each student's plan says which), from a table
-- of prices for 1 to 6 or more classes a week, set separately for a month and a quarter; the studio's class price is the
-- drop-in price. Each cycle staff preview the amounts and charge everyone once. A missed class isn't taken off: it can be
-- made up at a later class in the same cycle (the make-ups reset when the cycle ends); a class beyond what the plan
-- covers so far is charged at the drop-in price.
create table tuition_settings (
    studio_id      bigint primary key references studios (id),
    billing        text not null default 'monthly' check (billing in ('monthly', 'quarterly', 'both')),
    default_plan   text not null default 'Monthly' check (default_plan in ('Monthly', 'Quarterly', 'Drop-in')),
    quarter_start  integer not null default 1 check (quarter_start between 1 and 12)   -- the month the first quarter starts
);

create table tuition_prices (
    studio_id  bigint not null references studios (id),
    per_week   integer not null check (per_week between 1 and 6),                   -- 6 means 6 or more
    monthly    bigint check (monthly >= 0),
    quarterly  bigint check (quarterly >= 0),
    primary key (studio_id, per_week)
);

-- What each student was charged for a cycle ("M2027-01" a month, "Q2027-09" the quarter starting September 2027), once.
create table tuition_charges (
    studio_id   bigint not null references studios (id),
    student_id  text not null,
    cycle       text not null,
    per_week    integer not null,
    amount      bigint not null,
    charged     timestamptz not null default now(),
    charged_by  text not null,
    primary key (studio_id, student_id, cycle)
);
