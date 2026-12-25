@import java.util.Map
@param String page
@param java.util.List<String[]> tiers
@param int campus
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
@param String slide
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${legal != null ? legal[0] + " · PointeHQ" : page.equals("pricing") ? "Pricing · PointeHQ" : page.equals("signup") ? "Start your studio · PointeHQ" : page.equals("welcome") ? "Welcome · PointeHQ" : "PointeHQ · Studio management for dance schools"}</title>
    <meta name="description" content="Students, schedules, tuition, productions and a check-in kiosk for dance studios, in one place.">
    @if(page.equals("welcome") && !ready)<meta http-equiv="refresh" content="3">@endif
    <style>$unsafe{slide}</style>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/static/public.css">
    <%-- Paint only once the bar is here, or a slow page skips the tab's slide. --%>
    <link rel="expect" href="#top" blocking="render">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    @if(page.equals("home"))<script src="/static/kiosk.js" defer></script><script src="/static/showcase.js" defer></script>@endif
</head>
<body class="${page.equals("home") ? "public home" : "public"}">
<header class="top" id="top">
    <a class="studio brand" href="/"><svg class="mark" viewBox="56 30 160 208" aria-hidden="true"><defs><linearGradient id="satin" x1="0" y1="34" x2="0" y2="234" gradientUnits="userSpaceOnUse"><stop offset=".35" stop-color="#E3C3D6"/><stop offset="1" stop-color="#F08DB0"/></linearGradient></defs><path fill="url(#satin)" d="M68 34H114L90 234Z"/><path fill="url(#satin)" fill-rule="evenodd" d="M90 34H146A61 61 0 0 1 146 156H90ZM112 66V124H144A29 29 0 0 0 144 66Z"/></svg>PointeHQ</a>
    <nav aria-label="Site">
        @for(var tab : java.util.List.of(new String[]{ "home", "/", "Home" }, new String[]{ "pricing", "/pricing", "Pricing" }, new String[]{ "signup", "/signup", "Sign up" }))
            <a href="${tab[1]}" aria-current="${page.equals(tab[0]) ? "page" : null}">@if(page.equals(tab[0]))<span class="tab"></span>@endif${tab[2]}</a>
        @endfor
    </nav>
