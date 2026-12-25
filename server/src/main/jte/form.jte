@import static server.Words.say
@import server.Web.Frame
@import server.Web.FormField
@import java.util.List
@param Frame frame
@param String title
@param String back
@param String action
@param List<FormField> fields
@param String error
@param String button
@param String skip = null
@template.layout(frame = frame, title = title, content = @`
    <div class="pagehead">
        @if(back != null)<a class="back" href="${back}" data-back>← ${say("Back")}</a>@endif
        <h1>${say(title)}</h1>
    </div>
    <form method="post" action="${action}" class="form">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        @if(error != null)<p class="error" role="alert">${say(error)}</p>@endif
        @for(var f : fields)
            <div class="field">
                @if(f.toggle())
                    <label class="check"><input type="checkbox" name="${f.name()}" value="true" checked="${"true".equals(f.value())}"> ${say(server.View.sentence(f.label()))}</label>
                @else
                    <label for="${f.name()}">${say(server.View.sentence(f.label()))}@if(f.required())<span class="req" aria-hidden="true"> *</span>@endif</label>
                    @if(f.options() != null)
                        <select id="${f.name()}" name="${f.name()}" required="${f.required()}">
                            @for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${say(server.View.label(o))}</option>@endfor
                        </select>
                    @elseif(f.password())
                        <input id="${f.name()}" name="${f.name()}" type="password" autocomplete="new-password" maxlength="200" placeholder="${say(f.placeholder())}">
                    @else
                        <input id="${f.name()}" name="${f.name()}" value="${f.value()}" placeholder="${f.placeholder()}" maxlength="2000">
                    @endif
                @endif
                @if(f.error() != null)<p class="error" role="alert">${say(f.error())}</p>@endif
            </div>
        @endfor
        <button type="submit" class="primary">${say(button)}</button>
    </form>
    @if(skip != null)<form method="post" action="${skip}" class="skip"><input type="hidden" name="csrf" value="${frame.csrf()}"><button type="submit">${say("Skip for now")}</button></form>@endif
`)
