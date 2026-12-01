-- Uploaded files (form PDFs, medical documents) and signatures, both encrypted with the studio's key like its documents.
-- Signatures and form PDFs are never changed or removed, except when the studio itself is erased (Importer.discard sets
-- pointehq.erasing_studio for that one transaction).

create table files (
    id           bigint generated always as identity primary key,
    studio_id    bigint not null references studios (id),
    kind         text not null check (kind in ('form', 'medical')),
    student_id   text,  -- whose medical document
    content_type text not null check (content_type in ('application/pdf', 'image/jpeg', 'image/png', 'image/heic')),
    size         integer not null check (size between 1 and 10485760),
    sha256       text not null check (sha256 ~ '^[0-9a-f]{64}$'),  -- the fingerprint of the file as uploaded
    name         bytea not null,  -- sealed
    sealed       bytea not null,
    uploaded_by  text not null,
    uploaded_at  timestamptz not null default now()
);
create index files_student on files (studio_id, student_id);

create table signatures (
    id            bigint generated always as identity primary key,
    studio_id     bigint not null references studios (id),
    form_id       text not null,
    form_version  integer not null,
    file_id       bigint not null references files (id),
    form_sha256   text not null,
    student_id    text not null,
    signer_kind   text not null check (signer_kind in ('parent', 'student')),
    signer_id     text not null,
    details       bytea not null,  -- sealed: the typed name, IP address and device
    signed_at     timestamptz not null,
    -- each signature's fingerprint covers the one before it, so changing any record breaks every later one
    previous_hash text not null,
    hash          text not null unique,
    unique (studio_id, previous_hash)
);
create index signatures_form on signatures (studio_id, form_id);

create function refuse_change() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' and current_setting('pointehq.erasing_studio', true) = old.studio_id::text then
        return old;
    end if;
    raise exception '% rows are never changed or removed', tg_table_name;
end $$;

create trigger signatures_kept before update or delete on signatures for each row execute function refuse_change();
create trigger files_unchanged before update on files for each row execute function refuse_change();
create trigger form_files_kept before delete on files for each row when (old.kind = 'form') execute function refuse_change();
