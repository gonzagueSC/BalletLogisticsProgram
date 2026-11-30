@param String studioName
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${studioName} · Check in</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/theme.css">
    <script src="/static/kiosk.js" defer></script>
</head>
<body class="kiosk">
<main id="app" aria-live="polite" data-studio="${studioName}">
    <h1>${studioName}</h1>
    <p class="note">Loading…</p>
</main>
</body>
</html>
