@param java.util.List<String[]> tiers
@param int campus
<figure class="tiers"><figcaption id="tiers-caption">Monthly price by number of active students</figcaption>
<table class="tier-list" aria-labelledby="tiers-caption">
    <thead><tr><th scope="col">Students</th><th scope="col">Price</th></tr></thead>
    <tbody>@for(var tier : tiers)<tr><td>${tier[0]}</td><td>${tier[1]}</td></tr>@endfor</tbody>
    <tfoot><tr><td>Each extra campus<span>Your first campus is included</span></td><td>+ $${campus} a month</td></tr></tfoot>
</table></figure>
