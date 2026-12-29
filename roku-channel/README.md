# CuteNovna Player (canal Roku propio)

Canal privado de Remy para que CuteNovna Browser transmita a su
Sharp Roku TV sin depender de ningún canal de terceros
(el anterior bloqueó la transmisión el 2026-12-29).

## Qué hace

- Recibe el video por lanzamiento ECP:
  `POST http://<ip-tele>:8060/launch/dev?url=...&title=...&format=hls|mp4|dash|mp3&callback=http://<telefono>/remote_playback/<sesion>`
- Comandos en vivo por ECP `/input`: `cmd=pause|resume|stop|positionSet|positionGet|deviceConnect`
  (seek exacto con el nodo Video).
- Reporta estado al teléfono con POST JSON a `<callback>/state`,
  `<callback>/position` y `<callback>/deviceInfo`.
- Control remoto: Play pausa/reanuda, Izquierda/Derecha saltan 10 s,
  Fwd/Rew y barra de trick play del nodo Video.
- Acepta headers `ua`, `ref`, `ori` para páginas que los exigen.

## Instalar (sin PC, desde el teléfono)

1. En la tele, con el control: Inicio x3, Arriba x2, Derecha,
   Izquierda, Derecha, Izquierda, Derecha.
2. Activar modo desarrollador, crear contraseña, la tele se reinicia.
3. En el navegador del teléfono entrar a la IP que muestra la tele
   (usuario `rokudev`, la contraseña creada).
4. Subir `CuteNovnaPlayer-Roku.zip` con el botón de instalar.
5. El canal queda como «CuteNovna Player» en la tele; CuteNovna
   Browser v1.2.4 ya le manda los videos directo (id ECP `dev`).

Solo puede haber un canal en modo desarrollador a la vez: si se
instala otro zip, este se reemplaza.
