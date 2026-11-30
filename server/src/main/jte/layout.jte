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
@if(frame.adminName() != null)
<header class="top">
    <a class="studio" href="/">${frame.studioName()}</a>
    <nav aria-label="Sections">
        @for(var section : Frame.SECTIONS)
            <a href="${section[1]}" class="${frame.section().equals(section[1]) ? "current" : ""}">${section[0]}</a>
        @endfor
    </nav>
    <form method="post" action="/logout" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <button type="submit" class="quiet">Sign out (${frame.adminName()})</button>
    </form>
</header>
@endif
<main>
    ${content}
</main>
</body>
</html>
