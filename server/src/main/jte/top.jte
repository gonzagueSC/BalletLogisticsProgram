@import server.Web.Frame
@param Frame frame
<header class="top">
    <a class="studio" href="${frame.sections()[0][1]}">${frame.studioName()}</a>
    <nav aria-label="Sections">
        @for(var section : frame.sections())
            <a href="${section[1]}" class="${frame.section().equals(section[1]) ? "current" : ""}">${section[0]}</a>
        @endfor
    </nav>
    <form method="post" action="${frame.signOut()}" class="signout">
        <input type="hidden" name="csrf" value="${frame.csrf()}">
        <button type="submit" class="quiet">Sign out (${frame.who()})</button>
    </form>
</header>
