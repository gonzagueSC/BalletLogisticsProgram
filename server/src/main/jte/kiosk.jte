@param String studioName
@param java.util.List<String> notices
<!doctype html>
<html lang="${server.Words.lang()}">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${studioName} · ${server.Words.say("Check in")}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/theme.css">
    <script src="/static/kiosk.js" defer></script>
</head>
<body class="kiosk">
@for(var notice : notices)<p class="kiosk-notice" role="status">${server.Words.say(notice)}</p>@endfor
<main id="app" aria-live="polite" data-studio="${studioName}" data-lang="${server.Words.lang()}" data-words="${server.Words.kiosk()}">
    <h1>${studioName}</h1>
    <p class="note">${server.Words.say("Loading…")}</p>
</main>
</body>
</html>
