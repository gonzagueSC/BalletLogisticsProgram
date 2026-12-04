@import server.View
@param View.Calendar cal
<div class="cal" data-view="${cal.view()}">
    <div class="cal-head">
        <a class="button" href="${cal.previous().href()}">${cal.previous().label()}</a>
        <h2>${cal.title()}</h2>
        <a class="button" href="${cal.next().href()}">${cal.next().label()}</a>
        <nav class="cal-zoom" aria-label="Calendar view">
            @for(var z : cal.zoom())<a href="${z.href()}" class="${z.label().equals(cal.view()) ? "current" : ""}">${z.label()}</a>@endfor
        </nav>
    </div>
    @if(cal.view().equals("Month"))
        <div class="tablewrap"><table class="cal-month">
            <thead><tr>@for(var d : java.util.List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"))<th scope="col">${d}</th>@endfor</tr></thead>
            <tbody>
            @for(int i = 0; i < cal.days().size(); i += 7)
                <tr>
                @for(var day : cal.days().subList(i, i + 7))
                    <td class="${day.other() ? "other" : ""} ${day.today() ? "today" : ""}">
                        <div class="cal-date">
                            @if(day.weekHref() != null)<a class="cal-week" href="${day.weekHref()}">${day.weekLabel()}</a>@endif
                            <a class="cal-num" href="${day.href()}" aria-label="Day view, ${day.label()}">${day.label()}</a>
                        </div>
                        <ul class="cal-items">
                            @for(var it : day.items())
                                <li class="k-${it.kind()} ${it.cancelled() ? "cancelled" : ""}" title="${it.detail()}">
                                    @if(it.href() != null)<a href="${it.href()}"><b>${it.time()}</b> ${it.name()}</a>@else<b>${it.time()}</b> ${it.name()}@endif
                                </li>
                            @endfor
                        </ul>
                    </td>
                @endfor
                </tr>
            @endfor
            </tbody>
        </table></div>
    @elseif(cal.view().equals("Week"))
        <div class="tablewrap"><table class="cal-week">
            <thead><tr>@for(var day : cal.days())<th scope="col" class="${day.today() ? "today" : ""}"><a href="${day.href()}">${day.label()}</a></th>@endfor</tr></thead>
            <tbody><tr>
            @for(var day : cal.days())
                <td class="${day.today() ? "today" : ""}">
                    @if(day.items().isEmpty())<p class="note">—</p>@endif
                    @for(var it : day.items())
                        <div class="cal-card k-${it.kind()} ${it.cancelled() ? "cancelled" : ""}">
                            <div class="cal-time">${it.time()}</div>
                            @if(it.href() != null)<a class="cal-name" href="${it.href()}">${it.name()}</a>@else<div class="cal-name">${it.name()}</div>@endif
                            @if(!it.detail().isBlank())<div class="cal-detail">${it.detail()}</div>@endif
                            @if(!it.note().isBlank())<div class="cal-note">${it.note()}</div>@endif
                        </div>
                    @endfor
                </td>
            @endfor
            </tr></tbody>
        </table></div>
    @else
        @if(!cal.elsewhere().isEmpty())
            <ul class="cal-elsewhere">
                @for(var it : cal.elsewhere())
                    <li class="k-${it.kind()} ${it.cancelled() ? "cancelled" : ""}"><b>${it.time()}</b>
                        @if(it.href() != null)<a href="${it.href()}">${it.name()}</a>@else${it.name()}@endif
                        @if(!it.detail().isBlank())<span class="note"> · ${it.detail()}</span>@endif
                        @if(!it.note().isBlank())<span class="note"> (${it.note()})</span>@endif
                    </li>
                @endfor
            </ul>
        @endif
        @if(cal.rooms().isEmpty())
            <p class="note">No studios yet.</p>
        @else
            !{int axis = 56, column = 180, hour = 56, head = 26;}
            !{int width = axis + column * cal.rooms().size(), height = head + hour * cal.hours() + 4;}
            <div class="cal-daywrap">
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
                            <a href="${it.href()}"><title>${it.name()} · ${it.time()} · ${it.detail()}</title>
                                <rect class="cal-block" x="${x}" y="${y}" width="${column - 6}" height="${h}" rx="3"/><rect class="cal-edge" x="${x}" y="${y}" width="4" height="${h}"/>
                                <text class="cal-bname" x="${x + 9}" y="${y + 14}">${it.name()}</text>
                                @if(h >= 30)<text class="cal-btime" x="${x + 9}" y="${y + 28}">${it.time()}</text>@endif
                                @if(h >= 44)<text class="cal-btime" x="${x + 9}" y="${y + 42}">${it.detail()}</text>@endif
                            </a>
                        @else
                            <title>${it.name()} · ${it.time()} · ${it.detail()}</title>
                            <rect class="cal-block" x="${x}" y="${y}" width="${column - 6}" height="${h}" rx="3"/><rect class="cal-edge" x="${x}" y="${y}" width="4" height="${h}"/>
                            <text class="cal-bname" x="${x + 9}" y="${y + 14}">${it.name()}</text>
                            @if(h >= 30)<text class="cal-btime" x="${x + 9}" y="${y + 28}">${it.time()}</text>@endif
                            @if(h >= 44)<text class="cal-btime" x="${x + 9}" y="${y + 42}">${it.detail()}</text>@endif
                        @endif
                    </g>
                @endfor
            </svg>
            </div>
        @endif
    @endif
    @if(!cal.legend().isEmpty())
        <p class="cal-legend">@for(var k : cal.legend())<span class="k-${server.ScheduleCalendar.css(k)}">${k}</span>@endfor</p>
    @endif
</div>
