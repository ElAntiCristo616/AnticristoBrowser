sub Init()
    m.video = m.top.findNode("video")
    m.lobby = m.top.findNode("lobby")
    m.statusLabel = m.top.findNode("statusLabel")
    m.lobbyStatus = m.top.findNode("lobbyStatus")
    print "[CuteNovna] Init v1.0.5"
    m.callback = ""
    m.hasContent = false
    m.video.notificationInterval = 1
    m.video.observeField("state", "OnVideoState")
    m.video.observeField("position", "OnVideoPosition")
    m.callbackTask = CreateObject("roSGNode", "CallbackTask")
    m.top.setFocus(true)
end sub

function GetStr(args as Object, key as String) as String
    if args = invalid then return ""
    value = args[key]
    if value = invalid then return ""
    if type(value) = "String" or type(value) = "roString" then return value
    return ""
end function

sub onLaunchArgs()
    HandleArgs(m.top.launchArgs)
end sub

sub onInputArgs()
    HandleArgs(m.top.inputArgs)
end sub

sub HandleArgs(args as Object)
    if args = invalid then
        print "[CuteNovna] HandleArgs: args invalid"
        return
    end if
    keys = ""
    for each k in args
        keys = keys + k + " "
    end for
    print "[CuteNovna] HandleArgs keys: " + keys
    cb = GetStr(args, "callback")
    if cb <> "" then m.callback = cb
    cmd = LCase(GetStr(args, "cmd"))

    if cmd = "deviceconnect"
        SendCallback("deviceInfo", { device: "CuteNovna Player", version: "1.0.5" })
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
        m.video.visible = false
        m.statusLabel.visible = false
        m.lobby.visible = true
        m.top.setFocus(true)
        SendState("stopped")
        return
    else if cmd = "positionset"
        if m.hasContent then m.video.seek = Val(GetStr(args, "position"))
        return
    else if cmd = "positionget"
        SendPosition()
        return
    end if

    url = GetStr(args, "url")
    if url = "" then
        if cmd <> "" then
            m.lobbyStatus.text = "Recibido comando: " + cmd + " (sin video)"
        else
            m.lobbyStatus.text = "Recibido sin video. Datos: " + keys
        end if
        print "[CuteNovna] sin url, cmd=" + cmd
        return
    end if
    title = GetStr(args, "title")
    if title = "" then title = GetStr(args, "tit")
    if title = "" then title = "Video"
    fmt = LCase(GetStr(args, "format"))
    if fmt = "" then fmt = LCase(GetStr(args, "fmt"))
    ' Defensa: la URL manda. Twitch llega como fmt=mp4 con URL .m3u8
    ' y Roku marca error -5 "malformed data" (2026-12-29).
    guessed = GuessFormat(url)
    if guessed = "hls" or guessed = "dash" then fmt = guessed
    if fmt = "" then fmt = guessed
    PlayUrl(url, title, fmt, args)
end sub

sub PlayUrl(url as String, title as String, fmt as String, args as Object)
    content = CreateObject("roSGNode", "ContentNode")
    content.url = url
    content.title = title
    content.streamFormat = RokuFormat(fmt)
    startPos = Val(GetStr(args, "pos"))
    if startPos > 0 then content.playStart = startPos
    headers = []
    ua = GetStr(args, "ua")
    if ua <> "" then headers.Push("User-Agent: " + ua)
    ref = GetStr(args, "ref")
    if ref <> "" then headers.Push("Referer: " + ref)
    ori = GetStr(args, "ori")
    if ori <> "" then headers.Push("Origin: " + ori)
    if headers.Count() > 0 then content.httpHeaders = headers

    print "[CuteNovna] PlayUrl fmt=" + fmt + " len=" + Str(Len(url)) + " url=" + Left(url, 120)
    m.lobbyStatus.text = "Recibido: " + title
    m.lobby.visible = false
    m.statusLabel.text = "Cargando: " + title
    m.statusLabel.visible = true
    m.video.content = content
    m.video.visible = true
    m.video.setFocus(true)
    m.video.control = "play"
    m.hasContent = true
    SendState("buffering")
end sub

function RokuFormat(fmt as String) as String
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
    print "[CuteNovna] video state=" + state
    if state = "playing"
        m.statusLabel.visible = false
        SendState("playing")
        SendPosition()
    else if state = "paused"
        SendState("paused")
        SendPosition()
    else if state = "finished"
        m.video.visible = false
        m.hasContent = false
        m.statusLabel.visible = false
        m.lobby.visible = true
        m.top.setFocus(true)
        SendState("finished")
    else if state = "error"
        m.video.visible = false
        m.hasContent = false
        m.lobby.visible = true
        errText = "Error al reproducir"
        if m.video.errorCode <> invalid then errText = errText + " codigo " + Str(m.video.errorCode)
        if m.video.errorMsg <> invalid and m.video.errorMsg <> "" then errText = errText + ": " + m.video.errorMsg
        print "[CuteNovna] " + errText
        m.lobbyStatus.text = errText
        m.statusLabel.visible = false
        m.top.setFocus(true)
        SendState("error")
    else if state = "buffering"
        SendState("buffering")
    else if state = "stopped"
        SendState("stopped")
    end if
end sub

sub OnVideoPosition()
    SendPosition()
end sub

sub SendState(state as String)
    SendCallback("state", { state: state })
end sub

sub SendPosition()
    if m.callback = "" then return
    posSec = 0.0
    durSec = 0.0
    if m.video.position <> invalid then posSec = m.video.position
    if m.video.duration <> invalid then durSec = m.video.duration
    SendCallback("position", { position: posSec, duration: durSec })
end sub

sub SendCallback(eventName as String, body as Object)
    if m.callback = "" then return
    if m.callbackTask.state = "run" then return
    m.callbackTask.url = m.callback + "/" + eventName
    m.callbackTask.body = FormatJSON(body)
    m.callbackTask.control = "RUN"
end sub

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
