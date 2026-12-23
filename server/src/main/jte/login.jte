@import static server.Words.say
@param String studioName
@param String csrf
@param String error
@param boolean parent
@param String note
<!doctype html>
<html lang="${server.Words.lang()}">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${say("Sign in")} · ${studioName}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    <link rel="stylesheet" href="/theme.css">
</head>
<body>
<main class="login">
    <h1>${studioName}</h1>
    @if(parent)<p class="note">${say("Parent sign-in")} · <a href="/parent/language?to=${"es".equals(server.Words.lang()) ? "en" : "es"}" lang="${"es".equals(server.Words.lang()) ? "en" : "es"}">${"es".equals(server.Words.lang()) ? "English" : "Español"}</a></p>@endif
    @if(note != null)<p class="notice-box" role="status">${say(note)}</p>@endif
    <form method="post" action="${parent ? "/parent/login" : "/login"}" class="form">
        <input type="hidden" name="csrf" value="${csrf}">
        @if(parent)
        <div class="field"><label for="email">${say("Email")}</label><input id="email" name="email" type="email" autocomplete="username" maxlength="200" required></div>
        @else
        <div class="field"><label for="username">Username</label><input id="username" name="username" autocomplete="username" maxlength="100" required></div>
        @endif
        <div class="field"><label for="password">${say("Password")}</label><input id="password" name="password" type="password" autocomplete="current-password" maxlength="200" required></div>
        @if(error != null)
            <p class="error" role="alert">${say(error)}</p>
        @endif
        <button type="submit" class="primary">${say("Sign in")}</button>
        <p class="forgot"><a href="${parent ? "/parent/forgot" : "/forgot"}">${say("Forgot your password?")}</a></p>
    </form>
    <p class="note">@if(parent)${say("Studio staff?")} <a href="/login">${say("Staff sign-in")}</a>@else Parent? <a href="/parent/login">Parent sign-in</a>@endif</p>
</main>
</body>
</html>
