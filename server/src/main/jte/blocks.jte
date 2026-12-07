@import server.View
@param View view
@param String csrf
    <div class="pagehead">
        @if(view.back() != null)<a class="back" href="${view.back()}" data-back>← Back</a>@endif
        <h1>${view.title()}</h1>
    </div>
    @for(var block : view.blocks())
        <section class="block">
            @if(block.heading() != null)<h2>${block.heading()}</h2>@endif
            @if(block.note() != null)<p class="note">${block.note()}</p>@endif
            @if(!block.filters().isEmpty() && block.calendar() == null)
                <form method="get" class="filters">
                    @for(var f : block.filters())
                        @if("hidden".equals(f.type()))
                            <input type="hidden" name="${f.name()}" value="${f.value()}">
                        @elseif("checks".equals(f.type()))
                            <fieldset class="checks"><legend>${f.label()}</legend>
                                @for(var o : f.options())<label class="check"><input type="checkbox" name="${f.name()}" value="${o}" checked="${java.util.List.of(f.value().split("\n")).contains(o)}"> ${server.View.label(o)}</label>@endfor
                            </fieldset>
                        @else
                        <label>${f.label()}
                            @if(f.options() == null)
                                <input name="${f.name()}" value="${f.value()}">
                            @else
                                <select name="${f.name()}">
                                    @for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${o.isEmpty() ? "All" : server.View.label(o)}</option>@endfor
                                </select>
                            @endif
                        </label>
                        @endif
                    @endfor
                    <button type="submit">Show</button>
                </form>
            @endif
            @if(!block.facts().isEmpty())
                <dl class="facts">
                    @for(var fact : block.facts())<dt>${fact.label()}</dt><dd>${fact.value()}</dd>@endfor
                </dl>
            @endif
            @if(block.table() != null)
                @if(block.table().rows().isEmpty())
                    <p class="note">${block.table().empty()}</p>
                @else
                    <div class="tablewrap"><table>
                        <thead><tr>@for(var c : block.table().columns())<th scope="col">${c}</th>@endfor</tr></thead>
                        <tbody>
                        @for(var row : block.table().rows())
                            <tr>
                                @for(var cell : row.cells())
                                    <td class="${cell.flagged() ? "flagged" : ""}">@if(cell.href() != null)<a href="${cell.href()}">${cell.text()}</a>@else${cell.text()}@endif</td>
                                @endfor
                                @if(!row.actions().isEmpty())
                                    <td class="rowactions">@template.actions(actions = row.actions(), csrf = csrf)</td>
                                @endif
                            </tr>
                        @endfor
                        </tbody>
                    </table></div>
                @endif
            @endif
            @if(block.calendar() != null)
                @template.calendar(cal = block.calendar(), filters = block.filters())
            @endif
            @if(block.inline() != null)
                <form method="post" action="${block.inline().action()}" class="filters" enctype="${block.inline().upload() ? "multipart/form-data" : null}">
                    <input type="hidden" name="csrf" value="${csrf}">
                    @for(var f : block.inline().fields())
                        @if("file".equals(f.type()))
                            <label>${f.label()} <input type="file" name="${f.name()}" accept="${f.value()}" required></label>
                        @elseif("password".equals(f.type()))
                            <label>${f.label()} <input type="password" name="${f.name()}" maxlength="200" autocomplete="current-password" required></label>
                        @elseif("checkbox".equals(f.type()))
                            <label class="check"><input type="checkbox" name="${f.name()}" required> ${f.label()}</label>
                        @elseif("checks".equals(f.type()))
                            <fieldset class="checks"><legend>${f.label()}</legend>
                                @for(var o : f.options())<label class="check"><input type="checkbox" name="${f.name()}" value="${o}" checked="${java.util.List.of(f.value().split("\n")).contains(o)}"> ${server.View.label(o)}</label>@endfor
                            </fieldset>
                        @elseif(f.options() != null)
                            <label>${f.label()} <select name="${f.name()}">@for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${o}</option>@endfor</select></label>
                        @else
                            <label>${f.label()} <input name="${f.name()}" value="${f.value()}" maxlength="100"></label>
                        @endif
                    @endfor
                    <button type="submit">${block.inline().button()}</button>
                </form>
            @endif
            @if(!block.actions().isEmpty())
                <div class="actions">@template.actions(actions = block.actions(), csrf = csrf)</div>
            @endif
        </section>
    @endfor
