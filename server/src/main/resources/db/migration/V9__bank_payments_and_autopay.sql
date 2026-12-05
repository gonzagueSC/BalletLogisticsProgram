-- A studio's payment choices: bank (ACH) payments, who pays each processing fee, the fee added when a bank payment
-- bounces, and auto-pay (on or off, the day of the month it charges, and whether cards may be used for it).
create table payment_settings (
    studio_id     bigint primary key references studios (id),
    bank          boolean not null default false,
    card_fee      text not null default 'studio' check (card_fee in ('studio', 'family')),
    bank_fee      text not null default 'studio' check (bank_fee in ('studio', 'family')),
    returned_fee  bigint not null default 0 check (returned_fee >= 0),  -- cents
    autopay       boolean not null default false,
    autopay_day   integer not null default 1 check (autopay_day between 1 and 28),
    card_autopay  boolean not null default true
);

-- Payments through a studio's Stripe account, recorded once. A bank payment counts as soon as it starts (pending) and is
-- voided if it bounces; entries are the tuition payments recorded for it (space-separated IDs).
create table stripe_payments (
    studio_id   bigint not null references studios (id),
    stripe_id   text not null,                 -- the Checkout session or PaymentIntent
    method      text not null check (method in ('card', 'bank')),
    status      text not null check (status in ('pending', 'paid', 'failed')),
    cents       bigint not null,               -- the tuition part; a processing fee the family paid isn't tuition
    family_id   bigint,                        -- set for auto-pay, which pays a family's balance
    entries     text not null default '',
    updated     timestamptz not null default now(),
    primary key (studio_id, stripe_id)
);

-- The agreement a parent signs to start auto-pay, kept like form signatures: never changed.
create table autopay_authorizations (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    family_id   bigint not null,
    parent_id   text not null,
    method      text not null check (method in ('card', 'bank')),
    typed_name  bytea not null,                -- sealed
    wording     text not null,                 -- exactly what they agreed to
    ip          bytea,                         -- sealed
    at          timestamptz not null default now()
);
create trigger autopay_authorizations_kept before update or delete on autopay_authorizations for each row execute function refuse_change();

-- A family's auto-pay: their saved card or bank account in the studio's Stripe account. One running per family.
create table autopays (
    id               bigint generated always as identity primary key,
    studio_id        bigint not null references studios (id),
    family_id        bigint not null,
    parent_id        text not null,            -- who set it up: their email gets the notices
    customer         text not null,            -- the Stripe customer, in the studio's account
    payment_method   text not null,
    mandate          text,                     -- the bank's authorization at Stripe (bank accounts only)
    method           text not null check (method in ('card', 'bank')),
    label            text not null,            -- "Visa ending 4242"
    authorization_id bigint not null references autopay_authorizations (id),
    started          timestamptz not null default now(),
    ended            timestamptz,
    ended_by         text
);
create unique index autopays_running on autopays (studio_id, family_id) where ended is null;

-- Each family's auto-pay for a month: the notice, the tries and the result, so a month is never charged twice.
create table autopay_runs (
    studio_id  bigint not null references studios (id),
    family_id  bigint not null,
    month      text not null,                  -- "2027-01"
    noticed    boolean not null default false,
    tries      integer not null default 0,
    next_try   date,
    status     text not null default 'waiting' check (status in ('waiting', 'pending', 'paid', 'failed', 'nothing')),
    stripe_id  text,
    primary key (studio_id, family_id, month)
);
