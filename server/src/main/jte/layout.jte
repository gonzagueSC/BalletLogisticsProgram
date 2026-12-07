@import server.Web.Frame
@param Frame frame
@param String title
@param gg.jte.Content content
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${title} · ${frame.studioName()}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/theme.css">
    <script src="/static/app.js" defer></script>
</head>
<body class="${frame.who() != null ? "app" : "outside"}">
@if(frame.who() != null)
@template.top(frame = frame)
@endif
@if(frame.notice() != null)
<p class="notice" role="status">${frame.notice()}</p>
@endif
<main>
    ${content}
</main>
@if(frame.who() != null && !frame.signOut().equals("/ops/logout"))
<footer class="sitefoot"><a href="${frame.signOut().startsWith("/parent") ? "/parent/report" : "/report"}">Report a problem</a></footer>
@endif
</body>
</html>
