-- The menu's workspace (Front desk, Teaching…): each person's own choice ("admin:ADMIN-0001") and each role's
-- default ("role:ADMIN-ROLE-0002"); with neither, everything shows.
create table workspaces (
    studio_id bigint not null references studios (id),
    owner     text   not null,
    workspace text   not null,
    primary key (studio_id, owner)
);
