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
@else
    <section class="block">
        <h2>Try a class at ${studioName}</h2>
        <p>Pick a class that fits your dancer's age and book a trial in a minute.</p>
        <p><a class="button primary" href="/trial" target="_top">Book a trial class</a></p>
    </section>
@endif
</main>
</body>
</html>
