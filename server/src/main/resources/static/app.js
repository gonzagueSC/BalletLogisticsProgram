// Back returns to the page you came from when it's one of ours (as in the desktop app); otherwise it follows its link.
// Buttons that remove or undo something ask first. No inline scripts are allowed, so this is the only script.
document.addEventListener("click", (event) => {
    const back = event.target.closest("[data-back]");
    if (back && document.referrer && new URL(document.referrer).origin === location.origin && history.length > 1) {
        event.preventDefault();
        history.back();
    }
});
document.addEventListener("submit", (event) => {
    const question = event.target.getAttribute("data-confirm");
    if (question && !confirm(question)) event.preventDefault();
});

// The sidebar: a group's arrow opens or closes its pages underneath it; its name still goes to its first page.
for (const toggle of document.querySelectorAll(".side [data-toggle]")) {
    toggle.addEventListener("click", () => {
        const group = toggle.closest(".side-group"), open = group.classList.toggle("expanded");
        toggle.setAttribute("aria-expanded", String(open));
        toggle.querySelector(".sr").textContent = (open ? "Hide " : "Show ") + group.querySelector(".side-link span").textContent + " pages";
    });
}

// The menu made small: only its icons, each naming its place on hover; the open group's pages move to the top of the page.
const small = document.querySelector("[data-menu-small]");
if (small) {
    const root = document.documentElement;
    const show = () => {
        const on = root.classList.contains("menu-small");
        small.setAttribute("aria-expanded", String(!on));
        for (const link of document.querySelectorAll(".side-link")) link.title = on ? link.querySelector("span").textContent : "";
    };
    small.addEventListener("click", () => {
        localStorage.setItem("menu", root.classList.toggle("menu-small") ? "small" : "full");
        show();
    });
    show();
}

// A list with data-reorder: drag its items (not pinned ones) into place; dropping one saves the order (its form's hidden
// "order" inputs, top to bottom). The arrow buttons do the same without dragging, for keyboards and older devices.
for (const list of document.querySelectorAll("[data-reorder]")) {
    let dragged = null;
    list.addEventListener("dragstart", (event) => {
        dragged = event.target.closest("li[draggable='true']");
        if (!dragged) return;
        dragged.classList.add("dragging");
        event.dataTransfer.effectAllowed = "move";
    });
    list.addEventListener("dragover", (event) => {
        const over = event.target.closest("li");
        if (!dragged || !over || over === dragged) return;
        event.preventDefault();
        const below = event.clientY > over.getBoundingClientRect().top + over.offsetHeight / 2;
        over.parentNode.insertBefore(dragged, below ? over.nextSibling : over);
    });
    list.addEventListener("drop", (event) => event.preventDefault());
    list.addEventListener("dragend", () => {
        if (!dragged) return;
        dragged.classList.remove("dragging");
        dragged = null;
        list.closest("form").requestSubmit();
    });
}

// Charts: hovering or tabbing to a column (or cell) shows its numbers in a small readout that follows it. The text is
// set with textContent; every number is also in the chart's table.
(() => {
    const marks = document.querySelectorAll(".chart [data-tip]");
    if (!marks.length) return;
    const tip = document.createElement("div");
    tip.className = "chart-tip";
    tip.hidden = true;
    tip.setAttribute("role", "status");
    document.body.append(tip);
    const show = (mark, x, y) => {
        const [title, ...lines] = mark.getAttribute("data-tip").split("|");
        const head = document.createElement("strong");
        head.textContent = title;
        tip.replaceChildren(head, ...lines.map((line) => { const s = document.createElement("span"); s.textContent = line; return s; }));
        tip.hidden = false;
        const left = Math.min(x + 14, innerWidth - tip.offsetWidth - 8), top = Math.max(8, y - tip.offsetHeight - 14);
        tip.style.left = left + "px";
        tip.style.top = top + "px";
    };
    for (const mark of marks) {
        mark.addEventListener("pointermove", (e) => show(mark, e.clientX, e.clientY));
        mark.addEventListener("pointerleave", () => { tip.hidden = true; });
        mark.addEventListener("focus", () => { const r = mark.getBoundingClientRect(); show(mark, r.left + r.width / 2, r.top + 20); });
        mark.addEventListener("blur", () => { tip.hidden = true; });
    }
    addEventListener("scroll", () => { tip.hidden = true; }, { passive: true });
})();

// Quick search: ⌘K (Ctrl K elsewhere) or the menu's Search button opens it; results are pages this person can open and
// students, from /search. Enter opens the first one; arrows move through them. Text is set with textContent.
(() => {
    const dialog = document.getElementById("search");
    if (!dialog) return;
    const input = dialog.querySelector("input"), list = dialog.querySelector(".search-results"), empty = dialog.querySelector(".search-empty");
    let timer = null, asked = 0;
    const open = () => { if (!dialog.open) { dialog.showModal(); input.select(); } };
    document.addEventListener("keydown", (e) => {
        if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") { e.preventDefault(); open(); }
    });
    for (const button of document.querySelectorAll("[data-search]")) button.addEventListener("click", open);
    dialog.addEventListener("click", (e) => { if (e.target === dialog) dialog.close(); }); // a click outside the box
    const show = (found) => {
        list.replaceChildren(...found.map((f) => {
            const li = document.createElement("li"), a = document.createElement("a"), detail = document.createElement("span");
            a.href = f.href;
            a.textContent = f.label;
            detail.textContent = f.detail;
            a.append(detail);
            li.append(a);
            return li;
        }));
        empty.hidden = found.length > 0 || input.value.trim() === "";
    };
    input.addEventListener("input", () => {
        clearTimeout(timer);
        const q = input.value.trim(), mine = ++asked;
        if (!q) { show([]); return; }
        timer = setTimeout(async () => {
            const reply = await fetch("/search?q=" + encodeURIComponent(q), { headers: { Accept: "application/json" } });
            if (reply.ok && mine === asked) show(await reply.json());
        }, 120);
    });
    dialog.addEventListener("keydown", (e) => {
        const links = [...list.querySelectorAll("a")], at = links.indexOf(document.activeElement);
        if (e.key === "Enter" && document.activeElement === input && links.length) { e.preventDefault(); location.href = links[0].href; }
        else if (e.key === "ArrowDown" && links.length) { e.preventDefault(); links[Math.min(at + 1, links.length - 1)].focus(); }
        else if (e.key === "ArrowUp" && at >= 0) { e.preventDefault(); (at === 0 ? input : links[at - 1]).focus(); }
    });
})();

// A receipt's Print button (no inline scripts).
for (const button of document.querySelectorAll("[data-print]")) button.addEventListener("click", () => print());
