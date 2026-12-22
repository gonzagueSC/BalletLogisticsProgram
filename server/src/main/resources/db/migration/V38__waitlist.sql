-- Class waitlists: staff add a dancer, or a family asks in the portal when a class is full. When a spot opens the
-- first waiting is offered it (email and portal) for 48 hours, then the next; staff can offer out of order.
create table waitlist (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    class_name  text not null,
    student_id  text not null,
    status      text not null default 'waiting' check (status in ('waiting', 'offered', 'accepted', 'declined', 'expired', 'removed')),
    added       timestamptz not null default now(),
    added_by    text not null,      -- an admin's ID, or "family"
    offered_at  timestamptz,
    decided     timestamptz
);
create unique index waitlist_once on waitlist (studio_id, class_name, student_id) where status in ('waiting', 'offered');
create index waitlist_class on waitlist (studio_id, class_name, status);
