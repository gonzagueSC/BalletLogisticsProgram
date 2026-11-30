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
