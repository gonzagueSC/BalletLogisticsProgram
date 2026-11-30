-- What PointeHQ keeps about each studio outside its data: the monthly subscription, sign-ups waiting for their first
-- payment, the studio's own Stripe account for tuition cards, and its own web address. Studios imported before this
-- are 'free' (billed by hand), so nothing changes for them.

alter table studios drop constraint studios_status_check;
-- pending: signed up on the website, not served until Stripe confirms the first payment
alter table studios add constraint studios_status_check check (status in ('importing', 'pending', 'active', 'suspended'));

alter table studios
    add column email               text not null default '',
    -- free: no subscription (billed by hand); ok: paid up; unpaid: a payment failed or the subscription ended
    add column billing             text not null default 'free' check (billing in ('free', 'ok', 'unpaid')),
    add column unpaid_since        timestamptz,
    add column stripe_customer     text,
    add column stripe_subscription text,
    -- the Checkout page a sign-up was sent to, so a second try can close it before the first is thrown away
    add column checkout_session    text,
    -- the studio's own Stripe account (Connect) that tuition card payments go to (kept when payments are turned off),
    -- and whether parents can pay by card now
    add column stripe_account      text,
    add column card_payments       boolean not null default false,
    add column custom_domain       text unique check (custom_domain ~ '^[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?$');
