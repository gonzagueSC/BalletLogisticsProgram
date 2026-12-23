# Going live fast: pointehq.com on the web

The shortest path to a public `https://pointehq.com` with working studio addresses. Everything here is your accounts and
your money, so you do it; the full list (Stripe, email, kiosks, the studio's data) stays in `LAUNCH_CHECKLIST.md`.

**Cloudflare alone isn't enough.** Cloudflare holds the domain and its DNS (the address book). The server itself has to
run somewhere: a host that runs the `Dockerfile` with PostgreSQL. This guide uses Render, the one the checklist plans for.

About an hour of clicking, plus up to an hour for the certificate.

## 0. Before you start (needs me)
- [ ] Say yes to pushing branch `Migration` (batch 4 isn't on GitHub yet). Render builds from GitHub.

## 1. Domain (Cloudflare)
- [ ] Cloudflare > Domain Registration > Register `pointehq.com` (about $10/year). Turn on 2-step sign-in.

## 2. Hosting (Render)
- [ ] Sign up at render.com with GitHub, 2-step sign-in on, and a spending alert.
- [ ] New > **PostgreSQL**: name `pointehq-db`, version 17, plan Basic or higher (the free one is deleted after 30 days).
- [ ] New > **PostgreSQL** again: `pointehq-keys`, same region. This one holds each studio's key, kept apart on purpose.
- [ ] New > **Web Service** > the repository, branch `Migration`, runtime **Docker**, same region, plan Starter or
      higher. Health check path `/health`.
- [ ] Its **Environment** (copy each database's *Internal* URL pieces from its page; the URL starts `jdbc:postgresql://`):

| Name | Value |
|---|---|
| `BASE_DOMAIN` | `pointehq.com` |
| `SECURE` | `true` |
| `TZ` | `America/Denver` (or your zone) |
| `TRUST_PROXY` | `render` (the visitor's real address, for sign-in limits and signatures) |
| `DATABASE_URL` / `DATABASE_USER` / `DATABASE_PASSWORD` | from `pointehq-db` (`jdbc:postgresql://<host>:5432/<database>`) |
| `KEYS_DATABASE_URL` / `KEYS_DATABASE_USER` / `KEYS_DATABASE_PASSWORD` | from `pointehq-keys` |
| `MASTER_KEY` | run `openssl rand -base64 32` once; save it in your password manager first. Lose it and no studio can be read |
| `OPS_PASSWORD` | `openssl rand -base64 24`, saved too: your operator page at `/ops` |

  Leave the Stripe and Resend settings out for tonight: the site runs without them, with sign-up and payments turned
  off and emails recorded at `/ops` instead of sent. Add them later (checklist 4b and 4c).
- [ ] Deploy. The log should say the server started; `https://<name>.onrender.com/health` shows `ok`.

## 3. Point the domain at it
- [ ] Render > the web service > Settings > Custom Domains: add `pointehq.com`, then `*.pointehq.com` (studios'
      addresses), then `www.pointehq.com`.
- [ ] Render shows the records. In Cloudflare > DNS, add each one with the proxy **off (grey cloud, "DNS only")**:
  - CNAME `@` → `<name>.onrender.com`
  - CNAME `*` → `<name>.onrender.com`
  - CNAME `www` → `<name>.onrender.com`
  - CNAME `_acme-challenge` → the `….verify.renderdns.com` value Render gives (lets it issue the wildcard certificate)
- [ ] Back in Render press Verify on each. When the certificates show issued, open `https://pointehq.com` and
      `https://anything.pointehq.com/health`.

## 4. Before you tell anyone
- [ ] `/privacy` and `/terms` are drafts marked "Draft"; have them reviewed before real studios sign up.
- [ ] Studio accounts: with Stripe off, nobody can sign up on their own; you create the first studio with the Importer
      (checklist section 6) or once Stripe is set up.
