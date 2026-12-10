-- Excused absences: days a student isn't expected in class (a trip, a family event), so they don't count against the
-- compliance score, the same as medical leave but without changing the student's status. Staff with Attendance record
-- them; families request them in the portal and staff approve or decline. Billing doesn't change: a missed class still
-- becomes a make-up under the tuition rules.
create table absences (
    id          bigint generated always as identity primary key,
    studio_id   bigint not null references studios (id),
    student     text not null,
    first_day   date not null,
    last_day    date not null check (last_day >= first_day),
    reason      bytea not null,                       -- sealed
    status      text not null check (status in ('requested', 'approved', 'declined')),
    asked_by    text not null,                        -- the portal account that asked, or the admin who recorded it
    decided_by  text,
    decided_at  timestamptz,
    created     timestamptz not null default now()
);
create index absences_student on absences (studio_id, student);
