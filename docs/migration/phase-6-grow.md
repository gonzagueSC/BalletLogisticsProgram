# Phase 6: grow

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
