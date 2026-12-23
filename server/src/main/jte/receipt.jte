@import server.Sales
@param String studio
@param Sales.Sale sale
@param java.util.List<Sales.Line> lines
@param String subtotal
@param String tax
@param String total
@param String back
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Receipt #${sale.id()} · ${studio}</title>
    <link rel="stylesheet" href="/static/app.css">
    <link rel="icon" href="/static/icons/favicon.svg" type="image/svg+xml"><link rel="icon" href="/static/icons/favicon.ico" sizes="48x48"><link rel="apple-touch-icon" href="/static/icons/apple-touch-icon.png">
    <script src="/static/app.js" defer></script>
</head>
<body class="receipt">
<main>
    <h1>${studio}</h1>
    <p>Sale #${sale.id()}<br>${sale.when()}</p>
    <table>
        @for(var l : lines)<tr><td>${l.qty()} × ${l.name()}</td><td class="num">${l.money()}</td></tr>@endfor
    </table>
    <dl>
        @if(tax != null)<dt>Subtotal</dt><dd>${subtotal}</dd><dt>Sales tax</dt><dd>${tax}</dd>@endif
        <dt>Total</dt><dd><strong>${total}</strong></dd>
        <dt>Paid by</dt><dd>${sale.paidHow()}</dd>
    </dl>
    @if(sale.status().equals("refunded"))<p><strong>Refunded</strong></p>@endif
    <p>Thank you</p>
    <p class="receipt-buttons"><button type="button" data-print>Print</button> <a href="${back}">Back to the register</a></p>
</main>
</body>
</html>
