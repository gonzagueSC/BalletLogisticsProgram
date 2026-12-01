@import java.util.Map
@param String page
@param java.util.List<String[]> tiers
@param String baseDomain
@param String csrf
@param Map<String, String> sent
@param String error
@param String studio
@param boolean ready
@param int graceDays
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>PointeHQ · Studio management for dance schools</title>
    <meta name="description" content="Students, schedules, tuition, productions and a check-in kiosk for dance studios, in one place.">
    @if(page.equals("welcome") && !ready)<meta http-equiv="refresh" content="3">@endif
    <link rel="stylesheet" href="/static/app.css">
</head>
<body class="public">
<header class="top">
    <a class="studio" href="/">PointeHQ</a>
    <nav aria-label="Site">
        <a href="/" class="${page.equals("home") ? "current" : ""}">Home</a>
        <a href="/pricing" class="${page.equals("pricing") ? "current" : ""}">Pricing</a>
        <a href="/signup" class="${page.equals("signup") ? "current" : ""}">Sign up</a>
    </nav>
</header>
<main>
@if(page.equals("home"))
    <section class="hero">
        <h1>Run your dance studio from one place.</h1>
        <p class="lead">Students, class schedules, tuition, productions, costumes and auditions, with a check-in kiosk that works on any tablet or computer. Built with a ballet studio, for studios.</p>
        <p><a class="button primary" href="/signup">Start your studio</a> <a class="button" href="/pricing">See pricing</a></p>
    </section>
    <section class="grid">
        <div class="block"><h2>Students and tuition</h2><p class="note">Profiles, levels, medical notes and measurements. Balances, payments and statements, with card payments straight to your studio's Stripe account.</p></div>
        <div class="block"><h2>Schedules</h2><p class="note">Weekly classes, one-day changes, rehearsals and studio bookings, with conflicts caught before they happen.</p></div>
        <div class="block"><h2>Kiosk check-in</h2><p class="note">Students check in with their name and PIN on any device. It keeps working when the internet drops.</p></div>
        <div class="block"><h2>Productions</h2><p class="note">Casting, costumes, auditions and company ranks, with every printout you need as a PDF.</p></div>
        <div class="block"><h2>Parents</h2><p class="note">Parents see schedules, class changes, balances and messages, update contact details, and pay by card.</p></div>
        <div class="block"><h2>Your website</h2><p class="note">Paste your class schedule and a trial-class form into Wix, Squarespace or WordPress.</p></div>
    </section>
