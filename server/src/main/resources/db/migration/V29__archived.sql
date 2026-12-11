-- Archiving: a masterclass, ticketed event, summer intensive or show audition that already has sign-ups, sales or
-- applications can't be deleted (its money and history stay), but it can be archived: hidden from lists and closed.
alter table masterclasses add column archived boolean not null default false;
alter table ticket_events add column archived boolean not null default false;
alter table intensives add column archived boolean not null default false;
alter table show_auditions add column archived boolean not null default false;
