@import static server.Words.say
@import server.View
@param View view
@param String csrf
@param String csv = null
!{long postForms = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).filter(b -> b.inline() != null).count(); int downloads = 0; boolean hasMain = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).anyMatch(b -> b.actions().stream().anyMatch(server.View.Action::primary));}
    <div class="pagehead">
        @if(view.back() != null)<a class="back" href="${view.back()}" data-back>← ${say("Back")}</a>@endif
        <h1>${say(view.title())}</h1>
    </div>
    @if(view.side().isEmpty())
        @for(var block : view.blocks())!{if ( block.downloadable() ) downloads++;}@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain, download = csv != null && block.downloadable() ? csv + server.Csv.key(view, block, downloads) : null)@endfor
    @else
        <div class="cols">
            <div class="col-main">@for(var block : view.blocks())!{if ( block.downloadable() ) downloads++;}@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain, download = csv != null && block.downloadable() ? csv + server.Csv.key(view, block, downloads) : null)@endfor</div>
            <div class="col-side">@for(var block : view.side())!{if ( block.downloadable() ) downloads++;}@template.block(block = block, csrf = csrf, primaryForm = postForms == 1 && !hasMain, download = csv != null && block.downloadable() ? csv + server.Csv.key(view, block, downloads) : null)@endfor</div>
        </div>
    @endif
