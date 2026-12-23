@import static server.Words.say
@import server.View
@import java.util.List
@param List<View.Action> actions
@param String csrf
@for(var a : actions)
    @if(a.post())
        <form method="post" action="${a.href()}" class="inline" data-confirm="${say(a.confirm())}">
            <input type="hidden" name="csrf" value="${csrf}">
            <button type="submit" class="${a.danger() ? "danger" : a.primary() ? "primary" : ""}">${say(a.label())}</button>
        </form>
    @else
        <a class="${a.primary() ? "button primary" : "button"}" href="${a.href()}">${say(a.label())}</a>
    @endif
@endfor
