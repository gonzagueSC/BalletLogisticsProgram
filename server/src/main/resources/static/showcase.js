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
    function focus(screen, el) {
        if (!el) return;
        const zoom = parseFloat(getComputedStyle(story).getPropertyValue("--zoom")) || 1;
        const y = (el.getBoundingClientRect().top - screen.getBoundingClientRect().top) / zoom + screen.scrollTop;
        const room = screen.clientHeight, h = el.getBoundingClientRect().height / zoom;
        if (y < screen.scrollTop + 16 || y + h > screen.scrollTop + room - 16) screen.scrollTop = Math.max(0, y - Math.max(16, (room - h) / 3));
    }

    const SCENES = {
        kiosk(s, p) { // name and PIN typed, Sign in, "Hi, Maya!", Ballet 3 tapped, checked in
            const stage = p < 0.42 ? 0 : p < 0.7 ? 1 : 2;
            if (typeof home !== "function" || typeof DEMO === "undefined") return;
            if (s.dataset.stage !== String(stage)) {
                s.dataset.stage = stage;
                if (stage === 0) home();
                else if (stage === 1) signedIn(DEMO.signin, "Maya Castillo", "4817");
                else home({ text: "Checked in. Have a great class!" });
            }
            if (stage === 0) {
                type($(s, "#sname"), "Maya Castillo", seg(p, 0.06, 0.26));
                type($(s, "#pin"), "4817", seg(p, 0.28, 0.36));
                press($(s, "#app form button"), p, 0.42);
            } else if (stage === 1) press(control(s, "Ballet 3"), p, 0.7);
        },
        schedules(s, p) { // the month fills in, Week, the week's cards, Day, the day's blocks
            const i = p < 0.36 ? 0 : p < 0.68 ? 1 : 2, v = part(s, i);
            if (i === 0) { fill($$(v, ".cal-items li"), seg(p, 0.04, 0.28)); press($$(v, ".cal-zoom a")[1], p, 0.36); }
            if (i === 1) { fill($$(v, ".cal-card"), seg(p, 0.38, 0.6)); press($$(v, ".cal-zoom a")[2], p, 0.68); }
            if (i === 2) fill($$(v, "svg.cal-day g, .cal-elsewhere li"), seg(p, 0.7, 0.9));
        },
        books(s, p) { // ticket sales typed into Money in, Record, the entry lands and Checking goes up
            const done = p >= 0.56, form = block(s, "Money in");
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

    function fit() {
        if (!wide.matches) { for (const prop of ["--zoom", "--w", "--h"]) story.style.removeProperty(prop); return; }
        const zoom = Math.min(1, view.clientWidth / WIDTH);
        story.style.setProperty("--zoom", zoom);
        story.style.setProperty("--w", WIDTH + "px");
        story.style.setProperty("--h", view.clientHeight / zoom + "px");
    }

    // Between two screens the last stretch of one chapter and the first of the next play a transition, also driven by
    // the scroll. A dive pushes the camera into one element of the old screen and the new screen comes out of it; a grow
    // swells one element into a panel that takes over the window and gives way to the new screen.
    const W = 0.12; // each side of the boundary, as a share of a chapter
    const still = matchMedia("(prefers-reduced-motion: reduce)");
    const panel = document.createElement("div");
    panel.className = "takeover";
    view.append(panel);
    const ease = (x) => x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
    const row = (root, text) => $$(root, "tbody tr").find((r) => r.textContent.includes(text)) || null;
    const zoomOf = () => parseFloat(getComputedStyle(story).getPropertyValue("--zoom")) || 1;

    const TRANSITIONS = { // from each screen to the next: the element it starts from, and how
        kiosk: { kind: "grow", from: (s) => $(s, "#app [role=alert]"), color: "var(--accent)" },
        schedules: { kind: "dive", from: (s) => $(s, ".part.on svg.cal-day g") },
        books: { kind: "dive", from: (s) => $$(s, "tbody td").find((td) => td.textContent.includes("Castillo family")) || null }, // the cell: a whole row is too wide to dive into
        parents: { kind: "grow", from: (s) => row($(s, ".part.on"), "Nutcracker participation"), color: "color-mix(in srgb, var(--accent) 30%, var(--wash))" },
        shows: { kind: (el) => el && el.closest("nav") ? "grow" : "dive", color: "#EDE8DF", // a sheet of paper; the menu is hidden on phones: dive into the performances
            from: (s) => $$(s, ".top nav a").find((a) => a.textContent.trim() === "Print" && a.offsetWidth) || block(s, "Performances") },
    };

    function reset(s) { s.style.transform = s.style.opacity = s.style.zIndex = ""; }

    function transition(a, b, key, t) {
        const z = zoomOf(), vw = view.clientWidth, vh = view.clientHeight, box = view.getBoundingClientRect(), cx = vw / 2, cy = vh / 2;
        for (const s of screens.values()) { s.classList.toggle("on", s === a || s === b); if (s !== a && s !== b) reset(s); }
        a.style.zIndex = 1;
        b.style.zIndex = 3;
        a.style.transform = b.style.transform = `scale(${z})`; // measured at rest, then moved
        panel.style.opacity = 0;
        if (still.matches) { a.style.opacity = 1 - t; b.style.opacity = t; return; }
        const spec = TRANSITIONS[key] || { kind: "dive", from: () => null }, el = spec.from(a);
        let r = el && el.getBoundingClientRect();
        if (!r || !r.width || !r.height) r = { left: box.left + vw * 0.3, top: box.top + vh * 0.3, width: vw * 0.4, height: vh * 0.4 };
        const x = r.left - box.left, y = r.top - box.top, fx = x + r.width / 2, fy = y + r.height / 2;
        if ((typeof spec.kind === "function" ? spec.kind(el) : spec.kind) === "dive") {
            const most = Math.min(6, Math.max(1, Math.min(vw / r.width, vh / r.height) * 0.85)), e = ease(seg(t, 0, 0.7)), s = 1 + (most - 1) * e;
            a.style.transform = `translate(${fx * (1 - s) + e * (cx - fx)}px, ${fy * (1 - s) + e * (cy - fy)}px) scale(${s * z})`; // the element slides to the middle as it grows
            a.style.opacity = 1 - seg(t, 0.45, 0.7);
        } else {
            const e = ease(seg(t, 0, 0.55)), s = 1 + 0.06 * e;
            a.style.transform = `translate(${fx * (1 - s)}px, ${fy * (1 - s)}px) scale(${s * z})`;
            a.style.opacity = 1 - seg(t, 0.4, 0.6);
            Object.assign(panel.style, { left: x * (1 - e) + "px", top: y * (1 - e) + "px", width: r.width + (vw - r.width) * e + "px", height: r.height + (vh - r.height) * e + "px",
                borderRadius: 10 * (1 - e) + "px", background: spec.color, opacity: t > 0 ? 1 - seg(t, 0.75, 1) : 0 });
        }
        const e2 = ease(seg(t, 0.45, 1)), bs = 1.12 - 0.12 * e2; // the new screen settles from slightly close
        b.style.transform = `translate(${cx * (1 - bs)}px, ${cy * (1 - bs)}px) scale(${bs * z})`;
        b.style.opacity = seg(t, 0.45, 0.8);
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
        const key = chapters[i].dataset.scene;
        const ahead = p > 1 - W && chapters[i + 1] && chapters[i + 1].dataset.scene !== key;
        const behind = p < W && i > 0 && chapters[i - 1].dataset.scene !== key;
        if (ahead || behind) {
            const from = ahead ? i : i - 1, a = chapters[from].dataset.scene, b = chapters[from + 1].dataset.scene;
            SCENES[a]?.(screens.get(a), ahead ? p : 1);
            SCENES[b]?.(screens.get(b), ahead ? 0 : p);
            transition(screens.get(a), screens.get(b), a, ahead ? (p - (1 - W)) / (2 * W) : 0.5 + p / (2 * W));
            current = null; // the next ordinary frame puts every screen back at rest
            return;
        }
        panel.style.opacity = 0;
        if (key !== current) { current = key; for (const [k, s] of screens) { reset(s); s.classList.toggle("on", k === key); } }
        SCENES[key]?.(screens.get(key), p);
    }

    const later = () => { if (!ticking) { ticking = true; requestAnimationFrame(frame); } };
    addEventListener("scroll", later, { passive: true });
    addEventListener("resize", () => { fit(); later(); });
    wide.addEventListener("change", fit);
    fit();
    frame();
})();
