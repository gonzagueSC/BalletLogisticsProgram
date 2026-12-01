-- Studio data encrypted with the studio's own key (see Keys): sealed replaces content. Documents saved before this are
-- sealed when the server starts (PostgresStore.sealPlainDocuments), then content is empty.
alter table documents add column sealed bytea;
alter table documents alter column content drop not null;
alter table documents add constraint documents_one_form check ((content is null) <> (sealed is null));

-- A top-level admin asked for the studio to be deleted: read-only until then, when its key and data are destroyed.
alter table studios add column delete_after timestamptz;