</header>
<main>
@if(page.equals("home"))
    <section class="story" aria-label="A tour of PointeHQ">
        <div class="stage" aria-hidden="true" inert>
            <div class="lights"><span class="beam beam-left"></span><span class="beam beam-right"></span></div>
            <div class="glow"></div>
            <div class="floor"></div>
            <div class="device">
                <div class="device-bar"><span class="device-dots"><i></i><i></i><i></i></span><span class="device-url">riverside.pointehq.com<span class="device-path">/kiosk</span></span><span class="device-progress"></span></div>
                <div class="device-view">
                    @for(var scene : scenes)
                        <div class="screen${scene.key().equals("kiosk") ? " on" : ""}" data-scene="${scene.key()}" data-path="${scene.frame() == null ? "/kiosk" : scene.frame().current()}">
                            @if(scene.key().equals("register"))
                                @template.top(frame = scene.frame())
                                <div class="screen-main part on">
                                    <div class="pagehead"><h1>Register</h1></div>
                                    <div class="register">
                                        <section class="block"><h2>Quick add</h2>
                                            <div class="register-tiles">@for(var t : server.Showcase.TILES)<button type="button" class="register-tile"><span>${t[0]}</span><span class="register-price">${t[1]}</span></button>@endfor</div>
                                        </section>
                                        <section class="block register-cart"><h2>Cart</h2>
                                            <table><thead><tr><th scope="col">Item</th><th scope="col">Qty</th><th scope="col" class="num">Total</th></tr></thead>
                                                <tbody>@for(var l : server.Showcase.CART)<tr><td>${l[0]}</td><td>${l[1]}</td><td class="num">${l[2]}</td></tr>@endfor</tbody></table>
                                            <dl class="register-sums"><dt>Subtotal</dt><dd>${server.Showcase.SUMS[0]}</dd><dt>Sales tax</dt><dd>${server.Showcase.SUMS[1]}</dd><dt>Total</dt><dd class="register-total">${server.Showcase.SUMS[2]}</dd></dl>
                                            <div class="register-pay"><button type="button" class="primary">Charge the Castillo account · ${server.Showcase.SUMS[2]}</button></div>
                                            <p class="note register-done">Sale #1042 done. The receipt is on its way to Laura Castillo.</p>
                                        </section>
                                    </div>
                                </div>
                            @elseif(scene.views().isEmpty())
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
                    <p class="eyebrow">Studio software for dance schools, in English and Español</p>
                    <h1>Built with a ballet studio, <span>for dance studios</span></h1>
                    <p class="lead">Check-in, schedules, tuition, parents, shows, the front desk and payroll, run from one place. Above is the real app, with sample data.</p>
                    <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a><a class="button" href="/pricing">See pricing</a></p>
                    <ul class="hero-facts"><li>Every feature in every plan</li><li>From $40 a month</li><li>Cancel any time</li></ul>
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
                    <p>Schedules, class changes, balances and messages for their own children, in English or Spanish. They update contact details, sign forms with their name, upload medical documents and pay by card.</p></div>
            </div>
            <div class="chapter" data-scene="shows">
                <div class="chapter-copy"><p class="kicker">Shows</p><h2>From auditions to curtain call</h2>
                    <p>Score auditions, cast every role, schedule rehearsals and keep track of costumes, all tied to the production.</p></div>
            </div>
            <div class="chapter" data-scene="printing">
                <div class="chapter-copy"><p class="kicker">Printing</p><h2>Anything on paper, the way you want it</h2>
                    <p>Choose what each printout includes, filter by studio, level or teacher, save your choices as a preset and download a PDF.</p></div>
            </div>
            <div class="chapter" data-scene="register">
                <div class="chapter-copy"><p class="kicker">Front desk</p><h2>Sell shoes and tights at the desk</h2>
                    <p>Scan a barcode or tap an item, then charge the family's account, their saved card, cash or a card. Stock counts itself down, the receipt goes by email and the sale lands in the books.</p></div>
            </div>
            <div class="chapter" data-scene="payroll">
                <div class="chapter-copy"><p class="kicker">Payroll</p><h2>Pay worked out from the schedule</h2>
                    <p>Every class, rehearsal, substitute and masterclass a teacher taught becomes a line on their pay. The director approves the period, teachers see their own lines, and the payment goes into the books.</p></div>
            </div>
        </div>
    </section>
    <section class="start" aria-labelledby="start">
        <p class="section-kicker">Getting started</p>
        <h2 id="start">From sign-up to the first check-in</h2>
        <ol class="steps">
            <li><h3>Pick your web address</h3><p>Your studio gets its own address, like riverside.pointehq.com. There's nothing to pay yet.</p></li>
            <li><h3>Set it up and look around</h3><p>Add your logo, levels, rooms, teachers, prices and first class, then see how it all works before you pay.</p></li>
            <li><h3>Open and let families in</h3><p>Pay by card and send us your student list: we move your students over. Then invite every family at once, and turn any tablet into the check-in kiosk.</p></li>
        </ol>
    </section>
    <section class="also" aria-labelledby="also">
        <p class="section-kicker">Also in every plan</p>
        <h2 id="also">The rest of the studio, covered</h2>
        <div class="feature-list">
            <div>$unsafe{server.Icons.svg("shows")}<h3>Tickets at the door</h3><p>Sell seats for each performance; the door scans the QR code with any phone.</p></div>
            <div>$unsafe{server.Icons.svg("classes")}<h3>Trials and private lessons</h3><p>Families book a trial class or a private lesson from your website, at a time that fits.</p></div>
            <div>$unsafe{server.Icons.svg("money")}<h3>Auto-pay</h3><p>Tuition charged each month by card or bank account, straight into your Stripe account.</p></div>
            <div>$unsafe{server.Icons.svg("star")}<h3>Masterclasses and intensives</h3><p>Guest teachers, summer intensives and auditions, with fees paid online.</p></div>
            <div>$unsafe{server.Icons.svg("hanger")}<h3>Costumes and fittings</h3><p>Every costume by role and size, with fittings on the schedule.</p></div>
            <div>$unsafe{server.Icons.svg("clipboard")}<h3>Roll call</h3><p>Teachers mark who came to their class, and it counts just like a check-in at the kiosk.</p></div>
            <div>$unsafe{server.Icons.svg("globe")}<h3>English and Spanish</h3><p>Families and the kiosk switch to Spanish in one tap, emails included.</p></div>
            <div>$unsafe{server.Icons.svg("code")}<h3>Your website</h3><p>Paste your class schedule and a trial-class form into Wix, Squarespace or WordPress.</p></div>
            <div>$unsafe{server.Icons.svg("lock")}<h3>Locked to your studio</h3><p>Each studio's data is encrypted with its own key. When a studio is deleted, its key is destroyed, so even old backups can't be read.</p></div>
        </div>
    </section>
    @if(!quotes.isEmpty())
        <section class="quotes" aria-labelledby="quotes">
            <p class="section-kicker">Studios using it</p>
            <h2 id="quotes">In their words</h2>
            @for(var q : quotes)<figure><blockquote>${q[0]}</blockquote><figcaption>${q[1]}</figcaption></figure>@endfor
        </section>
    @endif
    <section class="price-teaser" aria-labelledby="price">
        <div>
            <p class="section-kicker">Pricing</p>
            <h2 id="price">One price, every feature</h2>
            <p class="lead">You pay by your number of active students. Unlimited admins, the kiosk, parent accounts and website embeds are in every plan, and you get 2% off for every 3 months subscribed, up to 20%.</p>
            <p class="home-actions"><a class="button" href="/pricing">Pricing details</a></p>
        </div>
        @template.tiers(tiers = tiers, campus = campus)
    </section>
    <section class="closing">
        <svg class="closing-mark" viewBox="56 30 160 208" aria-hidden="true"><path fill="url(#satin)" d="M68 34H114L90 234Z"/><path fill="url(#satin)" fill-rule="evenodd" d="M90 34H146A61 61 0 0 1 146 156H90ZM112 66V124H144A29 29 0 0 0 144 66Z"/></svg>
        <h2>Bring your studio to PointeHQ</h2>
        <p class="lead">Every feature in every plan, from $40 a month.</p>
        <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a><a class="button" href="/pricing">See pricing</a></p>
    </section>
