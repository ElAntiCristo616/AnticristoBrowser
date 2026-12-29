' Manda reportes de estado (state/position/deviceInfo) al telefono
' con POST JSON, fuera del hilo de la escena para no congelar la UI.
sub Init()
    m.top.functionName = "RunCallbackLoop"
end sub

sub RunCallbackLoop()
    port = CreateObject("roMessagePort")
    m.top.observeField("queue", port)
    while true
        msg = wait(0, port)
        if type(msg) = "roSGNodeEvent" and msg.GetField() = "queue"
            items = msg.GetData()
            if items <> invalid
                for each item in items
                    PostJson(item.url, item.body)
                end for
            end if
        end if
    end while
end sub

sub PostJson(url as String, body as String)
    if url = invalid or url = "" then return
    transfer = CreateObject("roUrlTransfer")
    transfer.SetUrl(url)
    transfer.AddHeader("Content-Type", "application/json")
    transfer.SetCertificatesFile("common:/certs/ca-bundle.crt")
    transfer.InitClientCertificates()
    ' PostFromString devuelve el codigo HTTP; si el telefono no
    ' responde no pasa nada, el siguiente reporte lo reintenta.
    transfer.PostFromString(body)
end sub
