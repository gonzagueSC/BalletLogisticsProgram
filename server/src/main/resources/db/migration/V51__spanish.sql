-- Spanish for families. words: PointeHQ's phrase book (platform-wide, edited by the operator); a phrase is used only once
-- approved. languages: the language a family chose, by email (lowercase), so their emails follow it too.
create table words (
    id          bigint generated always as identity primary key,
    english     text not null unique check (length(english) between 1 and 2000),
    spanish     text not null default '' check (length(spanish) <= 4000),
    approved    boolean not null default false,
    changed_by  text,
    changed     timestamptz
);

create table languages (
    studio_id   bigint not null references studios (id),
    who         text not null check (length(who) between 1 and 320),
    lang        text not null check (lang in ('en', 'es')),
    primary key (studio_id, who)
);
