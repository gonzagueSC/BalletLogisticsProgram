@import server.Web.Frame
@import server.ShowOrder
@import java.util.List
@param Frame frame
@param String name
@param String base
@param List<ShowOrder.Piece> pieces
@param boolean edit
@param String check
@param boolean warn
@template.layout(frame = frame, title = name + ": show order", content = @`
    <div class="pagehead">
        <a class="back" href="${base}" data-back>← Back</a>
        <h1>${name}: the order</h1>
    </div>
    <section class="block">
        <p class="note">Step 2, the order. Pieces, then their order, then the show menu for casting, quick changes and printouts.</p>
        <div class="actions"><a class="button" href="${base}">1 · Pieces</a><a class="button" href="${base}/order">2 · Order</a><a class="button" href="${base}/menu">3 · Show menu</a></div>
    </section>
    <section class="block">
        <h2>Quick-change check</h2>
        <p class="${warn ? "error" : "note"}" role="status">${check}</p>
        @if(warn)<div class="actions"><a class="button primary" href="${base}/menu">See the tight changes</a></div>@endif
    </section>
    <section class="block">
        <h2>Running order</h2>
        @if(pieces.isEmpty())
            <p class="note">No pieces yet. <a href="${base}">Add them first.</a></p>
        @else
            @if(edit)<p class="note">Drag pieces into place (or use the arrows). Pinned pieces stay where they are. The order is saved and checked as soon as you drop a piece.</p>@endif
            <form method="post" action="${base}/order">
                <input type="hidden" name="csrf" value="${frame.csrf()}">
                <ol class="order" data-reorder="${edit ? "on" : null}">
                    @for(var p : pieces)
                        <li class="${p.pinned() ? "pinned" : null}" draggable="${edit && !p.pinned() ? "true" : null}">
                            <input type="hidden" name="order" value="${p.id()}">
                            <span class="order-name">${p.name()}</span>
                            @if(p.intermission())<span class="tag">Intermission</span>@elseif(p.longEnough())<span class="tag">Long enough for a change</span>@endif
                            @if(p.pinned())<span class="tag">Pinned</span>@endif
                            @if(edit)
                                <span class="order-buttons">
                                    <button type="submit" name="move" value="${p.id()}:up" aria-label="Move ${p.name()} up" disabled="${p.pinned() || p.position() == 0}">↑</button>
                                    <button type="submit" name="move" value="${p.id()}:down" aria-label="Move ${p.name()} down" disabled="${p.pinned() || p.position() == pieces.size() - 1}">↓</button>
                                    <button type="submit" name="pin" value="${p.id()}">${p.pinned() ? "Unpin" : "Pin"}</button>
                                </span>
                            @endif
                        </li>
                    @endfor
                </ol>
                @if(edit)<div class="actions"><button type="submit" class="primary">Save order</button><a class="button" href="${base}/menu">Next: the show menu</a></div>@endif
            </form>
        @endif
    </section>
`)
