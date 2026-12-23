// The landing page's tour. One app window stays put while the chapters scroll over it. The chapter across the middle of
// the screen picks the window's screen, and how far that chapter has scrolled (0 to 1) sets exactly what the screen shows:
// each scene below draws its state from that number alone, so scrolling back up plays it backwards. The kiosk is the real
// kiosk script in demo mode (kiosk.js); the other screens are the app's own pages with sample data (Showcase.java).
(() => {
    const story = document.querySelector(".story");
    if (!story) return;
    const screens = new Map([...story.querySelectorAll(".screen")].map((s) => [s.dataset.scene, s]));
    const chapters = [...story.querySelectorAll(".chapter")];
    const view = story.querySelector(".device-view");
    const path = story.querySelector(".device-path");
    const wide = matchMedia("(min-width: 60rem)");
    const WIDTH = 1200; // the app is drawn at desktop width and scaled into the window
    let current = null, ticking = false;

    // helpers: each sets a state outright (never adds to it), so any order of calls lands in the same place
    const seg = (p, from, to) => Math.min(1, Math.max(0, (p - from) / (to - from)));
    const $ = (root, sel) => root ? root.querySelector(sel) : null;
    const $$ = (root, sel) => root ? [...root.querySelectorAll(sel)] : [];
    const type = (input, text, t) => { if (input) input.value = text.slice(0, Math.round(text.length * t)); };
    const press = (el, p, at) => el && el.classList.toggle("pressed", p >= at - 0.04 && p < at); // held just before the step it causes
    const hide = (el, hidden) => { if (el) { el.classList.add("fx"); el.classList.toggle("hid", hidden); } };
    const fill = (els, t) => { const shown = Math.round(els.length * t); els.forEach((e, i) => hide(e, i >= shown)); };
    const block = (root, heading) => $$(root, ".block").find((b) => $(b, "h2")?.textContent.trim() === heading) || null;
    const control = (root, label) => $$(root, "button, a").find((b) => b.textContent.trim() === label) || null;
    const swap = (el, before, now) => { if (el) { el.dataset.after ??= el.textContent; el.textContent = now ? el.dataset.after : before; } };

    function part(screen, i) {
        const parts = $$(screen, ".part");
        parts.forEach((x, k) => x.classList.toggle("on", k === i));
        return parts[i];
    }

    // keeps what's happening in view when the screen is taller than the window (mostly on phones)
    let quiet = false; // during a transition the screens hold still: only the transition moves them
    function focus(screen, el, now) {
        if (!el || (quiet && !now)) return;
        const zoom = parseFloat(getComputedStyle(story).getPropertyValue("--zoom")) || 1;
        const y = (el.getBoundingClientRect().top - screen.getBoundingClientRect().top) / zoom + screen.scrollTop;
        const room = screen.clientHeight, h = el.getBoundingClientRect().height / zoom;
        if (y < screen.scrollTop + 16 || y + h > screen.scrollTop + room - 16) screen.scrollTo({ top: Math.max(0, y - Math.max(16, (room - h) / 3)), behavior: now ? "instant" : "smooth" });
    }

    const SCENES = {
        kiosk(s, p) { // name and PIN typed, Sign in, "Hi, Maya!", Ballet 3 tapped, checked in
            const stage = p < 0.42 ? 0 : p < 0.7 ? 1 : 2;
            if (typeof home !== "function" || typeof checkedIn !== "function" || typeof DEMO === "undefined") return;
            if (s.dataset.stage !== String(stage)) {
                s.dataset.stage = stage;
                if (stage === 0) home();
                else if (stage === 1) signedIn(DEMO.signin, "Maya Castillo", "4817");
                else checkedIn("You're checked in. Have a great class!");
            }
            if (stage === 0) {
                type($(s, "#sname"), "Maya Castillo", seg(p, 0.06, 0.26));
                type($(s, "#pin"), "4817", seg(p, 0.28, 0.36));
                press($(s, "#app form button[type=submit]"), p, 0.42);
            } else if (stage === 1) press(control(s, "Ballet 3"), p, 0.7);
        },
        schedules(s, p) { // the month fills in, Week, the week's cards, Day, the day's blocks
            const i = p < 0.36 ? 0 : p < 0.68 ? 1 : 2, v = part(s, i);
            if (i === 0) { fill($$(v, ".cal-items li"), seg(p, 0.04, 0.28)); press($$(v, ".cal-zoom a")[1], p, 0.36); }
            if (i === 1) { fill($$(v, ".cal-card"), seg(p, 0.38, 0.6)); press($$(v, ".cal-zoom a")[2], p, 0.68); }
            if (i === 2) fill($$(v, "svg.cal-day g, .cal-elsewhere li"), seg(p, 0.7, 0.9));
        },
        books(s, p) { // ticket sales typed into Money in, Record, the entry lands and Checking goes up
            const done = p >= 0.56, form = block(s, "Record money in");
            type($(form, "input[name=amount]"), done ? "" : "1240.00", seg(p, 0.06, 0.16));
            const from = $(form, "select[name=from]");
            if (from) from.value = !done && p >= 0.22 ? "Recital tickets" : "";
            type($(form, "input[name=note]"), done ? "" : "Nutcracker ticket sales, Saturday", seg(p, 0.26, 0.48));
            press(control(form, "Record"), p, 0.56);
            const entries = block(s, "Latest entries"), row = $(entries, "tbody tr");
            hide(row, !done);
            if (row) row.classList.toggle("fresh", done);
            swap($(block(s, "What the studio has"), "tbody td:nth-child(2)"), "$17,180.00", done);
            focus(s, done ? entries : form);
        },
        parents(s, p) { // Read and sign, name typed, box ticked, Sign, back to the child's page: signed
            const i = p < 0.18 ? 0 : p < 0.6 ? 1 : 2, v = part(s, i);
            if (i === 0) { press(control(v, "Read and sign"), p, 0.18); focus(s, block(v, "Forms")); }
            if (i === 1) {
                type($(v, "input[name=name]"), "Laura Castillo", seg(p, 0.22, 0.42));
                const agree = $(v, "input[name=agree]");
                if (agree) agree.checked = p >= 0.48;
                press(control(v, "Sign"), p, 0.6);
                focus(s, block(v, "Sign"));
            }
            if (i === 2) {
                const row = $(block(v, "Forms"), "tbody tr");
                if (row) row.classList.toggle("fresh", p < 0.88);
                focus(s, block(v, "Forms"));
            }
        },
        shows(s, p) { // dancers' names typed into each role, then the casts, then the performances
            const cast = block(s, "Roles and casting"), cells = $$(cast, "tbody td:nth-child(2)");
            cells.forEach((c) => { c.dataset.after ??= c.textContent; });
            let left = Math.round(cells.reduce((n, c) => n + c.dataset.after.length, 0) * seg(p, 0.05, 0.6));
            for (const c of cells) { const k = Math.min(c.dataset.after.length, left); c.textContent = c.dataset.after.slice(0, k); left -= k; }
            hide(block(s, "Casts"), p < 0.66);
            const shows = block(s, "Performances");
            fill($$(shows, "tbody tr"), seg(p, 0.72, 0.86));
            focus(s, p < 0.62 ? cast : shows);
        },
        register(s, p) { // three tiles tapped, each line lands in the cart, the sums appear, charge to the account, done
            const at = { "Leotard, black": 0.1, "Pink tights": 0.2, "Hair kit": 0.3 }, done = p >= 0.62;
            for (const [name, t] of Object.entries(at)) press($$(s, ".register-tile").find((b) => b.firstElementChild?.textContent === name), p, t);
            fill($$(s, ".register-cart tbody tr"), seg(p, 0.08, 0.32));
            hide($(s, ".register-sums"), p < 0.36);
            hide($(s, ".register-pay"), done);
            press($(s, ".register-pay button"), p, 0.62);
            hide($(s, ".register-done"), !done);
        },
        payroll(s, p) { // the period is worked out line by line, Approve, then it reads Approved
            const rows = $$(block(s, "Who's paid"), "tbody tr"), shown = seg(p, 0.06, 0.46), done = p >= 0.66;
            fill(rows, shown);
            press(control(s, "Approve"), p, 0.66);
            const status = $(s, "dd");
            if (status) status.textContent = done ? "Approved" : "Open";
            focus(s, done ? $(s, ".pagehead") : rows[Math.max(0, Math.round(rows.length * shown) - 1)]);
        },
        printing(s, p) { // kinds ticked, Studio A, Show: the Studio B rows drop out, then Download PDF
            const at = { Classes: 0.1, Rehearsals: 0.17, Performances: 0.24 }, done = p >= 0.44;
            $$(s, "fieldset.checks input").forEach((b) => { b.checked = b.value in at && p >= at[b.value]; });
            const room = $(s, "select[name=room]");
            if (room) room.value = p >= 0.32 ? "Studio A" : "";
            press(control(s, "Show"), p, 0.44);
            $$(s, "tbody tr").filter((r) => [...r.cells].some((c) => c.textContent.trim() === "Studio B")).forEach((r) => hide(r, done));
            $$(s, ".block > p.note, .block > h2").forEach((e) => {
                e.dataset.before ??= e.textContent;
                if (e.dataset.before.includes("All studios")) e.textContent = done ? e.dataset.before.replace("All studios", "Studio A") : e.dataset.before;
            });
            press(control(s, "Download PDF"), p, 0.74);
            focus(s, done ? $(s, "table") : block(s, "Choose what to print"));
        },
    };

    // the hero: how far the device must slide from its place to the middle of the page (layout boxes ignore transforms)
    const device = story.querySelector(".device"), stage = story.querySelector(".stage");
    function centre() { story.style.setProperty("--dx", wide.matches ? stage.clientWidth / 2 - (device.offsetLeft + device.offsetWidth / 2) + "px" : "0px"); }

    function fit() {
        centre();
        if (!wide.matches) { for (const prop of ["--zoom", "--w", "--h"]) story.style.removeProperty(prop); return; }
        const zoom = Math.min(1, view.clientWidth / WIDTH);
        story.style.setProperty("--zoom", zoom);
        story.style.setProperty("--w", WIDTH + "px");
        story.style.setProperty("--h", view.clientHeight / zoom + "px");
    }

    // Between two screens the last stretch of one chapter and the first of the next play a transition, also driven by
    // the scroll. It's one camera move: a spotlight finds an element of the old screen, the camera dives into it, and the
    // new screen opens zoomed in on its matching element, then pulls back. Schedules to Books dives without the match.
    const W = 0.14; // each side of the boundary, as a share of a chapter
    const still = matchMedia("(prefers-reduced-motion: reduce)");
    const ease = (x) => x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
    const cell = (root, text) => $$(root, "tbody td").find((td) => td.textContent.includes(text)) || null;
    const zoomOf = () => parseFloat(getComputedStyle(story).getPropertyValue("--zoom")) || 1;

    const TRANSITIONS = { // from each screen to the next: the element the camera dives into, and the one it comes out of
        kiosk: { from: (a) => $(a, "#app [role=alert]"), to: (b) => $(b, ".part.on td.today") },
        schedules: { from: (a) => $(a, ".part.on svg.cal-day g") },
        books: { from: (a) => cell(a, "Castillo family"), to: (b) => cell($(b, ".part.on"), "December tuition") },
        parents: { from: (a) => cell($(a, ".part.on"), "Nutcracker participation"), to: (b) => $(b, ".pagehead h1") },
        shows: { from: (a) => $(block(a, "Performances"), "h2"), to: (b) => $$(b, ".block > h2").pop() || null },
        printing: { from: (a) => $(a, "table") }, // a dive into the printout, out at the front desk
        register: { from: (a) => $(a, ".register-total"), to: (b) => $(b, ".pagehead h1") },
    };

    // the spotlight is its own layer over the screen, so it works on any element (table cells ignore shadows): a plum
    // ring around the element and the rest of the window dimmed; it follows the element as the camera moves
    const spots = [0, 1].map(() => { const d = document.createElement("div"); d.className = "spot"; view.append(d); return d; });
    function spotlight(spot, el, amount, z) {
        if (!el || amount <= 0) { spot.style.opacity = 0; return; }
        const r = el.getBoundingClientRect(), box = view.getBoundingClientRect();
        Object.assign(spot.style, { left: r.left - box.left - 6 + "px", top: r.top - box.top - 6 + "px", width: r.width + 12 + "px", height: r.height + 12 + "px", zIndex: z, opacity: 1,
            boxShadow: `0 0 0 3px color-mix(in srgb, var(--accent) ${Math.round(90 * amount)}%, transparent), 0 0 0 200vmax rgba(0, 0, 0, ${(0.62 * amount).toFixed(3)})` });
    }
    const unlight = () => spots.forEach((d) => { d.style.opacity = 0; });

    function reset(s) { s.style.transform = s.style.opacity = s.style.zIndex = ""; }

    // the transform that pushes the camera into a box (at rest when e is 0), the box sliding to the middle as it grows
    function dive(r, pan, e, z, vw, vh, most) { // pan: how far the box has moved to the middle; e: how far the camera has pushed in
        const fx = r.x + r.w / 2, fy = r.y + r.h / 2, s = 1 + (most - 1) * e;
        return `translate(${fx * (1 - s) + pan * (vw / 2 - fx)}px, ${fy * (1 - s) + pan * (vh / 2 - fy)}px) scale(${s * z})`;
    }

    function transition(a, b, key, t) {
        const z = zoomOf(), vw = view.clientWidth, vh = view.clientHeight, box = view.getBoundingClientRect();
        for (const s of screens.values()) { s.classList.toggle("on", s === a || s === b); if (s !== a && s !== b) reset(s); }
        unlight();
        a.style.zIndex = 1;
        b.style.zIndex = 3;
        a.style.transform = b.style.transform = `scale(${z})`; // measured at rest, then moved
        if (still.matches) { a.style.opacity = 1 - t; b.style.opacity = t; return; }
        const spec = TRANSITIONS[key] || { from: () => null };
        const measure = (screen, el) => {
            if (el) focus(screen, el, true);
            const r = el && el.getBoundingClientRect();
            return r && r.width && r.height ? { x: r.left - box.left, y: r.top - box.top, w: r.width, h: r.height } : { x: vw * 0.3, y: vh * 0.3, w: vw * 0.4, h: vh * 0.4 };
        };
        const depth = (r) => Math.min(6, Math.max(1.6, Math.min(vw / r.w, vh / r.h) * 0.85)); // always a real push, never past 6x
        const from = spec.from(a), ra = measure(a, from);
        if (!spec.to) { // the schedules dive: straight in, and the next screen settles from slightly close
            const e = ease(seg(t, 0, 0.7));
            a.style.transform = dive(ra, e, e, z, vw, vh, depth(ra));
            a.style.opacity = 1 - seg(t, 0.45, 0.7);
            const bs = 1.12 - 0.12 * ease(seg(t, 0.45, 1));
            b.style.transform = `translate(${vw / 2 * (1 - bs)}px, ${vh / 2 * (1 - bs)}px) scale(${bs * z})`;
            b.style.opacity = seg(t, 0.45, 0.8);
            return;
        }
        const to = spec.to(b), rb = measure(b, to), back = 1 - ease(seg(t, 0.5, 0.95));
        a.style.transform = dive(ra, ease(seg(t, 0, 0.3)), ease(seg(t, 0.18, 0.62)), z, vw, vh, depth(ra)); // the ring finds it as it slides to the middle, then in
        a.style.opacity = 1 - seg(t, 0.48, 0.62);
        b.style.transform = dive(rb, back, back, z, vw, vh, depth(rb));
        b.style.opacity = seg(t, 0.48, 0.62);
        spotlight(spots[0], from, seg(t, 0, 0.2) * (1 - seg(t, 0.48, 0.62)), 2);
        spotlight(spots[1], to, seg(t, 0.48, 0.62) * (1 - seg(t, 0.72, 1)), 4);
    }

    // on phones a card would slide over the window during a transition: it fades out just before and back in after
    function cards(mid) {
        for (const c of chapters) {
            const card = $(c, ".chapter-copy");
            if (!card || "still" in c.dataset) continue;
            if (wide.matches) { card.style.opacity = ""; continue; }
            const r = c.getBoundingClientRect(), q = (mid - r.top) / r.height;
            card.style.opacity = seg(q, W - 0.02, W + 0.04) * (1 - seg(q, 1 - W - 0.06, 1 - W));
        }
    }

    function frame() {
        ticking = false;
        const mid = innerHeight / 2;
        let i = chapters.findIndex((c) => { const r = c.getBoundingClientRect(); return r.top <= mid && r.bottom > mid; }), p = 0;
        if (i >= 0) { const r = chapters[i].getBoundingClientRect(); p = "still" in chapters[i].dataset ? 0 : (mid - r.top) / r.height; }
        else if (chapters[0].getBoundingClientRect().top > mid) i = 0;
        else { i = chapters.length - 1; p = 1; }
        cards(mid);
        story.style.setProperty("--hero", seg(-chapters[0].getBoundingClientRect().top, 0, innerHeight * 0.8).toFixed(4));
        const key = chapters[i].dataset.scene;
        story.style.setProperty("--tour", ((i + p) / chapters.length).toFixed(4)); // the line under the address bar
        const at = screens.get(key)?.dataset.path;
        if (at && path && path.textContent !== at) path.textContent = at; // the address follows the screen, like the real app
        const ahead = p > 1 - W && chapters[i + 1] && chapters[i + 1].dataset.scene !== key;
        const behind = p < W && i > 0 && chapters[i - 1].dataset.scene !== key;
        if (ahead || behind) {
            const from = ahead ? i : i - 1, a = chapters[from].dataset.scene, b = chapters[from + 1].dataset.scene;
            quiet = true;
            SCENES[a]?.(screens.get(a), ahead ? p : 1);
            SCENES[b]?.(screens.get(b), ahead ? 0 : p);
            quiet = false;
            transition(screens.get(a), screens.get(b), a, ahead ? (p - (1 - W)) / (2 * W) : 0.5 + p / (2 * W));
            current = null; // the next ordinary frame puts every screen back at rest
            return;
        }
        unlight();
        if (key !== current) { current = key; for (const [k, s] of screens) { reset(s); s.classList.toggle("on", k === key); } }
        SCENES[key]?.(screens.get(key), p);
    }

    const later = () => { if (!ticking) { ticking = true; requestAnimationFrame(frame); } };
    addEventListener("scroll", later, { passive: true });
    addEventListener("resize", () => { fit(); later(); });
    wide.addEventListener("change", fit);
    story.classList.add("live");
    fit();
    frame();
})();
