sub Init()
    m.top.functionName = "PostOnce"
end sub

sub PostOnce()
    url = m.top.url
    if url = invalid or url = "" then return
    transfer = CreateObject("roUrlTransfer")
    transfer.SetUrl(url)
    transfer.AddHeader("Content-Type", "application/json")
    transfer.SetCertificatesFile("common:/certs/ca-bundle.crt")
    transfer.InitClientCertificates()
    transfer.PostFromString(m.top.body)
end sub