@elseif(page.equals("pricing"))
    <h1>Pricing</h1>
    <section class="block">
        <h2>Everything included, priced by your number of students</h2>
        <div class="tablewrap"><table>
            <thead><tr><th scope="col">Students</th><th scope="col">Price</th></tr></thead>
            <tbody>@for(var tier : tiers)<tr><td>${tier[0]}</td><td>${tier[1]}</td></tr>@endfor</tbody>
        </table></div>
        <p class="note">Students are counted before each monthly renewal (inactive students don't count). Staying earns a loyalty discount: 2% off for every 3 months subscribed, up to 20%, kept when your tier changes. Every feature, unlimited admins, the kiosk, parent accounts and website embeds. Cancel any time. If a payment fails you have ${graceDays} days to fix it; after that your studio becomes read-only until it's paid. Your data is never deleted for a missed payment.</p>
        <p><a class="button primary" href="/signup">Start your studio</a></p>
    </section>
@elseif(page.equals("signup"))
    <h1>Start your studio</h1>
    <form method="post" action="/signup" class="form" enctype="multipart/form-data">
        <input type="hidden" name="csrf" value="${csrf}">
        @if(error != null)<p class="error" role="alert">${error}</p>@endif
        <div class="field"><label for="name">Studio name</label><input id="name" name="name" value="${sent.getOrDefault("name", "")}" maxlength="80" required></div>
        <div class="field"><label for="subdomain">Web address</label><input id="subdomain" name="subdomain" value="${sent.getOrDefault("subdomain", "")}" maxlength="40" pattern="[a-z0-9]([a-z0-9-]*[a-z0-9])?" required aria-describedby="subdomain-hint">
            <p class="note" id="subdomain-hint">Lowercase letters, digits and hyphens. Your studio will be at <strong>yourname.${baseDomain}</strong>.</p></div>
        <div class="field"><label for="email">Your email</label><input id="email" name="email" type="email" value="${sent.getOrDefault("email", "")}" maxlength="200" autocomplete="email" required></div>
        <fieldset class="field">
            <legend>How do you want to start?</legend>
            <label class="check"><input type="radio" name="start" value="fresh" checked="${!"import".equals(sent.get("start"))}"> Start fresh</label>
            <label class="check"><input type="radio" name="start" value="import" checked="${"import".equals(sent.get("start"))}"> Bring my data from the PointeHQ desktop app</label>
        </fieldset>
        <div class="field"><label for="username">Admin username <span class="note">(starting fresh)</span></label><input id="username" name="username" value="${sent.getOrDefault("username", "")}" maxlength="40" autocomplete="username"></div>
        <div class="field"><label for="password">Password <span class="note">(starting fresh; at least 10 characters)</span></label><input id="password" name="password" type="password" maxlength="200" autocomplete="new-password"></div>
        <div class="field"><label for="data">Desktop data, as a .zip <span class="note">(bringing your data)</span></label><input id="data" name="data" type="file" accept=".zip,application/zip" aria-describedby="data-hint">
            <p class="note" id="data-hint">Close the desktop app, then compress its data folder: on a Mac, right-click "Data Management App" in ~/Library/Application Support and choose Compress; on Windows, right-click it in %APPDATA% and choose Send to &gt; Compressed (zipped) folder. Sign in afterwards with your desktop usernames and passwords.</p></div>
        <div class="field"><label class="check"><input type="checkbox" name="terms" value="yes" required> I agree to the <a href="/terms">terms</a> and the <a href="/privacy">privacy policy</a>.</label></div>
        <button type="submit" class="primary">Continue to payment</button>
    </form>
@elseif(page.equals("welcome"))
    <section class="block">
        @if(ready)
            <h1>Your studio is ready</h1>
            <p><a class="button primary" href="https://${studio}.${baseDomain}/login">Open ${studio}.${baseDomain}</a></p>
        @else
            <h1>Setting up your studio…</h1>
            <p class="note">We're waiting for Stripe to confirm the payment. This page refreshes by itself; it usually takes a few seconds.</p>
        @endif
    </section>
@elseif(page.equals("privacy"))
    <h1>Privacy policy</h1>
    <section class="block prose">
        <p class="note">Draft: to be reviewed before launch.</p>
        <h2>What we hold</h2>
        <p>For each studio: the records the studio enters about its students, families, staff, classes, tuition, productions and costumes, including medical notes and costume measurements; admin and parent sign-in names with passwords stored only as one-way hashes; and records of payments. Card details are entered on Stripe's pages and never reach PointeHQ.</p>
        <h2>Who can see it</h2>
        <p>The studio's own admins, according to the roles the studio sets. Parents see only their own children's schedules, balances, messages and details. PointeHQ staff access a studio's data only to provide support the studio asks for, or to keep the service running and secure.</p>
        <h2>Where it is kept</h2>
        <p>In an encrypted, access-restricted database at our hosting provider, with daily encrypted backups. Payments are handled by Stripe.</p>
        <h2>Your choices</h2>
        <p>A studio's data is encrypted with its own key. Its top-level admin can download a full copy at any time (a folder the PointeHQ desktop app opens) or delete the studio: it becomes read-only for 30 days, in case it was a mistake, and then its key and data are destroyed. Backup copies can't be read without that key, and the key's own backups are gone within 7 more days. Parents can ask their studio to correct or remove their details.</p>
        <h2>Contact</h2>
        <p>Questions about privacy: write to the address on your invoice.</p>
    </section>
@elseif(page.equals("terms"))
    <h1>Terms of service</h1>
    <section class="block prose">
        <p class="note">Draft: to be reviewed before launch.</p>
        <h2>The service</h2>
        <p>PointeHQ provides studio management software as a monthly subscription, billed through Stripe. You can cancel at any time; the subscription ends at the close of the period you paid for.</p>
        <h2>Payments</h2>
        <p>If a payment fails, you have ${graceDays} days to update your card. After that the studio becomes read-only until it's paid. Your data is never deleted for a missed payment.</p>
        <h2>Your data</h2>
        <p>Your studio's data belongs to your studio. You're responsible for having the right to enter it, including families' consent where it's needed. You can ask for a full copy of it at any time.</p>
        <h2>Acceptable use</h2>
        <p>Don't use PointeHQ to break the law, to send spam, or to try to reach another studio's data.</p>
    </section>
@endif
</main>
<footer class="sitefoot">
    <a href="/privacy">Privacy policy</a>
    <a href="/terms">Terms</a>
</footer>
</body>
</html>
