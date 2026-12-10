@import server.Web.Frame
@import java.util.List
@param Frame frame
@param String problem
@param String billing
@param String defaultPlan
@param String quarterStart
@param String dropIn
@param List<String[]> rows
@param List<String[]> months
@template.layout(frame = frame, title = "Prices and billing", content = @`
    <div class="pagehead">
        <a class="back" href="/tuition" data-back>← Back</a>
        <h1>Prices and billing</h1>
    </div>
    <p class="note">Selling cards of classes for short stays and visitors? <a href="/tuition/punch-cards">Punch cards</a></p>
    <form method="post" action="/tuition/pricing" class="pricing">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        @if(problem != null)<p class="error" role="alert">${problem}</p>@endif
        <section class="block">
            <h2>How you bill</h2>
            <fieldset class="choices">
                <legend class="sr">How you bill</legend>
                <label class="check"><input type="radio" name="billing" value="monthly" checked="${billing.equals("monthly")}"> Every month</label>
                <label class="check"><input type="radio" name="billing" value="quarterly" checked="${billing.equals("quarterly")}"> Every quarter</label>
                <label class="check"><input type="radio" name="billing" value="both" checked="${billing.equals("both")}"> Both: each student's plan says which</label>
            </fieldset>
            <div class="pricing-row">
                <label>New students' plan
                    <select name="default">
                        @for(var p : List.of("Monthly", "Quarterly", "Drop-in"))<option value="${p}" selected="${p.equals(defaultPlan)}">${p}</option>@endfor
                    </select>
                </label>
                <label>Quarters start in
                    <select name="quarter">
                        @for(var m : months)<option value="${m[0]}" selected="${m[0].equals(quarterStart)}">${m[1]}</option>@endfor
                    </select>
                </label>
            </div>
            <p class="note">Quarters are three months each, starting with the month you choose (September makes Sep–Nov, Dec–Feb, Mar–May and Jun–Aug).</p>
        </section>
        <section class="block">
            <h2>Prices by classes a week</h2>
            <p class="note">Count each class meeting: a class on Monday and Wednesday is 2 a week. Leave a box empty if you don't offer it.</p>
            <div class="tablewrap"><table class="price-table">
                <thead><tr><th scope="col">Classes a week</th><th scope="col">A month</th><th scope="col">A quarter</th></tr></thead>
                <tbody>
                @for(var r : rows)
                    <tr>
                        <th scope="row">${r[1]}</th>
                        <td><label class="money"><span aria-hidden="true">$</span><input name="m${r[0]}" value="${r[2]}" inputmode="decimal" aria-label="${r[1]}, a month"></label></td>
                        <td><label class="money"><span aria-hidden="true">$</span><input name="q${r[0]}" value="${r[3]}" inputmode="decimal" aria-label="${r[1]}, a quarter"></label></td>
                    </tr>
                @endfor
                </tbody>
            </table></div>
        </section>
        <section class="block">
            <h2>Drop-in price</h2>
            <p class="note">For drop-in students, and for any class beyond what a student's plan covers.</p>
            <label class="money"><span aria-hidden="true">$</span><input name="dropin" value="${dropIn}" inputmode="decimal" aria-label="Drop-in price, per class"></label>
        </section>
        <button type="submit" class="primary">Save the prices</button>
    </form>
`)
