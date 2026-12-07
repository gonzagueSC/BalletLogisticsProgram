@import server.Web.Frame
@import server.Icons
@param Frame frame
!{var open = frame.group();}
<aside class="side" aria-label="Menu">
    <a class="studio" href="${frame.nav().getFirst().href()}">${frame.studioName()}</a>
    <nav aria-label="Sections">
        @for(var g : frame.nav())
            <div class="side-group" data-flyout="${g != open && g.items().size() > 1 ? "" : null}">
                <a class="side-link${g == open ? " open" : ""}" href="${g.href()}" aria-current="${g.items().size() == 1 && g == open ? "page" : null}">$unsafe{Icons.svg(g.icon())}<span>${g.label()}</span></a>
                @if(g == open && g.items().size() > 1)
                    <div class="side-items">
                        @for(var i : g.items())<a href="${i.href()}" aria-current="${i.href().equals(frame.current()) ? "page" : null}">${i.label()}</a>@endfor
                    </div>
                @elseif(g.items().size() > 1)
                    <div class="flyout" role="group" aria-label="${g.label()}">
                        <p class="flyout-title">${g.label()}</p>
                        @for(var i : g.items())<a href="${i.href()}">${i.label()}</a>@endfor
                    </div>
                @endif
            </div>
        @endfor
    </nav>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <p class="who">Signed in as ${frame.who()}</p>
        <button type="submit">Sign out</button>
    </form>
</aside>
<header class="phonebar">
    <a class="studio" href="${frame.nav().getFirst().href()}">${frame.studioName()}</a>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <button type="submit">Sign out</button>
    </form>
</header>
@if(frame.nav().size() > 1)
<nav class="tabbar" aria-label="Sections">
    @for(var g : frame.tabs())
        <a href="${g.href()}" aria-current="${g == open ? "page" : null}">$unsafe{Icons.svg(g.icon())}<span>${g.label()}</span></a>
    @endfor
    @if(frame.more())
        <a href="${frame.menu()}" aria-current="${frame.inMore() ? "page" : null}">$unsafe{Icons.svg("more")}<span>More</span></a>
    @endif
</nav>
@endif
@if(open != null && open.items().size() > 1)
<nav class="subnav" aria-label="${open.label()}">
    @for(var i : open.items())<a href="${i.href()}" aria-current="${i.href().equals(frame.current()) ? "page" : null}">${i.label()}</a>@endfor
</nav>
@endif
