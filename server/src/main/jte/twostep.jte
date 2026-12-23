@param String heading
@param String csrf
@param String action
@param String error
@param String qr
@param String secret
@param java.util.List<String> codes
@param boolean remember
@param String next
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Two-step sign-in · ${heading}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    <link rel="stylesheet" href="/theme.css">
</head>
<body>
<main class="login">
    <h1>${heading}</h1>
    @if(codes != null)
        <p class="note">Two-step sign-in is on. Save these backup codes somewhere safe, like your password manager. Each one signs you in once if you lose your phone. They won't be shown again.</p>
        <ul class="backup-codes">
            @for(String c : codes)<li><code>${c}</code></li>@endfor
        </ul>
        <p><a class="button primary" href="${next}">I've saved them. Continue</a></p>
    @else
        @if(qr != null)
            <p class="note">Set up two-step sign-in. Scan this code with an authenticator app (1Password, Google Authenticator, Authy…), then type the 6 digits it shows.</p>
            <div class="qr-box">$unsafe{qr}</div>
            <p class="note">Can't scan? Type this key into the app: <code>${secret}</code></p>
        @else
            <p class="note">Type the 6-digit code from your authenticator app, or one of your backup codes.</p>
        @endif
        <form method="post" action="${action}" class="form">
            <input type="hidden" name="csrf" value="${csrf}">
            <div class="field"><label for="code">Code</label><input id="code" name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="40" required autofocus></div>
            @if(remember)
            <label class="check"><input name="remember" type="checkbox" value="yes">Remember this computer for 30 days</label>
            @endif
            @if(error != null)
                <p class="error" role="alert">${error}</p>
            @endif
            <button type="submit" class="primary">@if(qr != null)Turn on two-step@else Sign in@endif</button>
        </form>
    @endif
</main>
</body>
</html>
