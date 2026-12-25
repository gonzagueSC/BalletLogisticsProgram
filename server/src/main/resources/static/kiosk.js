// The PointeHQ kiosk. A paired kiosk keeps its device key; students sign in with their name and PIN to check in or out,
// see their week and their messages. Without a connection, check-ins are saved here and sent once it's back.
// Everything shown is set as text (never HTML), and it returns to the start screen after 45 idle seconds.
const KEY = "pointehq.kiosk.key", QUEUE = "pointehq.kiosk.queue", TODAY = "pointehq.kiosk.today";
const app = document.getElementById("app");
const studio = app.dataset.studio;
let idle;
// Spanish, when the kiosk is switched to it: the server sends the approved words for the strings below (English to Spanish).
const WORDS = JSON.parse(app.dataset.words || "{}"), SPANISH = app.dataset.lang === "es";
function t(text, ...values) { return values.reduce((out, v, i) => out.replace(`{${i + 1}}`, v), WORDS[text] || text); }
// The landing page's tour runs this same kiosk in demo mode: sample answers, nothing sent, stored or focused.
const demo = "demo" in app.dataset; // also /kiosk in a studio that isn't open yet
const DEMO = { signin: { firstName: "Maya", token: "demo", checkedIn: false, classes: ["Ballet 3", "Pointe"] }, checkin: {}, checkout: {},
    me: { schedule: [], messages: [] }, today: { classes: [] } };

function el(tag, attrs = {}, ...children) {
    const node = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
        if (k === "onclick") node.addEventListener("click", v);
        else if (k === "onsubmit") node.addEventListener("submit", v);
        else node.setAttribute(k, v);
    }
    for (const child of children) node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    return node;
}

function show(...nodes) {
    app.replaceChildren(el("h1", {}, studio), ...nodes);
    clearTimeout(idle);
    if (!demo) idle = setTimeout(home, 45000); // in the tour, the scroll position picks the screen
}

function localTime() {
    const d = new Date(), p = (n) => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
}

