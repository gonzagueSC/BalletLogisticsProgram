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

// The sidebar: hovering a group shows its pages beside it. The panel stays open while the pointer is inside the shape
// made by where it was when it last rested on the group and the panel's four corners, so moving diagonally toward the
// panel (even across other groups) keeps it; leaving that shape closes it. Keyboard focus opens it too; Escape closes it.
(() => {
    const groups = [...document.querySelectorAll(".side [data-flyout]")];
    if (!groups.length || !matchMedia("(hover: hover) and (pointer: fine)").matches) return;
    let open = null, start = null;

    const place = (group) => {
        const panel = group.querySelector(".flyout"), link = group.querySelector(".side-link").getBoundingClientRect();
        const side = group.closest(".side").getBoundingClientRect();
        panel.classList.add("show");
        const top = Math.max(8, Math.min(link.top - 10, innerHeight - panel.offsetHeight - 8));
        panel.style.left = side.right + 6 + "px";
        panel.style.top = top + "px";
    };
    const show = (group, x, y) => {
        if (open && open !== group) hide();
        open = group;
        start = { x, y };
        place(group);
    };
    const hide = () => {
        if (open) open.querySelector(".flyout").classList.remove("show");
        open = null;
        start = null;
    };
    // the convex hull of the points (monotone chain), then whether p is inside it
    const hull = (points) => {
        const pts = points.slice().sort((a, b) => a.x - b.x || a.y - b.y), cross = (o, a, b) => (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
        const half = (list) => list.reduce((h, p) => { while (h.length >= 2 && cross(h[h.length - 2], h[h.length - 1], p) <= 0) h.pop(); h.push(p); return h; }, []);
        const lower = half(pts), upper = half(pts.reverse());
        return lower.slice(0, -1).concat(upper.slice(0, -1));
    };
    const inside = (p, poly) => { // the same side of every edge, whichever way round the corners go
        const sides = poly.map((a, i) => { const b = poly[(i + 1) % poly.length]; return (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x); });
        return sides.every((s) => s >= 0) || sides.every((s) => s <= 0);
    };
    const within = (rect, p) => p.x >= rect.left && p.x <= rect.right && p.y >= rect.top && p.y <= rect.bottom;

    for (const group of groups) {
        const link = group.querySelector(".side-link");
        link.addEventListener("mouseenter", (e) => {
            if (open === group) return;
            if (open && start && inside({ x: e.clientX, y: e.clientY }, hull([start, ...corners(open)]))) return; // on the way to the open panel
            show(group, e.clientX, e.clientY);
        });
        link.addEventListener("mousemove", (e) => { if (open === group) start = { x: e.clientX, y: e.clientY }; }); // rests on its group: the shape starts here
        group.addEventListener("focusin", () => { if (open !== group) { const r = link.getBoundingClientRect(); show(group, r.right - 4, r.top + r.height / 2); } });
        group.addEventListener("focusout", (e) => { if (open === group && !group.contains(e.relatedTarget)) hide(); });
    }
    const corners = (group) => {
        const r = group.querySelector(".flyout").getBoundingClientRect();
        return [{ x: r.left, y: r.top }, { x: r.right, y: r.top }, { x: r.right, y: r.bottom }, { x: r.left, y: r.bottom }];
    };
    document.addEventListener("mousemove", (e) => {
        if (!open || !start) return;
        const p = { x: e.clientX, y: e.clientY };
        if (within(open.querySelector(".side-link").getBoundingClientRect(), p) || within(open.querySelector(".flyout").getBoundingClientRect(), p)) return;
        if (!inside(p, hull([start, ...corners(open)]))) hide();
    });
    document.addEventListener("mouseleave", hide);
    document.addEventListener("keydown", (e) => { if (e.key === "Escape" && open) { const link = open.querySelector(".side-link"); hide(); link.blur(); } });
    addEventListener("scroll", hide, { passive: true });
    addEventListener("resize", hide);
})();
