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
<body>
@if(frame.who() != null)
<header class="top">
    <a class="studio" href="${frame.sections()[0][1]}">${frame.studioName()}</a>
    <nav aria-label="Sections">
        @for(var section : frame.sections())
            <a href="${section[1]}" class="${frame.section().equals(section[1]) ? "current" : ""}">${section[0]}</a>
        @endfor
    </nav>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <button type="submit" class="quiet">Sign out (${frame.who()})</button>
    </form>
</header>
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
