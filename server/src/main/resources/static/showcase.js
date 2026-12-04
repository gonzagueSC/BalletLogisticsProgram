// The landing page's tour: one app window stays put while the chapters scroll over it; the chapter in the middle of the
// screen picks which of the app's screens the window shows. The kiosk plays a sign-in on the real kiosk script (demo mode).
(() => {
    const story = document.querySelector(".story");
    if (!story) return;
    const screens = new Map([...story.querySelectorAll(".screen")].map((s) => [s.dataset.scene, s]));
    const view = story.querySelector(".device-view");
    const wide = matchMedia("(min-width: 60rem)"), still = matchMedia("(prefers-reduced-motion: reduce)");
    const WIDTH = 1200; // the app is drawn at desktop width and scaled into the window
    const RISE = ".block > *, tbody tr, .cal-card";
    let current = "kiosk", tour = 0;

    function fit() {
        if (!wide.matches) { for (const p of ["--zoom", "--w", "--h"]) story.style.removeProperty(p); return; }
        const zoom = Math.min(1, view.clientWidth / WIDTH);
        story.style.setProperty("--zoom", zoom);
        story.style.setProperty("--w", WIDTH + "px");
        story.style.setProperty("--h", view.clientHeight / zoom + "px");
    }

    function play(key) {
        if (key === current || !screens.has(key)) return;
        current = key;
        for (const [k, s] of screens) s.classList.toggle("on", k === key);
        const screen = screens.get(key);
        screen.classList.remove("play");
        screen.querySelectorAll(RISE).forEach((e, i) => e.style.setProperty("--i", Math.min(i, 14)));
        void screen.offsetWidth; // restart the entrance
        screen.classList.add("play");
        tour++;
        if (key === "kiosk") kiosk(tour);
    }

    const wait = (ms) => new Promise((done) => setTimeout(done, ms));

    async function type(id, text, run) {
        const input = document.getElementById(id);
        if (!input) return;
        if (still.matches) { input.value = text; return; }
        for (const ch of text) { if (run !== tour) return; input.value += ch; await wait(90); }
    }

    // a student signs in, picks a class and is checked in, again and again while the kiosk is on screen
    async function kiosk(run) {
        while (run === tour && typeof home === "function") {
            home();
            await wait(1200);
            await type("sname", "Maya Castillo", run);
            await type("pin", "4817", run);
            if (run !== tour) return;
            await wait(500);
            document.querySelector("#app form")?.requestSubmit();
            await wait(2200);
            if (run !== tour) return;
            document.querySelector("#app .actions button.primary")?.click();
            await wait(3200);
        }
    }

    const seen = new IntersectionObserver((entries) => {
        for (const e of entries) if (e.isIntersecting) play(e.target.dataset.scene);
    }, { rootMargin: "-45% 0px -45% 0px" });
    story.querySelectorAll(".chapter").forEach((c) => seen.observe(c));
    addEventListener("resize", fit);
    wide.addEventListener("change", fit);
    fit();
    kiosk(tour);
})();
