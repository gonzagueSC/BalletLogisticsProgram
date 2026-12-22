@import server.View
@import server.Web.Frame
@param Frame frame
@param View view
@param String csv = null
@template.layout(frame = frame, title = view.title(), content = @`
    @template.blocks(view = view, csrf = frame.csrf(), csv = csv)
`)
