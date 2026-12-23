-- Selling at the front desk: items with prices (and an optional barcode), stock counted per storage location with
-- every change logged, and sales rung up on the register. A sale is paid by charging the family's account, the card
-- saved for auto-pay, Stripe Checkout on the desk computer, or recorded only (cash, or a card taken elsewhere).
create table sale_settings (
    studio_id   bigint primary key references studios (id),
    tax_bp      integer not null default 0 check (tax_bp between 0 and 3000) -- sales tax in hundredths of a percent (825 = 8.25%)
);

create table sale_items (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    name        text not null check (length(name) between 1 and 80),
    barcode     text check (barcode ~ '^[A-Za-z0-9.-]{1,40}$'),
    price       bigint not null check (price between 0 and 10000000),
    taxable     boolean not null default true,
    low_stock   integer check (low_stock between 0 and 100000), -- warn at or below this count
    active      boolean not null default true
);
create unique index sale_items_name on sale_items (studio_id, lower(name));
create unique index sale_items_barcode on sale_items (studio_id, barcode) where barcode is not null;

create table sale_stock (
    studio_id   bigint not null references studios (id),
    item_id     bigint not null references sale_items (id),
    location_id bigint not null references locations (id),
    count       integer not null,                           -- can go below 0 when more is sold than was counted
    primary key (item_id, location_id)
);

create table sales (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    location_id     bigint not null references locations (id),
    status          text not null default 'open' check (status in ('open', 'pending', 'paid', 'refunded', 'cancelled')),
    student         text,                                   -- the dancer whose family bought it; null for a walk-in
    buyer           text,                                   -- a walk-in's name
    email           text,                                   -- where the receipt goes
    method          text check (method in ('account', 'saved card', 'stripe', 'cash', 'card elsewhere')),
    subtotal        bigint not null default 0,
    tax             bigint not null default 0,
    total           bigint not null default 0,
    stripe_session  text,
    payment_intent  text,
    sold_by         text not null,                          -- the admin's ID
    created         timestamptz not null default now(),
    paid            timestamptz,
    refunded_by     text,
    refunded        timestamptz
);
create unique index sales_one_cart on sales (studio_id, sold_by) where status = 'open';
create index sales_paid on sales (studio_id, paid);

create table sale_lines (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    sale_id     bigint not null references sales (id) on delete cascade,
    item_id     bigint not null references sale_items (id),
    name        text not null,
    price       bigint not null,
    taxable     boolean not null,
    qty         integer not null check (qty between 1 and 999),
    unique (sale_id, item_id)
);

create table stock_moves (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    item_id     bigint not null references sale_items (id),
    location_id bigint not null references locations (id),
    change      integer not null,
    reason      text not null check (reason in ('received', 'moved in', 'moved out', 'sold', 'refunded', 'counted')),
    sale_id     bigint references sales (id),
    by          text not null,
    at          timestamptz not null default now()
);
create index stock_moves_at on stock_moves (studio_id, at desc);
