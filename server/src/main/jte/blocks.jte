@import server.View
@param View view
@param String csrf
!{long postForms = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).filter(b -> b.inline() != null).count(); boolean hasMain = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).anyMatch(b -> b.actions().stream().anyMatch(server.View.Action::primary));}
    <div class="pagehead">
        @if(view.back() != null)<a class="back" href="${view.back()}" data-back>← Back</a>@endif
        <h1>${view.title()}</h1>
    </div>
    @if(view.side().isEmpty())
        @for(var block : view.blocks())@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain)@endfor
    @else
        <div class="cols">
            <div class="col-main">@for(var block : view.blocks())@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain)@endfor</div>
            <div class="col-side">@for(var block : view.side())@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain)@endfor</div>
        </div>
    @endif
