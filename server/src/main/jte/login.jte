@param String studioName
@param String csrf
@param String error
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Sign in · ${studioName}</title>
</head>
<body>
<main>
    <h1>${studioName}</h1>
    <form method="post" action="/login">
        <input type="hidden" name="csrf" value="${csrf}">
        <label>Username <input name="username" autocomplete="username" maxlength="100" required></label>
        <label>Password <input name="password" type="password" autocomplete="current-password" maxlength="200" required></label>
        @if(error != null)
            <p role="alert">${error}</p>
        @endif
        <button type="submit">Sign in</button>
    </form>
</main>
</body>
</html>
