@param String studioName
@param String csrf
@param String error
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
    <form method="post" action="/login" class="form">
        <input type="hidden" name="csrf" value="${csrf}">
        <div class="field"><label for="username">Username</label><input id="username" name="username" autocomplete="username" maxlength="100" required></div>
        <div class="field"><label for="password">Password</label><input id="password" name="password" type="password" autocomplete="current-password" maxlength="200" required></div>
        @if(error != null)
            <p class="error" role="alert">${error}</p>
        @endif
        <button type="submit" class="primary">Sign in</button>
    </form>
</main>
</body>
</html>
