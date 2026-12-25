@import static server.Words.say
@import server.Web.Frame
@param Frame frame
@param String title
@param gg.jte.Content content
<!doctype html>
<html lang="${server.Words.lang()}">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${say(title)} · ${frame.studioName()}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    <link rel="stylesheet" href="/theme.css">
    <script src="/static/menu.js"></script>
    <script src="/static/app.js" defer></script>
</head>
<body class="${frame.who() != null ? "app" : "outside"}">
@if(frame.who() != null)
@template.top(frame = frame)
@endif
@if(frame.notice() != null)
<p class="notice" role="status">${say(frame.notice())}@if(frame.notice().equals(server.Setup.NOTICE)) <a class="button primary" href="/setup">Finish and pay</a>@endif</p>
@endif
<main>
    ${content}
</main>
@if(frame.who() != null && !frame.signOut().equals("/ops/logout"))
<footer class="sitefoot"><a href="${frame.signOut().startsWith("/parent") ? "/parent/report" : "/report"}">${say("Report a problem")}</a></footer>
@endif
</body>
</html>
