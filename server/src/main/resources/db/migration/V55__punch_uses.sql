-- What each punch paid for ("2026-12-25 Ballet 1"), so taking a check-in back returns the punch to the card it came from.
-- Punches used before this have no entry and stay used.
alter table punch_cards add column uses text[] not null default '{}';
