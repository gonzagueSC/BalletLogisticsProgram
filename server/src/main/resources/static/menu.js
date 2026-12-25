// Runs before the page is drawn, so a menu someone keeps small doesn't open and shut on every page.
if (localStorage.getItem("menu") === "small") document.documentElement.classList.add("menu-small");
