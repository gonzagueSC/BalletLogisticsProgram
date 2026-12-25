@import static server.Words.say
@import server.View
@param View.Block block
@param String csrf
@param boolean primaryForm
@param String download = null
        <section class="block">
            @if(block.heading() != null)<h2>${say(block.heading())}</h2>@endif
            @if(block.note() != null)<p class="note">${say(block.note())}</p>@endif
            @if(!block.filters().isEmpty() && block.calendar() == null)
                <form method="get" class="filters">
                    @for(var f : block.filters())
                        @if("hidden".equals(f.type()))
                            <input type="hidden" name="${f.name()}" value="${f.value()}">
                        @elseif("checks".equals(f.type()))
                            <fieldset class="checks"><legend>${say(f.label())}</legend>
                                @for(var o : f.options())<label class="check"><input type="checkbox" name="${f.name()}" value="${o}" checked="${java.util.List.of(f.value().split("\n")).contains(o)}"> ${say(server.View.label(o))}</label>@endfor
                            </fieldset>
                        @else
                        <label>${say(f.label())}
                            @if(f.options() == null)
                                <input name="${f.name()}" value="${f.value()}" type="${"date".equals(f.type()) ? "date" : "text"}">
                            @else
                                <select name="${f.name()}">
                                    @for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${say(o.isEmpty() ? "All" : server.View.label(o))}</option>@endfor
                                </select>
                            @endif
                        </label>
                        @endif
                    @endfor
                    <button type="submit">${say("Show")}</button>
                </form>
            @endif
            @if(!block.facts().isEmpty() && (block.chart() != null || block.facts().stream().anyMatch(f -> f.change() != null)))
                <dl class="tiles">
                    @for(var fact : block.facts())<div><dt>${say(fact.label())}</dt><dd>${say(fact.value())}</dd>@if(fact.change() != null)<dd class="change">${say(fact.change())}</dd>@endif</div>@endfor
                </dl>
            @elseif(!block.facts().isEmpty())
                <dl class="facts">
                    @for(var fact : block.facts())<dt>${say(fact.label())}</dt><dd>${say(fact.value())}</dd>@endfor
                </dl>
            @endif
            @if(block.chart() != null)
                !{var ch = block.chart();}
                <figure class="chart">
                    $unsafe{ch.svg()}
                    @if("grid".equals(ch.kind()))
                        <p class="legend"><span>Less</span>@for(int q = 0; q <= 6; q++)<span class="swatch q${q}" aria-hidden="true"></span>@endfor<span>More</span></p>
                    @elseif(ch.series().size() > 1)
                        <ul class="legend">
                            @for(int i = 0; i < ch.series().size(); i++)<li><span class="key ${"line".equals(ch.kind()) ? "line-key" : "bar-key"} s${i + 1}" aria-hidden="true"></span>${ch.series().get(i).name()}</li>@endfor
                        </ul>
                    @endif
                    <details class="chart-table">
                        <summary>Show as a table</summary>
                        <div class="tablewrap"><table>
                            @if("grid".equals(ch.kind()))
                                <thead><tr><th scope="col"></th>@for(var col : ch.columns())<th scope="col">${col}</th>@endfor</tr></thead>
                                <tbody>@for(var row : ch.series())<tr><th scope="row">${row.name()}</th>@for(var v : row.values())<td>${ch.value(v)}</td>@endfor</tr>@endfor</tbody>
                            @else
                                <thead><tr><th scope="col"></th>@for(var se : ch.series())<th scope="col">${se.name()}</th>@endfor</tr></thead>
                                <tbody>@for(int i = 0; i < ch.columns().size(); i++)<tr><th scope="row">${ch.columns().get(i)}</th>@for(var se : ch.series())<td>${ch.value(se.values().get(i))}</td>@endfor</tr>@endfor</tbody>
                            @endif
                        </table></div>
                    </details>
                </figure>
            @endif
            @if(block.table() != null)
                @if(block.table().rows().isEmpty())
                    <p class="note">${say(block.table().empty())}</p>
                @else
                    <div class="tablewrap"><table>
                        <thead><tr>@for(var c : block.table().columns())<th scope="col">${say(c)}</th>@endfor</tr></thead>
                        <tbody>
                        @for(var row : block.table().rows())
                            <tr class="${row.more().isEmpty() ? null : "stack"}">
                                @for(var cell : row.cells())
                                    <td class="${cell.flagged() ? "flagged" : ""}">@if(cell.meter() != null)<meter min="0" max="1" value="${cell.meter()}"></meter> @endif@if(cell.href() != null)<a href="${cell.href()}">${say(cell.text())}</a>@else${say(cell.text())}@endif@if(!cell.warning().isEmpty())<span class="warning">${cell.warning()}</span>@endif</td>
                                @endfor
                                @if(!row.actions().isEmpty())
                                    <td class="rowactions">@template.actions(actions = row.actions(), csrf = csrf)
                                        @if(!row.more().isEmpty())
                                            <details class="more"><summary class="button" aria-label="${say("More")}: ${row.cells().getFirst().text()}">${say("More")}</summary>@template.actions(actions = row.more(), csrf = csrf)</details>
                                        @endif
                                    </td>
                                @endif
                            </tr>
                        @endfor
                        </tbody>
                    </table></div>
                @endif
            @endif
            @if(download != null)<p class="download"><a href="${download}" download>${say("Download as a spreadsheet")}</a></p>@endif
            @if(!block.thread().isEmpty())
                <ol class="thread">
                    @for(var b : block.thread())
                        <li class="${b.mine() ? "mine" : null}"><p class="meta">${b.who()} · ${say(b.when())}@if(b.reported()) · <strong>${say("Reported")}</strong>@elseif(b.report() != null) · <a href="${b.report()}">${say("Report")}</a>@endif</p><p class="bubble">${b.text()}</p></li>
                    @endfor
                </ol>
            @endif
            @if(block.calendar() != null)
                @template.calendar(cal = block.calendar(), filters = block.filters())
            @endif
            @if(block.inline() != null)
                <form method="post" action="${block.inline().action()}" class="filters inline-form" enctype="${block.inline().upload() ? "multipart/form-data" : null}">
                    <input type="hidden" name="csrf" value="${csrf}">
                    @for(var f : block.inline().fields())
                        @if("file".equals(f.type()))
                            <label>${say(f.label())} <input type="file" name="${f.name()}" accept="${f.value()}" required></label>
                        @elseif("password".equals(f.type()))
                            <label>${say(f.label())} <input type="password" name="${f.name()}" maxlength="200" autocomplete="current-password" required></label>
                        @elseif("date".equals(f.type()))
                            <label>${say(f.label())} <input type="date" name="${f.name()}" value="${f.value()}" required></label>
                        @elseif("textarea".equals(f.type()) || "notes".equals(f.type()))
                            <label class="wide">${say(f.label())} <textarea name="${f.name()}" rows="4" maxlength="4000" required="${"textarea".equals(f.type())}">${f.value()}</textarea></label>
                        @elseif("checkbox".equals(f.type()))
                            <label class="check"><input type="checkbox" name="${f.name()}" required> ${say(f.label())}</label>
                        @elseif("checks".equals(f.type()))
                            <fieldset class="checks"><legend>${say(f.label())}</legend>
                                @for(var o : f.options())<label class="check"><input type="checkbox" name="${f.name()}" value="${o}" checked="${java.util.List.of(f.value().split("\n")).contains(o)}"> ${say(server.View.label(o))}</label>@endfor
                            </fieldset>
                        @elseif(f.options() != null)
                            <label>${say(f.label())} <select name="${f.name()}">@for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${say(server.View.label(o))}</option>@endfor</select></label>
                        @else
                            <label>${say(f.label())} <input name="${f.name()}" value="${f.value()}" maxlength="100"></label>
                        @endif
                    @endfor
                    <button type="submit" class="${primaryForm ? "primary" : null}">${say(block.inline().button())}</button>
                </form>
            @endif
            @if(!block.actions().isEmpty())
                <div class="actions">@template.actions(actions = block.actions(), csrf = csrf)</div>
            @endif
        </section>
