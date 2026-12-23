@param server.Sales.Item i
@param long at
@param String csrf
<form method="post" action="/sales/cart"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="at" value="${at}"><input type="hidden" name="item" value="${i.id()}"><button type="submit" class="register-tile"><span>${i.name()}</span><span class="register-price">${server.Sales.money(i.price())}</span></button></form>
