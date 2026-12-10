-- Punch cards for short stays and visitors: the studio sells cards of N classes valid for so many days, and a student on
-- the "Punch card" plan uses one punch per check-in. With no usable card the check-in costs the drop-in price and staff
-- are told the card is used up. Unused punches are lost when a card expires; staff can extend a card.
create table punch_card_types (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    name        text not null,
    classes     integer not null check (classes between 1 and 200),
    price       bigint not null check (price >= 0),
    days_valid  integer not null check (days_valid between 1 and 730),
    active      boolean not null default true
);

create table punch_cards (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    student     text not null,
    name        text not null,                        -- the type's name when sold
    classes     integer not null check (classes > 0),
    used        integer not null default 0 check (used >= 0 and used <= classes),
    starts      date not null,
    expires     date not null,
    price       bigint not null,
    sold_by     text not null,                        -- an admin, or the family's portal account
    created     timestamptz not null default now()
);
create index punch_cards_student on punch_cards (studio_id, student);

-- A punch-card student checked in without a usable card (charged the drop-in price), for Today.
create table punch_alerts (
    studio_id  bigint not null references studios (id),
    student    text not null,
    day        date not null,
    primary key (studio_id, student)
);
