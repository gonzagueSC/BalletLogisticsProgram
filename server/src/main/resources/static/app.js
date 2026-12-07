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

