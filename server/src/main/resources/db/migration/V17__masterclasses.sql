-- Uploaded files may also be a volunteer's course proof (V11 saved them, but the kind check refused them) and a guest
-- teacher's photo.
alter table files drop constraint files_kind_check;
alter table files add constraint files_kind_check check (kind in ('form', 'medical', 'proof', 'photo'));

-- Masterclasses: a class on one day with its own price and sign-ups, usually with a guest teacher. Students sign up in
-- the portal (or staff add them) and the price goes on the family's balance; outside dancers sign up on a public link
-- and pay by card. A cap (the masterclass's own, or its room's) and an optional waitlist: staff move people in when a
-- place opens, and an outside dancer is then emailed a link to pay. The guest's fee is booked as an expense once paid.
create table guest_teachers (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    name        text not null,
    email       text not null default '',
    bio         text not null default '',
    photo_file  bigint                                -- an uploaded photo (files, kind photo)
);

create table masterclasses (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    title        text not null,
    day          date not null,
    starts       text not null,                       -- "10:00 AM"
    ends         text not null,
    room         text not null default '',            -- one of the studio's rooms, for its limit
    levels       text not null default '',            -- the levels whose students may sign up, "|"-joined; empty: every level
    outside      boolean not null default true,       -- outside dancers may sign up on the public link
    price        bigint not null default 0 check (price >= 0),
    capacity     integer check (capacity between 1 and 10000),   -- null: the room's limit, if any
    waitlist     boolean not null default false,
    open         boolean not null default false,
    details      text not null default '',
    guest_id     bigint references guest_teachers (id) on delete set null,
    guest_fee    bigint not null default 0 check (guest_fee >= 0),
    fee_paid     timestamptz,
    fee_paid_by  text
);

create table masterclass_signups (
    id              bigint generated always as identity primary key,
    studio_id       bigint not null references studios (id),
    masterclass_id  bigint not null references masterclasses (id) on delete cascade,
    student_id      text,                             -- null: an outside dancer
    name            bytea,                            -- an outside dancer's, sealed, like the email and phone
    email           bytea,
    phone           bytea,
    status          text not null check (status in ('pending', 'in', 'waitlist', 'cancelled')),
    charged         bigint not null default 0,        -- put on a student's balance
    paid            bigint not null default 0,        -- paid by an outside dancer's card
    stripe_session  text unique,
    payment_intent  text,
    pay_token       text unique,                      -- an outside dancer offered a place from the waitlist
    added_by        text,
    created         timestamptz not null default now()
);
create unique index masterclass_one_signup on masterclass_signups (masterclass_id, student_id) where student_id is not null and status <> 'cancelled';
