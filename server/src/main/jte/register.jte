@import server.Web.Frame
@import server.Sales
@param Frame frame
@param Sales.Register r
@template.layout(frame = frame, title = "Register", content = @`
    <div class="pagehead">
        <h1>Register</h1>
        <form method="get" action="/sales" class="filters register-place">
            <label>Selling from
                <select name="at">@for(var p : r.places())<option value="${p.id()}" selected="${p.id() == r.at()}">${p.name()}</option>@endfor</select>
            </label>
            <button type="submit">Switch</button>
        </form>
    </div>
    @if(r.message() != null)<p class="error" role="alert">${r.message()}</p>@endif
    @if(r.done() != null)
        <section class="block register-done" role="status">
            @if(r.done().status().equals("paid"))
                <h2>Sale #${r.done().id()} done: ${Sales.money(r.done().total())}</h2>
                <p class="note">${r.done().who()}, ${r.done().paidHow()}.@if(r.done().email() != null || r.done().student() != null) The receipt is emailed when there's an address.@endif</p>
                <div class="actions"><a class="button" href="/sales/${r.done().id()}/receipt">Print receipt</a></div>
            @elseif(r.done().status().equals("pending"))
                <h2>Sale #${r.done().id()}: waiting for Stripe</h2>
                <p class="note">It shows as paid as soon as Stripe confirms the card. Reload in a moment.</p>
            @else
                <h2>Sale #${r.done().id()} wasn't paid</h2>
            @endif
        </section>
    @elseif(r.waiting() != null)
        <section class="block" role="status">
            <h2>Sale #${r.waiting().id()} is waiting for payment at Stripe</h2>
            <p class="note">If the card wasn't taken, bring the cart back and choose another way to pay.</p>
            <form method="post" action="/sales/${r.waiting().id()}/stop-waiting" class="actions"><input type="hidden" name="csrf" value="${frame.csrf()}"><button type="submit">Bring the cart back</button></form>
        </section>
    @endif
    <div class="register">
        <div class="register-pick">
            <section class="block">
                <form method="post" action="/sales/cart" class="register-scan">
                    <input type="hidden" name="csrf" value="${frame.csrf()}">
                    <input type="hidden" name="at" value="${r.at()}">
                    <label>Scan or search <input name="code" maxlength="80" autocomplete="off" autofocus></label>
                    <button type="submit">Add</button>
                </form>
                @if(!r.choices().isEmpty())
                    <h2>Which one?</h2>
                    <div class="register-tiles">
                        @for(var i : r.choices())@template.tile(i = i, at = r.at(), csrf = frame.csrf())@endfor
                    </div>
                @endif
            </section>
            <section class="block">
                <h2>Quick add</h2>
                @if(r.tiles().isEmpty())
                    <p class="note">No items on sale yet. <a href="/sales/items">Add items</a></p>
                @else
                    <div class="register-tiles">
                        @for(var i : r.tiles())@template.tile(i = i, at = r.at(), csrf = frame.csrf())@endfor
                    </div>
                @endif
            </section>
            @if(!r.low().isEmpty())
                <section class="block">
                    <h2>Low on stock</h2>
                    <ul class="register-low">@for(var l : r.low())<li>${l}</li>@endfor</ul>
                </section>
            @endif
            <p class="register-links"><a href="/sales/history">Sales</a> · <a href="/sales/items">Items</a> · <a href="/sales/stock">Stock</a> · <a href="/sales/report">Report</a></p>
        </div>
        <section class="block register-cart" aria-label="Cart">
            <h2>Cart</h2>
            @if(r.lines().isEmpty())
                <p class="note">Empty. Scan an item or tap one.</p>
            @else
                <table>
                    <thead><tr><th scope="col">Item</th><th scope="col">Qty</th><th scope="col" class="num">Total</th><th scope="col"><span class="sr">Remove</span></th></tr></thead>
                    <tbody>
                    @for(var l : r.lines())
                        <tr>
                            <td>${l.name()}@if(l.shortNote() != null)<br><span class="register-short">${l.shortNote()}</span>@endif</td>
                            <td class="register-qty">
                                <form method="post" action="/sales/cart/${l.id()}/less"><input type="hidden" name="csrf" value="${frame.csrf()}"><button type="submit" aria-label="One less ${l.name()}" disabled="${l.qty() == 1}">−</button></form>
                                <span>${l.qty()}</span>
                                <form method="post" action="/sales/cart/${l.id()}/more"><input type="hidden" name="csrf" value="${frame.csrf()}"><button type="submit" aria-label="One more ${l.name()}">+</button></form>
                            </td>
                            <td class="num">${l.money()}</td>
                            <td><form method="post" action="/sales/cart/${l.id()}/remove"><input type="hidden" name="csrf" value="${frame.csrf()}"><button type="submit" class="quiet" aria-label="Remove ${l.name()}">×</button></form></td>
                        </tr>
                    @endfor
                    </tbody>
                </table>
                <dl class="register-sums">
                    @if(r.taxed())<dt>Subtotal</dt><dd>${r.subtotal()}</dd><dt>Sales tax</dt><dd>${r.tax()}</dd>@endif
                    <dt>Total</dt><dd class="register-total">${r.total()}</dd>
                </dl>
                <form method="post" action="/sales/checkout" class="filters register-pay">
                    <input type="hidden" name="csrf" value="${frame.csrf()}">
                    <label>Buyer <select name="buyer">@for(var b : r.buyers())<option value="${b[0]}">${b[1]}</option>@endfor</select></label>
                    <label>Walk-in's name (optional) <input name="name" maxlength="80" autocomplete="off"></label>
                    <label>Receipt email (optional) <input name="email" type="email" maxlength="200" autocomplete="off"></label>
                    <label>Paid by <select name="method">@for(var m : r.methods())<option value="${m[0]}">${m[1]}</option>@endfor</select></label>
                    <button type="submit" class="primary">Complete sale · ${r.total()}</button>
                </form>
                <p class="note">A family's receipt goes to their parent's email unless another address is typed.</p>
            @endif
        </section>
    </div>
`)
