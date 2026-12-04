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
@param java.util.List<server.Showcase.Scene> scenes
@param java.util.List<String[]> quotes
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>PointeHQ · Studio management for dance schools</title>
    <meta name="description" content="Students, schedules, tuition, productions and a check-in kiosk for dance studios, in one place.">
    @if(page.equals("welcome") && !ready)<meta http-equiv="refresh" content="3">@endif
    <link rel="stylesheet" href="/static/app.css">
    @if(page.equals("home"))<script src="/static/kiosk.js" defer></script><script src="/static/showcase.js" defer></script>@endif
</head>
<body class="${page.equals("home") ? "public home" : "public"}">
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
    <section class="story" aria-label="A tour of PointeHQ">
        <div class="stage" aria-hidden="true" inert>
            <div class="device">
                <div class="device-bar">riverside.pointehq.com</div>
                <div class="device-view">
                    @for(var scene : scenes)
                        <div class="screen${scene.key().equals("kiosk") ? " on" : ""}" data-scene="${scene.key()}">
                            @if(scene.views().isEmpty())
                                <div class="kiosk"><div id="app" data-studio="${server.Showcase.STUDIO}" data-demo=""><h1>${server.Showcase.STUDIO}</h1></div></div>
                            @else
                                @template.top(frame = scene.frame())
                                @for(int i = 0; i < scene.views().size(); i++)
                                    <div class="screen-main part${i == 0 ? " on" : ""}">@template.blocks(view = scene.views().get(i), csrf = "")</div>
                                @endfor
                            @endif
                        </div>
                    @endfor
                </div>
            </div>
        </div>
        <div class="chapters">
            <div class="chapter intro" data-scene="kiosk" data-still="">
                <div class="chapter-copy">
                    <h1>Built with a ballet studio, for dance studios</h1>
                    <p class="lead">Check-in, schedules, tuition, parents, shows and printing, run from one place. What you see here is the real app, with sample data.</p>
                    <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a><a class="button" href="/pricing">See pricing</a></p>
                </div>
            </div>
            <div class="chapter" data-scene="kiosk">
                <div class="chapter-copy"><p class="kicker">Kiosk check-in</p><h2>Students check themselves in</h2>
                    <p>Each student signs in with their name and a PIN they chose, then taps their class. It runs on any tablet or computer, and if the internet drops, check-ins are saved and sent once it's back.</p></div>
            </div>
            <div class="chapter" data-scene="schedules">
                <div class="chapter-copy"><p class="kicker">Schedules</p><h2>Every class, rehearsal and booking on one calendar</h2>
                    <p>Month, week and day views for staff and parents. One-day changes and cancellations show up where people look, and conflicts are caught before they're booked.</p></div>
            </div>
            <div class="chapter" data-scene="books">
                <div class="chapter-copy"><p class="kicker">Tuition and books</p><h2>Tuition that keeps its own books</h2>
                    <p>Every charge and payment lands in a double-entry ledger that's never edited, only reversed, so the numbers always add up. Families pay by card straight into your studio's Stripe account.</p></div>
            </div>
            <div class="chapter" data-scene="parents">
                <div class="chapter-copy"><p class="kicker">Parent portal</p><h2>Parents see what's theirs, and nothing else</h2>
                    <p>Schedules, class changes, balances and messages for their own children. They update contact details, sign forms with their name, upload medical documents and pay by card.</p></div>
            </div>
            <div class="chapter" data-scene="shows">
                <div class="chapter-copy"><p class="kicker">Shows</p><h2>From auditions to curtain call</h2>
                    <p>Score auditions, cast every role, schedule rehearsals and keep track of costumes, all tied to the production.</p></div>
            </div>
            <div class="chapter" data-scene="printing">
                <div class="chapter-copy"><p class="kicker">Printing</p><h2>Anything on paper, the way you want it</h2>
                    <p>Choose what each printout includes, filter by studio, level or teacher, save your choices as a preset and download a PDF.</p></div>
            </div>
        </div>
    </section>
    @if(!quotes.isEmpty())
        <section class="quotes" aria-labelledby="quotes">
            <h2 id="quotes">From the studios using it</h2>
            @for(var q : quotes)<figure><blockquote>${q[0]}</blockquote><figcaption>${q[1]}</figcaption></figure>@endfor
        </section>
    @endif
    <section class="also" aria-labelledby="also">
        <h2 id="also">Also in every plan</h2>
        <div class="feature-list">
            <div><h3>Your website</h3><p>Paste your class schedule and a trial-class form into Wix, Squarespace or WordPress.</p></div>
            <div><h3>Locked to your studio</h3><p>Each studio's data is encrypted with its own key. When a studio is deleted, its key is destroyed, so even old backups can't be read.</p></div>
            <div><h3>Bring your data</h3><p>Already on the PointeHQ desktop app? Upload your data folder and pick up where you left off.</p></div>
        </div>
    </section>
    <section class="closing">
        <h2>Bring your studio to PointeHQ</h2>
        <p class="lead">Every feature in every plan, from $40 a month.</p>
        <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a><a class="button" href="/pricing">See pricing</a></p>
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
