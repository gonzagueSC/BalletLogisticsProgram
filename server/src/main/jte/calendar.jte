@import server.View
@import server.ScheduleCalendar
@import java.util.List
@import static server.Words.say
@param View.Calendar cal
@param List<View.Filter> filters
!{long active = filters.stream().filter(f -> List.of("room", "level", "teacher").contains(f.name()) && !f.value().isEmpty()).count()
    + filters.stream().filter(f -> "checks".equals(f.type()) && f.value().split("\n").length < f.options().size()).count();}
<div class="cal" data-view="${cal.view()}">
    <div class="cal-bar">
        <h2 class="cal-title">${say(cal.title())}</h2>
        <div class="cal-nav">
            <a class="button" href="${cal.previous().href()}">${say(cal.previous().label())}</a>
            <a class="button" href="${cal.zoom().get(3).href()}">${say(cal.zoom().get(3).label())}</a>
            <a class="button" href="${cal.next().href()}">${say(cal.next().label())}</a>
        </div>
        <nav class="cal-zoom" aria-label="${say("Calendar view")}">
            @for(var z : cal.zoom().subList(0, 3))<a href="${z.href()}" aria-current="${z.label().equals(cal.view()) ? "page" : null}">${say(z.label())}</a>@endfor
        </nav>
    </div>
    @if(!filters.isEmpty())
        <details class="cal-filters" open="${active > 0}">
            <summary>${say("Filters")}@if(active > 0) <span class="cal-count">${say(active + " on")}</span>@endif</summary>
            <form method="get" class="filters">
                @for(var f : filters)
                    @if(f.name().equals("view"))
                        <input type="hidden" name="view" value="${f.value()}">
                    @elseif("checks".equals(f.type()))
                        <fieldset class="checks"><legend>${say(f.label())}</legend>
                            @for(var o : f.options())<label class="check k-${ScheduleCalendar.css(o)}"><input type="checkbox" name="${f.name()}" value="${o}" checked="${List.of(f.value().split("\n")).contains(o)}"> ${say(o)}</label>@endfor
                        </fieldset>
                    @elseif(f.options() == null)
                        <label>${say(f.label())} <input name="${f.name()}" value="${f.value()}" inputmode="numeric" placeholder="MM/DD/YYYY"></label>
                    @else
                        <label>${say(f.label())} <select name="${f.name()}">@for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${o.isEmpty() ? say("All") : o}</option>@endfor</select></label>
                    @endif
                @endfor
                <button type="submit" class="primary">${say("Apply")}</button>
            </form>
        </details>
    @endif
    @if(cal.view().equals("Month"))
        <div class="tablewrap"><table class="cal-month">
            <thead><tr><th scope="col" class="cal-wk"><span class="sr">${say("Week")}</span></th>@for(var d : List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"))<th scope="col">${say(d)}</th>@endfor</tr></thead>
            <tbody>
            @for(int i = 0; i < cal.days().size(); i += 7)
                <tr>
                    <th scope="row" class="cal-wk"><a href="${cal.days().get(i).weekHref()}" aria-label="${say(cal.days().get(i).weekLabel())}"><span class="long">${say(cal.days().get(i).weekLabel())}</span><span class="short" aria-hidden="true">›</span></a></th>
                @for(var day : cal.days().subList(i, i + 7))
                    <td class="${day.other() ? "other" : ""}${day.today() ? " today" : ""}">
                        <a class="cal-num" href="${day.href()}" aria-label="${say("Day view") + ", " + say(day.label()) + (day.today() ? ", " + say("today") : "")}">${day.label()}</a>
                        @if(!day.items().isEmpty())
                        <ul class="cal-items">
                            @for(var it : day.items())
                                <li class="k-${it.kind()}${it.cancelled() ? " cancelled" : ""}" title="${it.name()} · ${it.detail()}">
                                    <span class="sr">${say(ScheduleCalendar.label(it.kind()) + (it.cancelled() ? ", cancelled" : ""))}: </span>@if(it.href() != null)<a href="${it.href()}"><b>${it.time()}</b> ${it.name()}</a>@else<b>${it.time()}</b> ${it.name()}@endif
                                </li>
                            @endfor
                        </ul>
                        @endif
                    </td>
                @endfor
                </tr>
            @endfor
            </tbody>
        </table></div>
    @elseif(cal.view().equals("Week"))
        <div class="cal-week">
            @for(var day : cal.days())
                <section class="cal-wday${day.today() ? " today" : ""}">
                    <h3><a href="${day.href()}">${say(day.label())}</a>@if(day.today())<span class="cal-today">${say("Today")}</span>@endif</h3>
                    @if(day.items().isEmpty())<p class="note">${say("Nothing scheduled")}</p>@endif
                    @for(var it : day.items())
                        <div class="cal-card k-${it.kind()}${it.cancelled() ? " cancelled" : ""}">
                            <span class="sr">${say(ScheduleCalendar.label(it.kind()) + (it.cancelled() ? ", cancelled" : ""))}: </span>
                            <div class="cal-time">${it.time()}</div>
                            @if(it.href() != null)<a class="cal-name" href="${it.href()}">${it.name()}</a>@else<div class="cal-name">${it.name()}</div>@endif
                            @if(!it.detail().isBlank())<div class="cal-detail">${it.detail()}</div>@endif
                            @if(!it.note().isBlank())<div class="cal-note">${it.note()}</div>@endif
                        </div>
                    @endfor
                </section>
            @endfor
        </div>
    @else
        <p class="cal-up"><a href="${cal.days().get(0).weekHref()}">‹ ${say(cal.days().get(0).weekLabel())}</a>@if(cal.days().get(0).today())<span class="cal-today">${say("Today")}</span>@endif</p>
        @if(!cal.elsewhere().isEmpty())
            <ul class="cal-elsewhere">
                @for(var it : cal.elsewhere())
                    <li class="k-${it.kind()}${it.cancelled() ? " cancelled" : ""}"><span class="sr">${say(ScheduleCalendar.label(it.kind()) + (it.cancelled() ? ", cancelled" : ""))}: </span><b>${it.time()}</b>
                        @if(it.href() != null)<a href="${it.href()}">${it.name()}</a>@else${it.name()}@endif
                        @if(!it.detail().isBlank())<span class="note"> · ${it.detail()}</span>@endif
                        @if(!it.note().isBlank())<span class="note"> (${it.note()})</span>@endif
                    </li>
                @endfor
            </ul>
        @endif
        @if(cal.rooms().isEmpty())
            <p class="note">${say("No studios yet.")}</p>
        @elseif(cal.days().get(0).items().isEmpty() && cal.elsewhere().isEmpty())
            <p class="note">${say("Nothing scheduled this day.")}</p>
        @else
            !{int axis = 56, column = 180, hour = 56, head = 26;}
            !{int width = axis + column * cal.rooms().size(), height = head + hour * cal.hours() + 4;}
            <div class="cal-daywrap" tabindex="0" aria-label="Day grid, scrolls sideways when there are many studios">
            <svg class="cal-day" viewBox="0 0 ${width} ${height}" width="${width}" height="${height}" role="img" aria-label="${cal.title()}">
                @for(int r = 0; r < cal.rooms().size(); r++)
                    <text class="cal-room" x="${axis + column * r + column / 2}" y="17" text-anchor="middle">${cal.rooms().get(r)}</text>
                    <line class="cal-rule" x1="${axis + column * r}" y1="${head}" x2="${axis + column * r}" y2="${height - 4}"/>
                @endfor
                @for(int h = 0; h <= cal.hours(); h++)
                    !{int hh = cal.firstHour() + h;}
                    <line class="cal-rule" x1="${axis}" y1="${head + hour * h}" x2="${width}" y2="${head + hour * h}"/>
                    @if(h < cal.hours())<text class="cal-hour" x="${axis - 6}" y="${head + hour * h + 12}" text-anchor="end">${(hh % 12 == 0 ? 12 : hh % 12) + (hh < 12 ? " AM" : " PM")}</text>@endif
                @endfor
                @for(var it : cal.days().get(0).items())
                    !{int x = axis + column * it.room() + 3, y = head + it.from() * hour / 60 + 1, h = Math.max(18, (it.to() - it.from()) * hour / 60 - 2);}
                    <g class="k-${it.kind()}">
                        @if(it.href() != null)
                            <a href="${it.href()}"><title>${say(ScheduleCalendar.label(it.kind()))}: ${it.name()} · ${it.time()} · ${it.detail()}</title>
                                <rect class="cal-block" x="${x}" y="${y}" width="${column - 6}" height="${h}" rx="4"/><rect class="cal-edge" x="${x}" y="${y}" width="4" height="${h}"/>
                                <text class="cal-bname" x="${x + 10}" y="${y + 15}">${it.name()}</text>
                                @if(h >= 30)<text class="cal-btime" x="${x + 10}" y="${y + 30}">${it.time()}</text>@endif
                                @if(h >= 46)<text class="cal-btime" x="${x + 10}" y="${y + 44}">${it.detail()}</text>@endif
                            </a>
                        @else
                            <title>${say(ScheduleCalendar.label(it.kind()))}: ${it.name()} · ${it.time()} · ${it.detail()}</title>
                            <rect class="cal-block" x="${x}" y="${y}" width="${column - 6}" height="${h}" rx="4"/><rect class="cal-edge" x="${x}" y="${y}" width="4" height="${h}"/>
                            <text class="cal-bname" x="${x + 10}" y="${y + 15}">${it.name()}</text>
                            @if(h >= 30)<text class="cal-btime" x="${x + 10}" y="${y + 30}">${it.time()}</text>@endif
                            @if(h >= 46)<text class="cal-btime" x="${x + 10}" y="${y + 44}">${it.detail()}</text>@endif
                        @endif
                    </g>
                @endfor
            </svg>
            </div>
        @endif
    @endif
    @if(!cal.legend().isEmpty())
        <p class="cal-legend">@for(var k : cal.legend())<span class="k-${ScheduleCalendar.css(k)}">${say(k)}</span>@endfor</p>
    @endif
</div>
