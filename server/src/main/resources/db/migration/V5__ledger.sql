-- Each studio's own books, double-entry: accounts (named buckets of money), entries (one per money event) and their
-- lines (how much each account moves, in integer cents; positive is a debit, negative a credit). Every entry's lines
-- add up to zero, which the database itself checks when the transaction commits. Entries and lines are never changed
-- or removed; a mistake is undone by a reversing entry. Only erasing the whole studio removes them (refuse_change, V4).

create table ledger_accounts (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    kind       text not null check (kind in ('asset', 'liability', 'income', 'expense', 'equity')),
    code       text,      -- a standard account (bank, tuition, rent...), or null for one the studio added
    name       text not null check (length(name) between 1 and 100),
    family_id  text,      -- a family's "owes" account
    active     boolean not null default true,
    unique (studio_id, code),
    unique (studio_id, family_id)
);

create table ledger_entries (
    id          uuid primary key,  -- chosen by the caller, so a retried post (a Stripe event, a sync) can't make a second entry
    studio_id   bigint not null references studios (id),
    happened_on date not null,
    memo        bytea not null,    -- sealed with the studio's key
    recorded_by text not null,
    recorded_at timestamptz not null default now(),
    reverses    uuid unique references ledger_entries (id)  -- at most one reversal per entry
);
create index ledger_entries_studio on ledger_entries (studio_id, happened_on);

create table ledger_lines (
    id         bigint generated always as identity primary key,
    studio_id  bigint not null references studios (id),
    entry_id   uuid not null references ledger_entries (id),
    account_id bigint not null references ledger_accounts (id),
    cents      bigint not null check (cents <> 0),
    student_id text  -- which student a family's line was for, for statements
);
create index ledger_lines_account on ledger_lines (studio_id, account_id);
create index ledger_lines_entry on ledger_lines (entry_id);

create function ledger_entry_balances() returns trigger language plpgsql as $$
declare
    entry uuid;
    total bigint;
    n integer;
begin
    if tg_table_name = 'ledger_entries' then entry := new.id; else entry := new.entry_id; end if;
    select coalesce(sum(cents), 0), count(*) into total, n from ledger_lines where entry_id = entry;
    if n < 2 or total <> 0 then
        raise exception 'ledger entry % is unbalanced (% lines, total % cents)', entry, n, total;
    end if;
    if exists (select 1 from ledger_lines l join ledger_accounts a on a.id = l.account_id where l.entry_id = entry and a.studio_id <> l.studio_id)
       or exists (select 1 from ledger_lines l join ledger_entries e on e.id = l.entry_id where l.entry_id = entry and e.studio_id <> l.studio_id) then
        raise exception 'ledger entry % mixes studios', entry;
    end if;
    return null;
end $$;

create constraint trigger entries_balance after insert on ledger_entries deferrable initially deferred for each row execute function ledger_entry_balances();
create constraint trigger lines_balance after insert on ledger_lines deferrable initially deferred for each row execute function ledger_entry_balances();

create trigger ledger_entries_kept before update or delete on ledger_entries for each row execute function refuse_change();
create trigger ledger_lines_kept before update or delete on ledger_lines for each row execute function refuse_change();
create trigger ledger_accounts_kept before delete on ledger_accounts for each row execute function refuse_change();
