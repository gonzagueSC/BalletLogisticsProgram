-- Ticketing: general admission per performance, sold on a public link (the studio's own Stripe account) and booked as
-- "Recital tickets". Buyers may ask in words for seats together; the studio answers from the order by email. Each
-- ticket carries a QR code (a check-in link door staff open on their phone), or, when the venue runs its own ticketing,
-- the studio emails the venue's tickets from the order. Staff refund (Finances) until the show's cut-off, keeping the
-- show's refund fee if it has one. A show can give performers' families free tickets (off unless set).
create table ticket_events (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    production      text not null,
    open            boolean not null default false,
    buyer_pays_fee  boolean not null default false,  -- the card fee is added to the order as a service fee
    venue_tickets   boolean not null default false,  -- the venue sends its own tickets: no QR codes
    refund_hours    integer not null default 0 check (refund_hours >= 0),   -- refunds until this many hours before
    refund_fee      bigint not null default 0 check (refund_fee >= 0),      -- kept per order refunded
    performer_comps integer not null default 0 check (performer_comps between 0 and 10),  -- free tickets per dancer
    details         text not null default '',        -- the address, parking, doors
    unique (studio_id, production)
);

create table ticket_performances (
    studio_id    bigint not null references studios (id),
    event_id     bigint not null references ticket_events (id) on delete cascade,
    performance  text not null,                       -- the show's performance name
    capacity     integer not null check (capacity between 1 and 100000),
    primary key (event_id, performance)
);

create table ticket_types (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    event_id     bigint not null references ticket_events (id) on delete cascade,
    name         text not null,                       -- Adult, Child, Senior, Comp
    performance  text,                                -- null: every performance
    price        bigint not null check (price >= 0),
    public       boolean not null default true        -- false: staff give it out (comps)
);

create table ticket_orders (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    event_id        bigint not null references ticket_events (id),
    performance     text not null,
    kind            text not null default 'sale' check (kind in ('sale', 'comp', 'performer')),
    name            bytea not null,                   -- sealed, like the email, phone and seat request
    email           bytea not null,
    phone           bytea,
    seat_request    bytea,
    seat_reply      bytea,
    status          text not null default 'pending' check (status in ('pending', 'paid', 'cancelled', 'refunded')),
    subtotal        bigint not null default 0,
    fee             bigint not null default 0,
    stripe_session  text unique,
    payment_intent  text,
    refunded        bigint not null default 0,
    refunded_by     text,
    venue_sent      timestamptz,                      -- the venue's tickets were emailed
    created         timestamptz not null default now(),
    paid            timestamptz,
    issued_by       text,                             -- staff who gave comps
    origin          text not null default ''          -- the studio's address the order came from, for the check-in links
);
create index ticket_orders_event on ticket_orders (event_id, performance);

create table tickets (
    id        bigint generated always as identity primary key,
    studio_id bigint not null references studios (id),
    order_id  bigint not null references ticket_orders (id) on delete cascade,
    type      text not null,
    price     bigint not null,
    code      text not null unique,                   -- random; the QR code's check-in link
    used      timestamptz,
    used_by   text
);

-- A dancer's free tickets, claimed once per show by their family.
create table ticket_comp_claims (
    studio_id   bigint not null references studios (id),
    event_id    bigint not null references ticket_events (id) on delete cascade,
    student_id  text not null,
    order_id    bigint not null references ticket_orders (id) on delete cascade,
    primary key (event_id, student_id)
);
