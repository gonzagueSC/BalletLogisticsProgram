@param String studioName
@param java.util.List<String> notices
@param String demo = null
<!doctype html>
<html lang="${server.Words.lang()}">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${studioName} · ${server.Words.say("Check in")}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    <link rel="stylesheet" href="/theme.css">
    <script src="/static/kiosk.js" defer></script>
</head>
<body class="kiosk">
@for(var notice : notices)<p class="kiosk-notice" role="status">${server.Words.say(notice)}</p>@endfor
@if(demo != null)<p class="kiosk-notice" role="status">This is a try-out: type any name and PIN. Nothing is saved. <a href="/">Back to your studio</a></p>@endif
<main id="app" data-demo="${demo}" aria-live="polite" data-studio="${studioName}" data-lang="${server.Words.lang()}" data-words="${server.Words.kiosk()}">
    <h1>${studioName}</h1>
    <p class="note">${server.Words.say("Loading…")}</p>
</main>
</body>
</html>
