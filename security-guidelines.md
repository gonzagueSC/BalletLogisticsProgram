# Security Guidelines

_Last updated 2026-11-29. Drop this file into a repo (e.g. `claude/security-guidelines.md`), a Claude Project, `CLAUDE.md`, or a Cursor rules file._

## TL;DR
Most real breaches in AI-built apps come from the same few mistakes: secrets in the client or repo, missing ownership checks on the server, databases left open, unverified webhooks, and unvetted dependencies. Treat AI-generated code like a pull request from a fast junior developer: it runs, but nothing is trusted until you've reviewed it.

---

## 1. Rules for AI coding assistants
Paste this section into `CLAUDE.md` / system prompts / rules files as-is.

- Never hard-code secrets, API keys, tokens, or passwords. Read them from environment variables on the server.
- Never put a secret in client code (mobile app, web frontend, `EXPO_PUBLIC_*`, `NEXT_PUBLIC_*`, `VITE_*`). Anything shipped to a device is public.
- Every endpoint that reads or changes user data must check, on the server, that the requesting user owns that data or has the role for it. Being logged in is not enough.
- Never rely on the UI to hide or block something. The server enforces every rule.
- Validate all input on the server (type, length, range, allowed values) with a schema.
- Use parameterized queries or the ORM/ODM. Never build queries by string concatenation. Never pass raw request bodies into a database filter.
- Never add a dependency without saying so and naming the exact package. Prefer well-known, maintained packages.
- Error responses to clients must be generic. Details go to server logs only, without secrets or personal data.
- Verify the signature or auth header on every incoming webhook.
- Write a test for every access rule: user A must not be able to read, edit, or delete user B's data.
- Point out any security concern you notice, even outside the task.

---

## 2. Vibe-coding workflow checklist
- [ ] Ask for security in the prompt ("follow secure-coding best practices, check authorization on every route"). Research found this alone cuts vulnerabilities roughly in half.
- [ ] Keep changes small and review every diff before committing. Don't accept code you can't explain.
- [ ] Security gets worse over many revision rounds of the same code. After a feature has gone through 5+ AI iterations, do a dedicated security pass on it.
- [ ] Build security in from the start; it is very hard to bolt on later.
- [ ] Before launch, run a full audit against sections 3–10 and the OWASP lists in section 12.
- [ ] Don't paste production secrets, customer data, or private keys into any AI chat.

---

## 3. Secrets
- [ ] Secrets live only in server environment variables or a secrets manager. `.env` files are in `.gitignore`.
- [ ] Commit a `.env.example` with variable names and fake values only.
- [ ] Enable GitHub secret scanning + push protection on every repo.
- [ ] Add a pre-commit secret scanner (e.g. `gitleaks`).
- [ ] If a secret was ever committed or exposed: **rotate it immediately**. Deleting the commit is not enough; git history and forks keep it.
- [ ] Use separate keys for development and production. Use the least-privileged key that works (read-only, scoped buckets).
- [ ] Set spending limits/alerts on every paid API (cloud, AI, SMS, email) so a leaked key can't run up an unlimited bill.
- [ ] Don't ship placeholder or test keys to production.

## 4. Authentication
- [ ] Use a proven auth provider or library. Don't invent your own.
- [ ] Hash passwords with Argon2id or bcrypt. Never store or log plain passwords.
- [ ] Verify third-party ID tokens on the server (signature, issuer, audience, expiry), e.g. Google Sign-In.
- [ ] JWTs: verify signature, pin the algorithm, enforce short expiry, support revocation for logout/password change.
- [ ] Rate-limit login, signup, password-reset, and verification-code endpoints. A 6-digit code without rate limiting can be brute-forced.
- [ ] Reset/verification codes: single use, short expiry, invalidated after a few wrong attempts.
- [ ] Don't reveal whether an email exists ("If that account exists, we sent a code").
- [ ] Mobile: store tokens in the secure keychain (`expo-secure-store` / Keychain / Keystore), not AsyncStorage or plain files.

## 5. Authorization (access control) — the #1 risk
- [ ] Every query for user data is scoped by the authenticated user's ID taken from the token, never from the request body or URL.
- [ ] Check ownership on read, update, delete, export, share, and restore-from-trash.
- [ ] Check roles for admin/teacher-only actions on the server.
- [ ] Use unguessable IDs (UUIDs) for shareable resources, but still check access. Unguessable is not authorization.
- [ ] Public/shared content: return only the fields meant to be public.
- [ ] Paid features: check the entitlement on the server, not just in the app.
- [ ] Tests: cross-user access attempts return 403/404.
- [ ] Database-level rules where the platform supports them (e.g. Supabase Row Level Security on every table, with policies). If clients talk to the database directly, this is mandatory.

## 6. Input, output, and injection
- [ ] Validate every request with a schema (Pydantic, Zod, etc.). Reject unknown fields.
- [ ] SQL: parameterized queries only.
- [ ] MongoDB/NoSQL: never pass user objects straight into filters (blocks `{"$ne": null}` style operator injection). Cast values to expected types.
- [ ] Never pass user input to shell commands, `eval`, `exec`, or template rendering.
- [ ] Escape output in HTML (XSS). Avoid `dangerouslySetInnerHTML` / raw HTML; sanitize if unavoidable.
- [ ] Limit request body size, string lengths, list lengths, and numeric ranges (prevents abuse and overflow).
- [ ] Server-side requests to user-supplied URLs (SSRF): allow-list hosts or don't do it.

