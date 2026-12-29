' Escena principal: reproductor a pantalla completa.
' Acepta dos entradas equivalentes:
'  1) Lanzamiento ECP: /launch/dev?url=&title=&format=&callback=
'  2) Comandos ECP /input: cmd=deviceConnect|play|pause|resume|
'     stop|positionSet|positionGet con los mismos campos que ya
'     mandaba CuteNovna Browser (url, tit, fmt, media, pos, ua,
'     ref, ori, hdr, callback). Asi el seek exacto y los reportes
'     de posicion siguen funcionando sin ningun canal de terceros.
sub Init()
    m.video = m.top.findNode("video")
    m.titleLabel = m.top.findNode("titleLabel")
    m.statusLabel = m.top.findNode("statusLabel")
    m.spinner = m.top.findNode("spinner")
    m.callback = ""
    m.currentTitle = ""
    m.hasContent = false

    m.video.notificationInterval = 1
    m.video.observeField("state", "OnVideoState")
    m.video.observeField("position", "OnVideoPosition")

    m.callbackTask = CreateObject("roSGNode", "CallbackTask")
    m.callbackTask.control = "RUN"

    m.top.setFocus(true)
end sub

sub onLaunchArgs()
    args = m.top.launchArgs
    if args = invalid then return
    HandleArgs(args, true)
end sub

sub onInputArgs()
    args = m.top.inputArgs
    if args = invalid then return
    HandleArgs(args, false)
end sub

sub HandleArgs(args as Object, isLaunch as Boolean)
    if args.callback <> invalid and args.callback <> ""
        m.callback = args.callback
    end if

    cmd = ""
    if args.cmd <> invalid then cmd = LCase(args.cmd)

    if cmd = "deviceconnect"
        SendCallback("deviceInfo", { device: "CuteNovna Player", version: "1.0.0" })
        return
    else if cmd = "pause"
        if m.hasContent then m.video.control = "pause"
        return
    else if cmd = "resume"
        if m.hasContent then m.video.control = "resume"
        return
    else if cmd = "stop"
        m.video.control = "stop"
        m.hasContent = false
        ShowStatus("Transmision detenida")
        SendState("stopped")
        return
    else if cmd = "positionset"
        pos = 0.0
        if args.position <> invalid then pos = Val(args.position)
        if m.hasContent then m.video.seek = pos
        return
    else if cmd = "positionget"
        SendPosition()
        return
    end if

    ' cmd=play o lanzamiento con url: reproducir
    url = ""
    if args.url <> invalid then url = args.url
    if url = "" then return

    title = "Video"
    if args.title <> invalid and args.title <> "" then title = args.title
    if args.tit <> invalid and args.tit <> "" then title = args.tit

    fmt = ""
    if args.format <> invalid then fmt = LCase(args.format)
    if args.fmt <> invalid and args.fmt <> "" then fmt = LCase(args.fmt)
    if fmt = "" then fmt = GuessFormat(url)

    media = "video"
    if args.media <> invalid and args.media <> "" then media = LCase(args.media)

    startPos = 0.0
    if args.pos <> invalid then startPos = Val(args.pos)

    PlayUrl(url, title, fmt, media, startPos, args)
end sub

sub PlayUrl(url as String, title as String, fmt as String, media as String, startPos as Float, args as Object)
    content = CreateObject("roSGNode", "ContentNode")
    content.url = url
    content.title = title
    content.streamFormat = RokuFormat(fmt, media)
    if startPos > 0 then content.playStart = startPos

    ' Headers que exigen algunas paginas (User-Agent/Referer/Origin)
    headers = []
    if args.ua <> invalid and args.ua <> "" then headers.Push("User-Agent: " + args.ua)
    if args.ref <> invalid and args.ref <> "" then headers.Push("Referer: " + args.ref)
    if args.ori <> invalid and args.ori <> "" then headers.Push("Origin: " + args.ori)
    if headers.Count() > 0 then content.httpHeaders = headers
    content.httpSendClientCertificates = true

    m.currentTitle = title
    m.titleLabel.text = title
    m.titleLabel.visible = true
    ShowStatus("Cargando...")
    m.spinner.visible = true

    m.video.content = content
    m.video.visible = true
    m.video.setFocus(true)
    m.video.control = "play"
    m.hasContent = true
    SendState("buffering")
end sub

function RokuFormat(fmt as String, media as String) as String
    if fmt = "hls" or fmt = "m3u8" then return "hls"
    if fmt = "dash" or fmt = "mpd" then return "dash"
    if fmt = "mp3" then return "mp3"
    if fmt = "m4a" or fmt = "aac" then return "aac"
    if fmt = "mkv" then return "mkv"
    return "mp4"
end function

function GuessFormat(url as String) as String
    lower = LCase(url)
    if Instr(1, lower, ".m3u8") > 0 then return "hls"
    if Instr(1, lower, ".mpd") > 0 then return "dash"
    if Instr(1, lower, ".mp3") > 0 then return "mp3"
    if Instr(1, lower, ".m4a") > 0 then return "aac"
    if Instr(1, lower, ".mkv") > 0 then return "mkv"
    return "mp4"
end function

sub OnVideoState()
    state = m.video.state
    if state = "buffering"
        m.spinner.visible = true
        ShowStatus("Cargando...")
        SendState("buffering")
    else if state = "playing"
        m.spinner.visible = false
        m.titleLabel.visible = false
        ShowStatus("")
        SendState("playing")
        SendPosition()
    else if state = "paused"
        ShowStatus("Pausa - " + m.currentTitle)
        SendState("paused")
        SendPosition()
    else if state = "finished"
        m.spinner.visible = false
        ShowStatus("Termino el video")
        SendState("finished")
    else if state = "error"
        m.spinner.visible = false
        errText = "La tele no pudo reproducir ese video"
        if m.video.errorMsg <> invalid and m.video.errorMsg <> ""
            errText = errText + ": " + m.video.errorMsg
        end if
        ShowStatus(errText)
        body = { state: "error" }
        if m.video.errorCode <> invalid then body.errorcode = Str(m.video.errorCode).Trim()
        SendCallback("state", body)
    else if state = "stopped"
        m.spinner.visible = false
        SendState("stopped")
    end if
end sub

sub OnVideoPosition()
    SendPosition()
end sub

sub ShowStatus(text as String)
    m.statusLabel.text = text
    m.statusLabel.visible = (text <> "")
end sub

sub SendState(state as String)
    SendCallback("state", { state: state })
end sub

sub SendPosition()
    if m.callback = "" then return
    pos = 0.0
    dur = 0.0
    if m.video.position <> invalid then pos = m.video.position
    if m.video.duration <> invalid then dur = m.video.duration
    SendCallback("position", { position: pos, duration: dur })
end sub

sub SendCallback(event as String, body as Object)
    if m.callback = "" then return
    item = { url: m.callback + "/" + event, body: FormatJSON(body) }
    m.callbackTask.queue = [item]
end sub

' Control remoto: Play pausa/reanuda, Left/Right saltan 10 s.
' Fwd/Rew y la barra de trick play los maneja el nodo Video.
function onKeyEvent(key as String, press as Boolean) as Boolean
    if not press then return false
    if not m.hasContent then return false
    if key = "play"
        if m.video.state = "paused"
            m.video.control = "resume"
        else
            m.video.control = "pause"
        end if
        return true
    else if key = "left"
        target = m.video.position - 10
        if target < 0 then target = 0
        m.video.seek = target
        return true
    else if key = "right"
        m.video.seek = m.video.position + 10
        return true
    end if
    return false
end function
