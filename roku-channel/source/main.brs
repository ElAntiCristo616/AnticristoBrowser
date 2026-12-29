sub Main(args as Dynamic)
    screen = CreateObject("roSGScreen")
    port = CreateObject("roMessagePort")
    screen.SetMessagePort(port)
    scene = screen.CreateScene("MainScene")
    screen.Show()
    print "[CuteNovna] Main args type=" + type(args)
    if args <> invalid then scene.launchArgs = args
    inputObj = CreateObject("roInput")
    inputObj.SetMessagePort(port)
    while true
        msg = wait(0, port)
        msgType = type(msg)
        if msgType = "roSGScreenEvent"
            if msg.IsScreenClosed() then return
        else if msgType = "roInputEvent"
            if msg.IsInput()
                info = msg.GetInfo()
                print "[CuteNovna] roInput recibido"
                if info <> invalid then scene.inputArgs = info
            end if
        end if
    end while
end sub
