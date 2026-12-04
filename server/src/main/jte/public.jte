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
@param String[] legal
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
    <section class="home-hero">
        <div class="home-copy">
            <h1>Built with a ballet studio, for dance studios</h1>
            <p class="lead">Classes, students, tuition, productions, costumes and auditions, with a check-in kiosk that works on any tablet or computer. Run from one place.</p>
            <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a><a class="button" href="/pricing">See pricing</a></p>
        </div>
        <figure class="home-preview" aria-label="A week on the PointeHQ schedule: classes, a rehearsal, a cancelled class, a studio booking and a one-off workshop">
            <div class="preview-bar" aria-hidden="true"><b>Week of 11/30</b><span>Month</span><span class="on">Week</span><span>Day</span></div>
            <div class="preview-week" aria-hidden="true">
                <div class="preview-day"><h3>Mon 11/30</h3>
                    <div class="cal-card k-classes"><div class="cal-time">4:30 – 5:30 PM</div><div class="cal-name">Ballet 1</div><div class="cal-detail">Studio A · Maria Petrova</div></div>
                    <div class="cal-card k-classes"><div class="cal-time">5:30 – 7:00 PM</div><div class="cal-name">Contemporary</div><div class="cal-detail">Studio B · John Doe</div></div>
                    <div class="cal-card k-rehearsals"><div class="cal-time">7:00 – 8:30 PM</div><div class="cal-name">Act 1 Party Scene</div><div class="cal-detail">Nutcracker · Studio A</div></div>
                </div>
                <div class="preview-day"><h3>Tue 12/01</h3>
                    <div class="cal-card k-classes cancelled"><div class="cal-time">6:00 – 7:30 PM</div><div class="cal-name">Pointe</div><div class="cal-note">Cancelled</div></div>
                </div>
                <div class="preview-day"><h3>Wed 12/02</h3>
                    <div class="cal-card k-classes"><div class="cal-time">5:00 – 6:00 PM</div><div class="cal-name">Ballet 1</div><div class="cal-detail">Studio A · Level 1</div></div>
                    <div class="cal-card k-classes"><div class="cal-time">5:30 – 7:00 PM</div><div class="cal-name">Contemporary</div><div class="cal-detail">Studio B</div></div>
                </div>
                <div class="preview-day"><h3>Fri 12/04</h3>
                    <div class="cal-card k-bookings"><div class="cal-time">4:00 – 5:00 PM</div><div class="cal-name">Studio booking</div><div class="cal-detail">Studio B</div></div>
                </div>
                <div class="preview-day"><h3>Sat 12/05</h3>
                    <div class="cal-card k-classes"><div class="cal-time">10:00 – 11:00 AM</div><div class="cal-name">Jazz</div><div class="cal-detail">Studio A</div></div>
                    <div class="cal-card k-one-off"><div class="cal-time">2:00 – 3:00 PM</div><div class="cal-name">Stretch Workshop</div><div class="cal-detail">One-off · Studio B</div></div>
                </div>
            </div>
        </figure>
    </section>
    <section class="features" aria-labelledby="included">
        <h2 id="included">What's included</h2>
        <div class="feature-list">
            <div><h3>Students and tuition</h3><p>Profiles, levels, medical notes and measurements. Balances, payments and statements, with card payments straight to your studio's Stripe account.</p></div>
            <div><h3>Schedules</h3><p>Weekly classes, one-day changes, rehearsals and studio bookings, with conflicts caught before they happen.</p></div>
            <div><h3>Kiosk check-in</h3><p>Students check in with their name and PIN on any device. It keeps working when the internet drops.</p></div>
            <div><h3>Productions</h3><p>Casting, costumes, auditions and company ranks, with every printout you need as a PDF.</p></div>
            <div><h3>Parents</h3><p>Parents see schedules, class changes, balances and messages, update contact details, and pay by card.</p></div>
            <div><h3>Your website</h3><p>Paste your class schedule and a trial-class form into Wix, Squarespace or WordPress.</p></div>
        </div>
    </section>
@elseif(page.equals("pricing"))
    <h1>Pricing</h1>
    <section class="block">
        <h2>Everything included, priced by your number of students</h2>
        <div class="tablewrap"><table>
            <thead><tr><th scope="col">Students</th><th scope="col">Price</th></tr></thead>
            <tbody>@for(var tier : tiers)<tr><td>${tier[0]}</td><td>${tier[1]}</td></tr>@endfor</tbody>
        </table></div>
        <ul class="terms">
            <li>Every feature, unlimited admins, the kiosk, parent accounts and website embeds</li>
            <li>Students are counted before each monthly renewal; inactive students don't count</li>
            <li>A loyalty discount of 2% off for every 3 months subscribed, up to 20%, kept when your tier changes</li>
            <li>Cancel any time</li>
            <li>If a payment fails you have ${graceDays} days to fix it; after that your studio is read-only until it's paid. Your data is never deleted for a missed payment</li>
        </ul>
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
        <div class="field"><label class="check"><input type="checkbox" name="terms" value="yes" required> For my studio, which I'm allowed to sign for, I agree to the <a href="/customer-agreement">Customer Agreement</a> and its <a href="/data-processing">Data Processing Addendum</a>, and I've read the <a href="/terms">Terms of Use</a> and the <a href="/privacy">Privacy Policy</a>.</label></div>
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
@elseif(legal != null)
    <h1>${legal[0]}</h1>
    <section class="block prose legal">$unsafe{legal[1]}</section>
@endif
</main>
<footer class="sitefoot">
    <a href="/privacy">Privacy Policy</a>
    <a href="/terms">Terms of Use</a>
    <a href="/customer-agreement">Customer Agreement</a>
    <a href="/data-processing">Data Processing Addendum</a>
</footer>
</body>
</html>
