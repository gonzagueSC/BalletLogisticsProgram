-- The operator's outreach list (/ops/outreach): studios PointeHQ writes to, how far each one has come, and how many
-- follow-ups it got. PointeHQ's own business contacts, not a customer studio's data, so no studio_id. A "Not interested"
-- studio stays on the list, so importing the sheet again can't put it back up for contact.
create table prospects (
    id           bigint generated always as identity primary key,
    name         text    not null check (length(name) between 1 and 150),
    location     text    not null default '' check (length(location) <= 200),
    website      text    not null default '' check (length(website) <= 300),
    contact      text    not null default '' check (length(contact) <= 300),
    email        text    not null default '' check (length(email) <= 300), -- the address, or the way in (a contact form)
    tools        text    not null default '' check (length(tools) <= 300), -- the software they use now
    notes        text    not null default '' check (length(notes) <= 4000),
    stage        text    not null default 'To contact' check (stage in ('To contact', 'Emailed', 'Replied', 'Closed', 'Not interested')),
    follow_ups   integer not null default 0 check (follow_ups between 0 and 99),
    emailed_on   date,
    last_contact date,                                                     -- the last email or follow-up sent
    replied_on   date,
    closed_on    date,
    created      timestamptz not null default now()
);
create unique index prospects_once on prospects (lower(name), lower(location));
