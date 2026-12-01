# Phase 6: grow

**Progress (2026-11-30):** the code for every item that needs code is written and checked against a stand-in Stripe;
what's left needs accounts (`docs/LAUNCH_CHECKLIST.md`).
- ✅ 1. Subscriptions: Settings > Billing (Stripe Checkout and the customer portal; Subscribe again after a
  cancellation). Priced by student count (BUILD_PLAN tiers, $40–$205): one tiered Stripe price, quantity = students,
  recounted before each renewal from Stripe's upcoming-invoice event, with the loyalty discount (2% per full quarter of
  the current subscription, up to 20%; kept across tiers, back to 0 after a cancellation). Access changes only from signed webhooks, and each one applies the subscription's status as Stripe has
  it at that moment, so repeats and late arrivals change nothing. A failed payment shows a banner with the
  date; 14 days later the studio goes read-only (every save refused on the server, kiosk check-ins kept on the kiosk),
  and paying turns it back on. Studios imported by hand stay "free" (billed by arrangement).
- ✅ 2. Card payments for tuition: Settings > Card payments connects the studio's own Stripe account. Parents pay their
  balance on Stripe's page (US dollars) once the studio turns it on and Stripe says the account can take charges; the
  signed event from that account records a card payment, once.
- ✅ 3. Public site at the bare domain: home, pricing (the tier table), sign-up, and drafts of the privacy policy and
  terms (marked as drafts; to be reviewed).
- ✅ 4. Self-serve sign-up: name, web address, start fresh (first admin) or upload a .zip of the desktop data. The
  studio isn't served until Stripe confirms the first payment; an unpaid sign-up frees its address after 4 days (after
  its Checkout has expired and Stripe has stopped retrying), or sooner when the same browser tries again and its first
  Checkout can be closed.
- ✅ 5. Embeds: a week's class schedule and a trial-class form, each turned on under Settings > Website embeds, with the
  code to paste. Requests land in Students > Trial requests.
- ✅ 6. Their own address: set by us (`custom_domain` in the studios table) once the domain is added on the platform.
- ⏳ 7. Code signing: accounts only.
- ⏳ 8. Scaling: only when numbers say so.
- ✅ 9. Parent login, as decided: the studio (an admin with Students and Finances) makes a one-time link from a student's page (Parents) and emails it from
  its own mail (no email service needed); the same link replaces a forgotten password. One account per email, any
  number of children; a child can have several parents. Parents see the week's classes and changes, messages, balance
  and payments; they may edit contact details and medical notes, each change logged with who and when.

**Goal:** turn the one-studio service into a product that pays for itself and can take on more studios. Ongoing; each
item is its own small project, in roughly this order.

1. **Subscriptions:** Stripe Checkout and the customer portal for the monthly fee. Access is granted only from verified
   Stripe events (webhook signatures checked, and safe to receive twice). An unpaid studio goes read-only after a grace
   period, never deleted.
2. **Card payments for tuition:** each studio connects its own Stripe account (Stripe Connect). Card details never touch
   our server. Payments become tuition entries automatically.
3. **Public website at `pointehq.com`:** what it does, pricing, sign-up, the privacy policy and terms.
4. **Self-serve onboarding:** a studio signs up, picks its subdomain, and either imports its desktop data or starts fresh.
5. **Embeds for studios' own websites:** a public class schedule and a trial-class request form, pasted into Wix,
   Squarespace or WordPress, with the data still on our server.
6. **Their own address,** like `portal.eliteballet.com`, pointing at PointeHQ (a premium option).
7. **Code signing** for the desktop kiosk (Apple developer program, a Windows certificate), so first opens don't warn.
8. **Scaling when needed:** split the busiest documents into proper tables, and run more than one server instance.
   Only when numbers say so.
9. **Parent login (planned for once the web admin works):** parents get their own accounts linked to their children.
   They see schedules, class changes, balances and messages from home, and can update contact details. The design to
   settle then:
   - How a parent is invited: the studio sends a link to the email on file.
   - One parent with several children, and a child with two guardians.
   - What parents may change versus only see.
   - Every request is limited to the parent's own children, with access tests like the cross-studio ones.
   - Medical notes need a decision: shown to parents, or editable by them.

## Rules that keep applying
- Backwards compatibility (AGENTS.md): every studio's data upgrades through migrations; nothing saved is renamed or removed.
- Security (security-guidelines.md): every new feature gets its checklist pass and access tests before it ships.
