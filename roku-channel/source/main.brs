' CuteNovna Player - canal privado propio de Remy.
' Recibe el video por parametros de lanzamiento ECP
' (POST :8060/launch/dev?url=...&title=...&format=hls|mp4|dash|mp3
'  &callback=http://<telefono>/remote_playback/<sesion>)
' y comandos en vivo por ECP /input (cmd=play|pause|resume|stop|
' positionSet|positionGet|deviceConnect), igual que el protocolo que
' CuteNovna Browser ya hablaba, pero sin depender de ningun tercero.
sub Main(args as Dynamic)
    screen = CreateObject("roSGScreen")
    port = CreateObject("roMessagePort")
    screen.SetMessagePort(port)

    scene = screen.CreateScene("MainScene")
    screen.Show()

    ' Parametros de lanzamiento -> escena
    if args <> invalid and type(args) = "roAssociativeArray" then
        scene.launchArgs = args
    end if

    ' Comandos ECP /input en vivo -> escena
    input = CreateObject("roInput")
    input.SetMessagePort(port)

    while true
        msg = wait(0, port)
        msgType = type(msg)
        if msgType = "roSGScreenEvent"
            if msg.IsScreenClosed() then return
        else if msgType = "roInputEvent"
            if msg.IsInput()
                info = msg.GetInfo()
                if info <> invalid then scene.inputArgs = info
            end if
        end if
    end while
end sub
