@param String studioName
@param String csrf
@param String error
@param boolean parent
@param String note
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Sign in · ${studioName}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/theme.css">
</head>
<body>
<main class="login">
    <h1>${studioName}</h1>
    @if(parent)<p class="note">Parent sign-in</p>@endif
    @if(note != null)<p class="notice-box" role="status">${note}</p>@endif
    <form method="post" action="${parent ? "/parent/login" : "/login"}" class="form">
        <input type="hidden" name="csrf" value="${csrf}">
        @if(parent)
        <div class="field"><label for="email">Email</label><input id="email" name="email" type="email" autocomplete="username" maxlength="200" required></div>
        @else
        <div class="field"><label for="username">Username</label><input id="username" name="username" autocomplete="username" maxlength="100" required></div>
        @endif
        <div class="field"><label for="password">Password</label><input id="password" name="password" type="password" autocomplete="current-password" maxlength="200" required></div>
        @if(error != null)
            <p class="error" role="alert">${error}</p>
        @endif
        <button type="submit" class="primary">Sign in</button>
        <p class="forgot"><a href="${parent ? "/parent/forgot" : "/forgot"}">Forgot your password?</a></p>
    </form>
    <p class="note">@if(parent)Studio staff? <a href="/login">Staff sign-in</a>@else Parent? <a href="/parent/login">Parent sign-in</a>@endif</p>
</main>
</body>
</html>