@elseif(page.equals("pricing"))
    <section class="price-teaser price-page">
        <div>
            <h1>Every feature in every plan</h1>
            <p class="lead">You pay by your number of active students. The kiosk, parent accounts, website embeds and unlimited admins are all included.</p>
            <p class="home-actions"><a class="button primary" href="/signup">Start your studio</a></p>
        </div>
        @template.tiers(tiers = tiers, campus = campus)
    </section>
    <section class="price-terms" aria-labelledby="billing">
        <h2 id="billing">How billing works</h2>
        <dl>
            <div><dt>Counted every month</dt><dd>We count your students and campuses before each renewal. Inactive students don't count.</dd></div>
            <div><dt>Loyalty discount</dt><dd>2% off your whole bill for every 3 months subscribed, up to 20%. You keep it when your tier changes.</dd></div>
            <div><dt>Cancel any time</dt><dd>You pay month to month, with no minimum term.</dd></div>
            <div><dt>If a payment fails</dt><dd>You have ${graceDays} days to fix it. After that your studio is read-only until it's paid. Your data is never deleted for a missed payment.</dd></div>
        </dl>
    </section>
@elseif(page.equals("signup"))
    <section class="signup">
        <h1>Start your studio</h1>
        <p class="lead">Your studio gets its own web address. Set it up first: your logo, classes and prices. You pay when you're ready to open.</p>
        <form method="post" action="/signup" class="form">
            <input type="hidden" name="csrf" value="${csrf}">
            @if(error != null)<p class="error" role="alert">${error}</p>@endif
            <div class="field"><label for="name">Studio name</label><input id="name" name="name" value="${sent.getOrDefault("name", "")}" maxlength="80" autocomplete="organization" required></div>
            <div class="field"><label for="director">Your first name</label><input id="director" name="director" value="${sent.getOrDefault("director", "")}" maxlength="60" autocomplete="given-name" required></div>
            <div class="field"><label for="subdomain">Web address</label>
                <div class="address"><input id="subdomain" name="subdomain" value="${sent.getOrDefault("subdomain", "")}" maxlength="40" pattern="[a-z0-9]([a-z0-9-]*[a-z0-9])?" autocapitalize="none" spellcheck="false" required aria-describedby="subdomain-hint"><span aria-hidden="true">.${baseDomain}</span></div>
                <p class="note" id="subdomain-hint">Lowercase letters, numbers and hyphens, like riverside-ballet</p></div>
            <div class="field"><label for="email">Your email</label><input id="email" name="email" type="email" value="${sent.getOrDefault("email", "")}" maxlength="200" autocomplete="email" required></div>
            <div class="field"><label for="username">Admin username</label><input id="username" name="username" value="${sent.getOrDefault("username", "")}" maxlength="40" autocomplete="username" autocapitalize="none" spellcheck="false" required></div>
            <div class="field"><label for="password">Password</label><input id="password" name="password" type="password" minlength="10" maxlength="200" autocomplete="new-password" required aria-describedby="password-hint">
                <p class="note" id="password-hint">At least 10 characters</p></div>
            <div class="field"><label class="check"><input type="checkbox" name="terms" value="yes" required><span>For my studio, which I'm allowed to sign for, I agree to the <a href="/customer-agreement">Customer Agreement</a> and its <a href="/data-processing">Data Processing Addendum</a>, and I've read the <a href="/terms">Terms of Use</a> and the <a href="/privacy">Privacy Policy</a>.</span></label></div>
            <button type="submit" class="primary">Set up my studio</button>
        </form>
    </section>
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
<footer class="sitefoot pubfoot">
    <div class="pubfoot-about">
        <a class="studio brand" href="/"><svg class="mark" viewBox="56 30 160 208" aria-hidden="true"><path fill="url(#satin)" d="M68 34H114L90 234Z"/><path fill="url(#satin)" fill-rule="evenodd" d="M90 34H146A61 61 0 0 1 146 156H90ZM112 66V124H144A29 29 0 0 0 144 66Z"/></svg>PointeHQ</a>
        <p>Studio software for dance schools, from Salt Lake City, Utah.</p>
        <p><a href="mailto:support@pointehq.com">support@pointehq.com</a></p>
    </div>
    <nav aria-label="Product"><h2>Product</h2><a href="/">Tour</a><a href="/pricing">Pricing</a><a href="/signup">Start your studio</a></nav>
    <nav aria-label="Legal"><h2>Legal</h2><a href="/privacy">Privacy Policy</a><a href="/terms">Terms of Use</a><a href="/customer-agreement">Customer Agreement</a><a href="/data-processing">Data Processing Addendum</a></nav>
    <p class="pubfoot-copy">© ${java.time.Year.now().getValue()} PointeHQ</p>
</footer>
</body>
</html>
