@param String studioName
@param String adminName
@param String csrf
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${studioName} · PointeHQ</title>
</head>
<body>
<main>
    <h1>${studioName}</h1>
    <p>Signed in as ${adminName}.</p>
    <form method="post" action="/logout">
        <input type="hidden" name="csrf" value="${csrf}">
        <button type="submit">Sign out</button>
    </form>
</main>
</body>
</html>
