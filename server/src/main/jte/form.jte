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
@template.layout(frame = frame, title = title, content = @`
    <div class="pagehead">
        @if(back != null)<a class="back" href="${back}" data-back>← Back</a>@endif
        <h1>${title}</h1>
    </div>
    <form method="post" action="${action}" class="form">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        @if(error != null)<p class="error" role="alert">${error}</p>@endif
        @for(var f : fields)
            <div class="field">
                @if(f.toggle())
                    <label class="check"><input type="checkbox" name="${f.name()}" value="true" checked="${"true".equals(f.value())}"> ${server.View.sentence(f.label())}</label>
                @else
                    <label for="${f.name()}">${server.View.sentence(f.label())}@if(f.required())<span class="req" aria-hidden="true"> *</span>@endif</label>
                    @if(f.options() != null)
                        <select id="${f.name()}" name="${f.name()}" required="${f.required()}">
                            @for(var o : f.options())<option value="${o}" selected="${o.equals(f.value())}">${server.View.label(o)}</option>@endfor
                        </select>
                    @elseif(f.password())
                        <input id="${f.name()}" name="${f.name()}" type="password" autocomplete="new-password" maxlength="200" placeholder="${f.placeholder()}">
                    @else
                        <input id="${f.name()}" name="${f.name()}" value="${f.value()}" placeholder="${f.placeholder()}" maxlength="2000">
                    @endif
                @endif
                @if(f.error() != null)<p class="error" role="alert">${f.error()}</p>@endif
            </div>
        @endfor
        <button type="submit" class="primary">${button}</button>
    </form>
`)
