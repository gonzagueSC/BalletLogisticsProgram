@import java.util.List
@import java.util.Map
@param String studioName
@param String page
@param List<Map<String, Object>> days
@param Map<String, String> sent
@param String error
@param boolean thanks
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${page.equals("schedule") ? "Class schedule" : "Book a trial class"} · ${studioName}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="stylesheet" href="/theme.css">
</head>
<body class="embed">
<main>
@if(page.equals("schedule"))
    @for(var day : days)
        <section class="block">
            <h2>${(String) day.get("day")}</h2>
            @if(((List<?>) day.get("classes")).isEmpty())
                <p class="note">No classes.</p>
            @else
                <div class="tablewrap"><table>
                    <thead><tr><th scope="col">Time</th><th scope="col">Class</th><th scope="col">Levels</th></tr></thead>
                    <tbody>
                    @for(var c : (List<String[]>) day.get("classes"))
                        <tr><td>${c[0]}</td><td>${c[1]}@if(!c[3].isEmpty()) <span class="note">(${c[3]})</span>@endif</td><td>${c[2]}</td></tr>
                    @endfor
                    </tbody>
                </table></div>
            @endif
        </section>
    @endfor
@elseif(thanks)
    <section class="block"><h2>Thank you!</h2><p>${studioName} will be in touch soon to find a class.</p></section>
@else
    <form method="post" action="/embed/trial" class="form">
        <h2>Book a trial class at ${studioName}</h2>
        @if(error != null)<p class="error" role="alert">${error}</p>@endif
        <div class="field"><label for="name">Your name</label><input id="name" name="name" value="${sent.getOrDefault("name", "")}" maxlength="80" autocomplete="name" required></div>
        <div class="field"><label for="email">Email</label><input id="email" name="email" type="email" value="${sent.getOrDefault("email", "")}" maxlength="200" autocomplete="email" required></div>
        <div class="field"><label for="phone">Phone</label><input id="phone" name="phone" type="tel" value="${sent.getOrDefault("phone", "")}" maxlength="30" autocomplete="tel"></div>
        <div class="field"><label for="student">Dancer's name and age</label><input id="student" name="student" value="${sent.getOrDefault("student", "")}" maxlength="120" required></div>
        <div class="field"><label for="message">Anything we should know? <span class="note">(optional)</span></label><input id="message" name="message" value="${sent.getOrDefault("message", "")}" maxlength="1000"></div>
        <div class="hp" aria-hidden="true"><label for="website">Leave this empty</label><input id="website" name="website" tabindex="-1" autocomplete="off"></div>
        <button type="submit" class="primary">Send</button>
    </form>
@endif
</main>
</body>
</html>
