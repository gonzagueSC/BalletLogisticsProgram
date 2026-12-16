-- Each studio's own time zone (null: the server's) and currency. "Today", "now" and every date shown follow the
-- studio's zone; amounts show and are charged in its currency. The currency can't change once money is recorded, since
-- amounts are never converted. The PointeHQ subscription itself is always in US dollars.
alter table studios add column time_zone text;
alter table studios add column currency text not null default 'usd' check (currency in ('usd', 'mxn', 'cad', 'eur', 'gbp'));