async function api(path, body) {
    if (demo) {
        const answer = DEMO[path.replace("/kiosk/api/", "")] || {};
        return body?.name && app.dataset.demo ? { ...answer, firstName: body.name.trim().split(/\s+/)[0], classes: app.dataset.demo.split("\n") } : answer; // a studio trying it sees its own classes
    }
    const headers = { "Content-Type": "application/json" };
    if (localStorage.getItem(KEY)) headers["Authorization"] = "Kiosk " + localStorage.getItem(KEY);
    const reply = await fetch(path, { method: body === undefined ? "GET" : "POST", headers, body: body === undefined ? undefined : JSON.stringify(body) });
    const data = await reply.json().catch(() => ({}));
    if (!reply.ok) {
        const error = new Error(data.error || t("Something went wrong. Please try again."));
        error.status = reply.status; // no status means the network is down
        if (reply.status === 401 && path !== "/kiosk/api/pair" && /isn't paired/.test(error.message)) localStorage.removeItem(KEY);
        throw error;
    }
    return data;
}

function queued() { try { return JSON.parse(localStorage.getItem(QUEUE)) || []; } catch { return []; } }

function pairScreen(message) {
    const code = el("input", { id: "code", autocomplete: "off", maxlength: "8", required: "", autocapitalize: "characters" });
    show(el("h2", {}, t("Pair this kiosk")),
        el("p", { class: "note" }, t("An admin gets a code under Settings → Kiosks.")),
        message ? el("p", { class: "error", role: "alert" }, message) : "",
        el("form", { class: "form", onsubmit: async (e) => {
            e.preventDefault();
            try {
                const data = await api("/kiosk/api/pair", { code: code.value.trim() });
                localStorage.setItem(KEY, data.key);
                home();
            } catch (error) { pairScreen(error.message); }
        } },
            el("div", { class: "field" }, el("label", { for: "code" }, t("Pairing code")), code),
            el("button", { type: "submit", class: "primary" }, t("Pair"))),
        languageSwitch());
}

/** English or Español for this kiosk (it remembers the choice). */
function languageSwitch() {
    return el("p", { class: "note" }, el("a", { href: `/kiosk/language?to=${SPANISH ? "en" : "es"}`, lang: SPANISH ? "en" : "es" }, SPANISH ? "English" : "Español"));
}

function home(message) {
    if (!demo && !localStorage.getItem(KEY)) return pairScreen();
    const name = el("input", { id: "sname", autocomplete: "off", maxlength: "100", required: "" });
    const pin = el("input", { id: "pin", type: "password", inputmode: "numeric", maxlength: "4", pattern: "[0-9]{4}", autocomplete: "off", required: "" });
    const waiting = queued().length;
    const form = el("form", { class: "form", onsubmit: (e) => { e.preventDefault(); signIn(name.value.trim(), pin.value.trim()); } },
        el("div", { class: "field" }, el("label", { for: "sname" }, t("Your first and last name")), name),
        el("div", { class: "field" }, el("label", { for: "pin" }, t("Your 4-digit PIN")), pin, keypad(pin, () => { if (name.value.trim()) signIn(name.value.trim(), pin.value.trim()); })),
        el("button", { type: "submit", class: "primary" }, t("Sign in")));
    show(el("h2", {}, t("Hello! Let's check you in.")),
        message ? el("p", { class: message.error ? "error" : "note", role: "alert" }, message.text) : "",
        form,
        demo ? "" : languageSwitch(),
        waiting ? el("p", { class: "note" }, waiting === 1 ? t("1 check-in waiting to be sent.") : t("{1} check-ins waiting to be sent.", waiting)) : "");
    if (!demo) name.focus();
}

/** Big number keys for the PIN, so nobody needs the tablet's small keyboard; full makes the 4th digit sign in. */
function keypad(input, full) {
    const press = (digit) => { if (input.value.length < 4) { input.value += digit; if (input.value.length === 4 && !demo) full(); } };
    const keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9"].map((d) => el("button", { type: "button", onclick: () => press(d) }, d));
    return el("div", { class: "keypad", role: "group", "aria-label": t("Number keys") }, ...keys,
        el("button", { type: "button", class: "quiet", onclick: () => { input.value = ""; } }, t("Clear")),
        el("button", { type: "button", onclick: () => press("0") }, "0"),
        el("button", { type: "button", class: "quiet", onclick: () => { input.value = input.value.slice(0, -1); } }, t("Back")));
}

/** The check-in went through: a big, clear confirmation, then back to the start. */
function checkedIn(text) {
    show(el("p", { class: "done-mark", "aria-hidden": "true" }, "✓"), el("h2", {}, text),
        el("div", { class: "actions" }, el("button", { type: "button", class: "primary", onclick: () => home() }, t("Done"))));
    clearTimeout(idle);
    if (!demo) idle = setTimeout(home, 6000);
}

async function signIn(name, pin) {
    try {
        const data = await api("/kiosk/api/signin", { name, pin });
        if (data.choosePin) choosePin(data, name);
        else signedIn(data, name, pin);
    } catch (error) {
        if (error.status) home({ text: error.message, error: true });
        else offline(name, pin);
    }
}

/** First sign-in with the studio's starting PIN: the student picks their own (asked twice), then carries on. */
function choosePin(data, name, message) {
    const first = el("input", { id: "newpin", type: "password", inputmode: "numeric", maxlength: "4", pattern: "[0-9]{4}", autocomplete: "off", required: "" });
    const again = el("input", { id: "newpin2", type: "password", inputmode: "numeric", maxlength: "4", pattern: "[0-9]{4}", autocomplete: "off", required: "" });
    show(el("h2", {}, t("Hi, {1}! Choose your own PIN", data.firstName)),
        el("p", { class: "note" }, t("Pick 4 digits only you know. Not 1234, not one number four times, not your birthday.")),
        message ? el("p", { class: "error", role: "alert" }, message) : "",
        el("form", { class: "form", onsubmit: async (e) => {
            e.preventDefault();
            if (first.value !== again.value) return choosePin(data, name, t("Those two PINs don't match. Try again."));
            try {
                await api("/kiosk/api/pin", { token: data.token, pin: first.value });
                signedIn(data, name, first.value);
            } catch (error) { choosePin(data, name, error.message); }
        } },
            el("div", { class: "field" }, el("label", { for: "newpin" }, t("New PIN")), first),
            el("div", { class: "field" }, el("label", { for: "newpin2" }, t("The same PIN again")), again),
            el("button", { type: "submit", class: "primary" }, t("Save my PIN"))));
    first.focus();
}

function signedIn(data, name, pin) {
    const buttons = data.classes.map((c) => el("button", { type: "button", class: data.checkedIn ? "" : "primary", onclick: () => attend("checkin", { token: data.token, className: c }, name, pin) }, c));
    show(el("h2", {}, data.birthday ? t("Happy birthday, {1}!", data.firstName) : t("Hi, {1}!", data.firstName)),
        data.checkedIn ? el("div", { class: "choices" }, el("button", { type: "button", class: "primary", onclick: () => attend("checkout", { token: data.token }, name, pin) }, t("Check out"))) : "",
        el("p", {}, data.checkedIn ? t("Or check in to another class:") : t("Tap the class you're here for.")),
        el("div", { class: "choices" }, ...buttons),
        data.others && data.others.length ? el("div", { class: "actions" }, el("button", { type: "button", class: "quiet", onclick: (e) => e.target.parentNode.replaceChildren(
            ...data.others.map((c) => el("button", { type: "button", onclick: () => attend("checkin", { token: data.token, className: c }, name, pin) }, c))) }, t("Another class"))) : "",
        el("div", { class: "actions" },
            el("button", { type: "button", onclick: () => mine(data.token) }, t("My week")),
            el("button", { type: "button", class: "quiet", onclick: () => home() }, t("Done"))));
}

/** Check in or out now (the server's time); offline, it's saved with this moment's time and the student's name and PIN, and sent later. */
async function attend(kind, body, name, pin) {
    // randomUUID needs HTTPS (and a newer Safari); getRandomValues works everywhere
    const id = crypto.randomUUID ? crypto.randomUUID() : Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, "0")).join("");
    const item = { ...body, id };
    try {
        await api(`/kiosk/api/${kind}`, item);
        checkedIn(kind === "checkin" ? t("You're checked in. Have a great class!") : t("You're checked out. See you next time!"));
    } catch (error) {
        if (error.status) return home({ text: error.message, error: true });
        const saved = queued();
        saved.push({ kind, name, pin, className: body.className, id: item.id, at: localTime() });
        localStorage.setItem(QUEUE, JSON.stringify(saved));
        home({ text: t("Saved. It will be sent as soon as the kiosk is back online.") });
    }
}

