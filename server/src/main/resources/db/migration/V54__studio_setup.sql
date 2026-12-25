-- A new studio's setup: what the director answered (sealed), the step they're on, and what's left once it's open. A
-- studio with a row here can be looked around while it's still unpaid (status pending); studios from before have none.
create table studio_setup (
    studio_id  bigint primary key references studios (id),
    answers    bytea not null,                  -- sealed
    step       text not null default 'about',
    shows      boolean not null default true,   -- false: the menu leaves out Shows
    company    boolean not null default true,
    finished   timestamptz,                     -- went through the steps (or chose to look around)
    hidden     timestamptz,                     -- put the checklist on Today away
    list_sent  timestamptz,                     -- sent their student list
    migrated   timestamptz                      -- the operator moved their students over
);

-- Uploaded files may also be the studio's logo, and the student list a new studio sends to be moved over (any spreadsheet,
-- kept as plain bytes: it's only ever downloaded by the operator).
alter table files drop constraint files_kind_check;
alter table files add constraint files_kind_check check (kind in ('form', 'medical', 'proof', 'photo', 'logo', 'students'));
alter table files drop constraint files_content_type_check;
alter table files add constraint files_content_type_check
    check (content_type in ('application/pdf', 'image/jpeg', 'image/png', 'image/heic') or kind = 'students' and content_type = 'application/octet-stream');
