@import static server.Words.say
@import server.Web.Frame
@import server.Icons
@param Frame frame
!{var open = frame.group();}
<aside class="side" aria-label="Menu">
    <div class="side-head">
        <a class="studio" href="${frame.nav().getFirst().href()}">${frame.studioName()}</a>
        <button type="button" class="side-toggle side-small" data-menu-small aria-expanded="true"><span class="sr">${say("Menu")}</span><svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="3.5" y="4.5" width="17" height="15" rx="2.5"/><path d="M9.5 4.5v15"/></svg></button>
    </div>
    @if(frame.workspace() != null)
    <details class="workspace">
        <summary>Workspace: ${frame.workspace()}</summary>
        <form method="post" action="/workspace">
            <input type="hidden" name="csrf" value="${frame.csrf()}">
            @for(var w : frame.workspaces())<button type="submit" name="workspace" value="${w}" aria-pressed="${w.equals(frame.workspace()) ? "true" : "false"}">${w}</button>@endfor
        </form>
    </details>
    @endif
    @if(frame.who() != null && frame.workspace() != null)
    <button type="button" class="search-open" data-search>Search<kbd>⌘K</kbd></button>
    @endif
    <nav aria-label="Sections">
        @for(var g : frame.nav())
            @if(g.items().size() > 1)
                !{var listId = "group-" + g.icon();}
                <div class="side-group${g == open ? " expanded" : ""}">
                    <div class="side-row">
                        <a class="side-link${g == open ? " open" : ""}" href="${g.href()}">$unsafe{Icons.svg(g.icon())}<span>${say(g.label())}</span></a>
                        <button type="button" class="side-toggle" aria-expanded="${g == open ? "true" : "false"}" aria-controls="${listId}" data-toggle="">
                            <span class="sr">${say((g == open ? "Hide " : "Show ") + g.label() + " pages")}</span><svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m9 6 6 6-6 6"/></svg>
                        </button>
                    </div>
                    <div class="side-items" id="${listId}">
                        @for(var i : g.items())<a href="${i.href()}" aria-current="${i.href().equals(frame.current()) ? "page" : null}">${say(i.label())}</a>@endfor
                    </div>
                </div>
            @else
                <a class="side-link${g == open ? " open" : ""}" href="${g.href()}" aria-current="${g == open ? "page" : null}">$unsafe{Icons.svg(g.icon())}<span>${say(g.label())}</span></a>
            @endif
        @endfor
    </nav>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <p class="who">${say("Signed in as " + frame.who())}</p>
        <button type="submit">${say("Sign out")}</button>
    </form>
</aside>
<header class="phonebar">
    <a class="studio" href="${frame.nav().getFirst().href()}">${frame.studioName()}</a>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <button type="submit">${say("Sign out")}</button>
    </form>
</header>
@if(frame.nav().size() > 1)
<nav class="tabbar" aria-label="Sections">
    @for(var g : frame.tabs())
        <a href="${g.href()}" aria-current="${g == open ? "page" : null}">$unsafe{Icons.svg(g.icon())}<span>${say(g.label())}</span></a>
    @endfor
    @if(frame.more())
        <a href="${frame.menu()}" aria-current="${frame.inMore() ? "page" : null}">$unsafe{Icons.svg("more")}<span>${say("More")}</span></a>
    @endif
</nav>
@endif
@if(open != null && open.items().size() > 1)
<nav class="subnav" aria-label="${say(open.label())}">
    @for(var i : open.items())<a href="${i.href()}" aria-current="${i.href().equals(frame.current()) ? "page" : null}">${say(i.label())}</a>@endfor
</nav>
@endif
@if(frame.who() != null && frame.workspace() != null)
<dialog class="search" id="search" aria-label="Search">
    <form method="dialog" class="search-box">
        <input type="search" name="q" placeholder="Search pages and students" aria-label="Search pages and students" autocomplete="off" maxlength="80">
    </form>
    <ul class="search-results" role="listbox" aria-label="Results"></ul>
    <p class="search-empty" hidden>Nothing found.</p>
</dialog>
@endif