function offline(name, pin) {
    let classes = [];
    try { const t = JSON.parse(localStorage.getItem(TODAY)); if (t && t.day === localTime().slice(0, 10)) classes = t.classes; } catch {}
    if (!classes.length) classes = ["Open Practice"];
    show(el("h2", {}, t("The kiosk is offline")),
        el("p", { class: "note" }, t("Your check-in will be saved here and sent as soon as the connection is back.")),
        el("div", { class: "actions" }, ...classes.map((c) => el("button", { type: "button", class: "primary", onclick: () => attend("checkin", { className: c }, name, pin) }, c))),
        el("div", { class: "actions" },
            el("button", { type: "button", onclick: () => attend("checkout", {}, name, pin) }, t("Check out")),
            el("button", { type: "button", class: "quiet", onclick: () => home() }, t("Cancel"))));
}

async function mine(token) {
    try {
        const data = await api("/kiosk/api/me", { token });
        const week = data.schedule.length ? el("ul", {}, ...data.schedule.map((s) => el("li", {}, `${s.day} · ${s.time} · ${s.name}${s.note ? " (" + s.note + ")" : ""}`)))
            : el("p", { class: "note" }, t("No classes this week."));
        const inbox = data.messages.length ? el("ul", {}, ...data.messages.map((m) => el("li", {}, `${m.date} · ${m.kind}: ${m.text}`)))
            : el("p", { class: "note" }, t("No messages."));
        show(el("h2", {}, t("This week")), week, el("h2", {}, t("Messages")), inbox,
            el("div", { class: "actions" }, el("button", { type: "button", class: "quiet", onclick: () => home() }, t("Done"))));
    } catch (error) { home({ text: error.message, error: true }); }
}

/** Sends saved check-ins in order; one the server refuses (wrong PIN, wrong day) is dropped; no connection, busy, paused billing or a server error stops the run to try again later. */
async function sync() {
    const items = queued();
    while (items.length && localStorage.getItem(KEY)) {
        const { kind, ...body } = items[0];
        try { await api(`/kiosk/api/${kind}`, body); }
        catch (error) { if (!error.status || error.status === 402 || error.status === 429 || error.status >= 500) break; }
        items.shift();
        localStorage.setItem(QUEUE, JSON.stringify(items));
    }
}

async function refreshToday() {
    if (!localStorage.getItem(KEY)) return;
    try { const data = await api("/kiosk/api/today"); localStorage.setItem(TODAY, JSON.stringify({ day: localTime().slice(0, 10), classes: data.classes })); } catch {}
}

if (!demo) {
    if ("serviceWorker" in navigator) navigator.serviceWorker.register("/kiosk-sw.js", { scope: "/kiosk" }).catch(() => {});
    window.addEventListener("online", sync);
    setInterval(sync, 30000);
    setInterval(refreshToday, 600000);
    refreshToday();
    sync();
}
home();