## 7. File uploads and storage
- [ ] Upload via short-lived presigned URLs generated by the server.
- [ ] The server chooses the storage key (namespaced by user ID). Never let the client choose arbitrary paths.
- [ ] Enforce allowed content types and maximum size.
- [ ] Buckets are private by default; serve files through signed URLs or a checked endpoint.
- [ ] Never execute or render uploaded files on your own domain without sanitizing.

## 8. Payments and webhooks
- [ ] Verify every webhook (signature or shared authorization header). Reject unverified calls.
- [ ] Make webhook handlers idempotent (the same event delivered twice changes nothing).
- [ ] Grant paid access from verified server-side events or the provider's API, never from a client "I paid" call.
- [ ] Never handle raw card data yourself; use the provider's SDK/checkout.

## 9. Configuration and infrastructure
- [ ] Debug mode, stack traces, and dev endpoints are off in production.
- [ ] HTTPS everywhere; HSTS on web.
- [ ] CORS: list exact allowed origins. Never `*` together with credentials.
- [ ] Security headers on web (CSP, X-Content-Type-Options, frame-ancestors).
- [ ] Don't expose `.git`, `.env`, source maps, backups, or admin panels publicly.
- [ ] Database not reachable from the public internet; app connects with a least-privilege user.
- [ ] Rate-limit expensive and public endpoints.
- [ ] Back up the database and test restoring.

## 10. Dependencies and supply chain
- [ ] Before adding a package, confirm it exists, is maintained, has real usage, and is spelled correctly. AI sometimes invents package names, and attackers register them ("slopsquatting").
- [ ] Commit lockfiles (`package-lock.json`, `poetry.lock`/pinned `requirements.txt`).
- [ ] Run `npm audit` and `pip-audit` regularly; enable Dependabot.
- [ ] Avoid loading code or assets at runtime from third-party hosts you don't control.
- [ ] Remove unused dependencies.

## 11. Logging, errors, monitoring
- [ ] Log security events: logins, failed logins, password resets, permission denials, payment changes.
- [ ] Never log passwords, tokens, codes, full card numbers, or unnecessary personal data.
- [ ] Clients get generic error messages; details stay server-side.
- [ ] Handle failures safely: if a check errors, deny access (fail closed).
- [ ] Set up alerts for spikes in errors, failed logins, or API spend.

## 12. Mobile-specific
- [ ] Assume the app binary can be decompiled. No secrets, no hidden admin switches, no trust in client-side checks.
- [ ] Sensitive data on device goes in secure storage; minimize what's cached.
- [ ] Validate deep links before acting on them.
- [ ] Request only the permissions you need.
- [ ] Provide in-app account deletion (App Store requirement).

## 13. Privacy and compliance
- [ ] Collect the minimum data needed; know where all personal data lives.
- [ ] Publish a Privacy Policy and Terms of Use before launch.
- [ ] Under-13 users trigger COPPA (US); EU users trigger GDPR. Age-gate if needed.
- [ ] Let users export and delete their data.

## 14. If the app uses an LLM
- [ ] Treat model output as untrusted input (validate before using it in queries, HTML, or actions).
- [ ] Prompt injection is the #1 LLM risk: content from users, files, or web pages can contain instructions. Never let the model take sensitive actions or see other users' data based on that content alone.
- [ ] No secrets in prompts. Call AI APIs only from the server.
- [ ] Rate-limit and cap spend per user.
- [ ] Don't train on user data without explicit consent.

---

## 15. Pre-launch audit
- [ ] Search the repo and git history for secrets (`gitleaks detect`).
- [ ] Decompile/inspect the app bundle for keys.
- [ ] List every endpoint; confirm auth + ownership check + input validation on each.
- [ ] Try accessing another user's data with your own token.
- [ ] Try hitting endpoints with no token.
- [ ] Send a fake webhook; confirm it's rejected.
- [ ] Confirm debug off, generic errors, CORS correct.
- [ ] `npm audit` / `pip-audit` clean or triaged.
- [ ] Check spend limits and alerts are set.

---

## Reference lists
**OWASP Top 10:2025 (web):** A01 Broken Access Control · A02 Security Misconfiguration · A03 Software Supply Chain Failures · A04 Cryptographic Failures · A05 Injection · A06 Insecure Design · A07 Authentication Failures · A08 Software or Data Integrity Failures · A09 Logging & Alerting Failures · A10 Mishandling of Exceptional Conditions

**OWASP Mobile Top 10 (2024):** M1 Improper Credential Usage · M2 Inadequate Supply Chain Security · M3 Insecure Authentication/Authorization · M4 Insufficient Input/Output Validation · M5 Insecure Communication · M6 Inadequate Privacy Controls · M7 Insufficient Binary Protections · M8 Security Misconfiguration · M9 Insecure Data Storage · M10 Insufficient Cryptography

**OWASP Top 10 for LLM Applications:** led by Prompt Injection, then Sensitive Information Disclosure and Supply Chain.

## Sources
- OWASP Top 10:2025 — https://owasp.org/Top10/2025/
- OWASP Mobile Top 10 — https://owasp.org/www-project-mobile-top-10/
- Kaspersky, "The hidden dangers of AI coding" — https://www.kaspersky.com/blog/vibe-coding-2025-risks/54584/
- The Register, Lovable app exposed 18K users (2026-02-27) — https://www.theregister.com/2026/02/27/lovable_app_vulnerabilities
- The Next Web, Lovable / vibe-coding security — https://thenextweb.com/news/lovable-vibe-coding-security-crisis-exposed
- Inc., "The Security Vulnerabilities to Watch for When You're Vibe Coding" — https://www.inc.com/harry-guinness/the-security-vulnerabilities-to-watch-for-when-youre-vibe-coding/91226483
