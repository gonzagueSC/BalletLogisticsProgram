# Legal drafts: what's left to fill in and what a lawyer should check

The four drafts are served at `/privacy`, `/terms`, `/customer-agreement` and `/data-processing` (text in
`server/src/main/resources/legal/`). They're adapted from General Legal's CC0 templates
(github.com/General-Legal/legal-templates) and marked "Draft for legal review — not yet in effect". Every blank is
highlighted on the page (`<mark>` in the files).

## Blanks only you can fill (same answer everywhere)
- PointeHQ LLC: exact name and state of formation, once it's formed
- Effective date (the launch date)
- Mailing address for notices
- The Utah county whose courts hear disputes
- The hosting provider (Render, Railway or Fly.io), for the service-provider lists
- Who hosts the privacy@, support@ and legal@pointehq.com mailboxes (an email service is a service provider too)
- Copyright year

## Business decisions (yours, then the lawyer's)
- **Refunds:** "no refunds for partial months" is a placeholder.
- **Courts or arbitration for studios:** the Terms of Use (people) use JAMS arbitration as you chose; the Customer
  Agreement (studios) uses Utah courts. Decide whether studios should arbitrate too, and whether to add a jury waiver.
- **Liability caps differ:** Terms of Use: the greater of $50 or six months of fees; Customer Agreement: fees paid in
  the 12 months before the claim ($480 to $2,460 a year). Confidentiality breaches are uncapped (template structure);
  consider a separate cap for data incidents.
- **When a subscription ends without the studio deleting itself:** how long data is kept, whether it can still be
  exported while read-only, and whether the desktop app keeps working.
- **Studios billed by arrangement (no card):** their terms and how they accept.
- **Sales tax:** which states PointeHQ collects in.
- **Support hours / response times**, if any are promised.
- **Publicity:** keep or drop the right to list a studio as a customer (and its logo).
- **Marketing email:** whether PointeHQ will send any (the opt-out is written as conditional).
- **Price changes and agreement updates** on 30 days' notice; termination without cause on 30 days' notice.
- **Gaming the tiers:** a clause against marking active students inactive to drop a tier.
- **Paper alternative to e-signing:** handled through the studio; any fee or consequence?

## For the lawyer
- **COPPA:** PointeHQ serves studios, which hold children's data and get families' consent through their own
  enrollment; children check in at the kiosk on the studio's behalf. Confirm the approach and what studios must do.
- **Minors and the Terms:** whether a parent can accept the Terms (including arbitration) for a child; students aged
  16–17 who get their own account if a studio lowers the adult age (it can be 16 to 21).
- **Health information:** medical notes and documents. Confirm studios aren't HIPAA covered entities (and the PT portal,
  Phase 7, stays blocked until that's reviewed); state health-data laws.
- **State privacy laws:** whether PointeHQ meets their size thresholds; the drafts are written to work either way. Is
  email enough for requests, or is a web form or toll-free number needed?
- **Deletion requests vs. records kept unchanged:** signed forms and the studio's books can't be edited; how an
  individual's deletion request applies to them.
- **Breach notice timing:** "without undue delay" is kept; set a fixed limit if needed (e.g. 72 hours).
- **Audits:** PointeHQ has no SOC 2 report; the DPA offers a written questionnaire first.
- **Subprocessors:** whether Stripe (studios' own accounts) and Cloudflare (DNS only) belong on the list.
- **Security promises:** the DPA lists only what's built (per-studio encryption, separate key database, hashing,
  permissions, HTTPS, logs, encrypted backups, deletion); it leaves out what isn't (intrusion detection, password
  history, a disaster-recovery plan). Who owns patching, change control and incident response.
- **Release clause** (Terms): narrowed to claims about studios, other users and third parties; California §1542 kept.
- **Cookies:** no banner, since the only cookie is strictly necessary; Global Privacy Control honored where required.
- **Accessibility:** the Terms name WCAG 2.1 AA as the target; confirm it's tested against.
