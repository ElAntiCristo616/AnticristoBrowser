package com.elanticristo616.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.elanticristo616.browser.databinding.ActivityPortalBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * CuteNovna Browser v1.1.0 — PANTALLA 2: EL LOBBY.
 *
 * Solo se entra aquí después de vincular una tele (MainActivity):
 * Roku, Chromecast o DLNA. Look de la referencia (Behance "Movie
 * Mobile App"): saludo grande, barra para pegar el link, botón
 * grande «Transmitir», filas de tarjetas y navegación inferior con
 * botón central +. Contenido NUESTRO, sin réplica: nada de
 * onboarding VR, nada de «Sign up», nada de pósters ni datos falsos
 * de películas.
 *
 * - Link: se pega el link del video y «Transmitir» lo manda a la
 *   tele vinculada (video directo, YouTube por DIAL en Roku, o
 *   yt-dlp en la calidad más alta). Si yt-dlp no puede con el
 *   link, se abre en el navegador para elegir el video ahí.
 * - Favoritos: sitios guardados (estrella para agregar/quitar) con
 *   su icono oficial; tocar uno lo transmite.
 * - Historial: links recientes con fecha y hora; tocar uno lo
 *   reabre, ✕ borra esa entrada, «Limpiar» borra todo.
 * - CERO accesos directos fijos (los 5 shortcuts se eliminaron).
 * - Galería (v1.1.8; v1.1.9 por el canal receptor): un video o
 *   una foto de la galería del teléfono se copia al caché, se
 *   sirve por el servidor local y se manda a la tele elegida en
 *   la hoja de destinos por el mismo camino que los videos de
 *   internet (Roku: canal propio CuteNovna Player; Chromecast/DLNA: la URL
 *   local). La v1.1.8 lo mandaba a Roku por el Reproductor
 *   (2213) y se abría vacío sin reproducir nada.
 *   También se recibe al compartir desde la Galería
 *   (ACTION_SEND): el video espera a que haya tele vinculada.
 * - «Cambiar» vuelve a la puerta para vincular otra tele.
 * - «Desconectar» (v1.1.2) suelta la tele vinculada sin salir
 *   del lobby: para lo que suene, cierra la sesión y olvida la
 *   tele; la tarjeta queda en «Sin tele».
 * - Sin temas ni personalización: un solo look fijo.
 *
 * La navegación DuckDuckGo sigue sin tema, como siempre.
 */
class PortalActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPortalBinding

    private enum class Screen { INICIO, FAVORITOS, HISTORIAL }

    private var currentScreen = Screen.INICIO

    /** Selector del sistema para elegir un video o una foto de
     *  la galería (ACTION_OPEN_DOCUMENT: sin permiso de
     *  almacenamiento, la URI se copia al caché). */
    private val galleryPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        prepararLocal(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPortalBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Sin tele vinculada no hay lobby: de vuelta a la puerta.
        val target = CastSession.activeTarget
        if (target == null) {
            // Compatibilidad: una Roku guardada por IP.
            val ip = CastSession.rokuIp
            if (ip == null) {
                startActivity(Intent(this, MainActivity::class.java))
                finish()
                return
            }
            CastSession.activeTarget = RokuCastTarget(ip, CastSession.rokuName ?: "Roku TV")
        }
        updateTvCard()

        // Aviso si se entró aunque la tele no respondió al chequeo
        // de la puerta.
        val warning = CastSession.tvWarning
            ?: intent.getStringExtra("tv_warning")
        if (warning != null) {
            binding.tvTvWarning.text = warning
            binding.tvTvWarning.visibility = View.VISIBLE
        } else {
            binding.tvTvWarning.visibility = View.GONE
        }

        // Pegar link + Transmitir
        binding.btnTransmitir.setOnClickListener { transmitirLink() }
        binding.etLink.setOnEditorActionListener { _, _, _ ->
            transmitirLink(); true
        }

        // Galería (v1.1.8): video o foto del teléfono a la tele.
        binding.btnGaleria.setOnClickListener { abrirGaleria() }

        // v1.2.3: volver al reproductor mientras la película de
        // galería sigue en la tele.
        binding.btnReproductor.setOnClickListener {
            startActivity(Intent(this, GalleryPlayerActivity::class.java))
        }
        updatePlayerButton()

        // Favoritos
        binding.tvAgregarFav.setOnClickListener { agregarFavorito() }
        refreshFavorites()

        // Historial
        binding.tvLimpiarHistorial.setOnClickListener {
            LibraryStore.clearHistory(this)
            refreshHistory()
            Toast.makeText(this, "Historial limpio.", Toast.LENGTH_SHORT).show()
        }
        refreshHistory()

        // Cambiar de tele: suelta la sesión Cast si la hay
        // (v1.1.1) y vuelve a la puerta (IP o buscar teles).
        binding.btnCambiarTv.setOnClickListener {
            UniversalCast.disconnectCastNow()
            CastSession.activeTarget = null
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra("change_tv", true)
            )
            finish()
        }

        // v1.1.2: «Desconectar» en el lobby: para lo que suene,
        // cierra la sesión y olvida la tele vinculada, SIN salir
        // del lobby (a diferencia de «Cambiar», que va a la puerta).
        // Vale para los 3 protocolos: en Roku no hay sesión Cast
        // persistente, pero igual se para lo que suene y se olvida
        // la tele (disconnectAll lo hace todo).
        binding.btnDesconectarTv.setOnClickListener {
            if (CastSession.activeTarget == null) return@setOnClickListener
            lifecycleScope.launch {
                val res = UniversalCast.disconnectAll(this@PortalActivity)
                updateTvCard()
                Toast.makeText(
                    this@PortalActivity, res.message,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnAcercaDe.setOnClickListener {
            val t = CastSession.activeTarget
            val name = t?.name ?: "Sin tele"
            val detail = if (t is RokuCastTarget) t.ip else t?.protocol ?: ""
            AlertDialog.Builder(this)
                .setTitle("Acerca de")
                .setMessage(
                    getString(R.string.about) +
                        "\n\nTV vinculada: $name ($detail)"
                )
                .setPositiveButton("Cerrar", null)
                .show()
        }

        // Barra inferior estilo referencia.
        binding.navInicio.setOnClickListener { showScreen(Screen.INICIO) }
        binding.navNavegador.setOnClickListener {
            abrirNavegador("https://duckduckgo.com")
        }
        binding.navCentral.setOnClickListener {
            showScreen(Screen.INICIO)
            binding.scrollPrincipal.smoothScrollTo(0, 0)
            binding.etLink.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(binding.etLink, InputMethodManager.SHOW_IMPLICIT)
        }
        binding.navFavoritos.setOnClickListener { showScreen(Screen.FAVORITOS) }
        binding.navHistorial.setOnClickListener { showScreen(Screen.HISTORIAL) }
    }

    override fun onResume() {
        super.onResume()
        updateTvCard()
        updatePlayerButton()
        refreshFavorites()
        refreshHistory()
        // Compartido desde la Galería (ACTION_SEND): el video
        // espera aquí hasta que haya tele vinculada.
        GalleryCast.takePendingUri()?.let { prepararLocal(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Al salir del lobby se apaga el servidor local y se olvida
        // el receptor (no hay transmisión activa desde el lobby).
        // v1.1.1: además se cierra la sesión Cast para que el
        // receptor salga del modo Cast; antes la sesión quedaba viva
        // y la tele se quedaba en su pantalla idle.
        // v1.2.3: con película de galería sonando NO se apaga nada
        // al salir: sigue en la tele y solo «Quitar transmisión»
        // la termina.
        if (isFinishing && !CastSession.galleryActive) {
            UniversalCast.disconnectCastNow()
            CastSession.reset()
        }
    }

    /** Tarjeta «TV vinculada: <nombre> • <protocolo/IP>». */
    private fun updateTvCard() {
        val target = CastSession.activeTarget
        if (target == null) {
            // v1.1.1: sin tele (p. ej. tras «Desconectar»), no dejar
            // el nombre viejo de la tele anterior en la tarjeta.
            binding.tvTvNombre.text = "Sin tele"
            binding.tvTvDetalle.text = "Toca «Cambiar» para conectar una tele."
            // v1.1.2: sin tele no hay nada que desconectar.
            binding.btnDesconectarTv.visibility = View.GONE
            return
        }
        // v1.1.2: con tele vinculada se muestra «Desconectar».
        binding.btnDesconectarTv.visibility = View.VISIBLE
        binding.tvTvNombre.text = target.name
        binding.tvTvDetalle.text = when (target) {
            is RokuCastTarget -> "Roku • ${target.ip}"
            is GoogleCastTarget -> "Chromecast • misma red Wi-Fi"
            is DlnaCastTarget -> "DLNA • ${target.device.ip}"
            else -> target.protocol
        }
    }

    // ---------- Pantallas de la barra inferior ----------

    private fun showScreen(screen: Screen) {
        currentScreen = screen
        val linkPill = binding.etLink.parent as View
        val favHeader = binding.tvFavoritos.parent as View
        val histHeader = binding.tvHistorial.parent as View
        when (screen) {
            Screen.INICIO -> {
                binding.tvSaludo.text = "¿Qué quieres ver hoy?"
                binding.tvSubSaludo.text = "Pega un link y mándalo a tu tele"
                binding.cardTv.visibility = View.VISIBLE
                linkPill.visibility = View.VISIBLE
                binding.btnTransmitir.visibility = View.VISIBLE
                binding.btnGaleria.visibility = View.VISIBLE
                favHeader.visibility = View.VISIBLE
                binding.rowFavoritos.parent?.let {
                    (it as View).visibility = View.VISIBLE
                }
                binding.tvFavoritosVacio.visibility =
                    if (LibraryStore.favorites(this).isEmpty()) View.VISIBLE else View.GONE
                histHeader.visibility = View.VISIBLE
                binding.listaHistorial.visibility = View.VISIBLE
                binding.tvHistorialVacio.visibility =
                    if (LibraryStore.history(this).isEmpty()) View.VISIBLE else View.GONE
                binding.btnAcercaDe.visibility = View.VISIBLE
            }
            Screen.FAVORITOS -> {
                binding.tvSaludo.text = "Favoritos"
                binding.tvSubSaludo.text = "Toca uno para transmitirlo"
                binding.cardTv.visibility = View.GONE
                linkPill.visibility = View.GONE
                binding.btnTransmitir.visibility = View.GONE
                binding.btnGaleria.visibility = View.GONE
                favHeader.visibility = View.VISIBLE
                binding.rowFavoritos.parent?.let {
                    (it as View).visibility = View.VISIBLE
                }
                binding.tvFavoritosVacio.visibility =
                    if (LibraryStore.favorites(this).isEmpty()) View.VISIBLE else View.GONE
                histHeader.visibility = View.GONE
                binding.listaHistorial.visibility = View.GONE
                binding.tvHistorialVacio.visibility = View.GONE
                binding.btnAcercaDe.visibility = View.GONE
            }
            Screen.HISTORIAL -> {
                binding.tvSaludo.text = "Historial"
                binding.tvSubSaludo.text = "Toca un link para volver a transmitirlo"
                binding.cardTv.visibility = View.GONE
                linkPill.visibility = View.GONE
                binding.btnTransmitir.visibility = View.GONE
                binding.btnGaleria.visibility = View.GONE
                favHeader.visibility = View.GONE
                binding.rowFavoritos.parent?.let {
                    (it as View).visibility = View.GONE
                }
                binding.tvFavoritosVacio.visibility = View.GONE
                histHeader.visibility = View.VISIBLE
                binding.listaHistorial.visibility = View.VISIBLE
                binding.tvHistorialVacio.visibility =
                    if (LibraryStore.history(this).isEmpty()) View.VISIBLE else View.GONE
                binding.btnAcercaDe.visibility = View.GONE
            }
        }
        binding.scrollPrincipal.smoothScrollTo(0, 0)
        updateNavColors()
    }

    private fun updateNavColors() {
        val active = AppStyle.TEXT
        val inactive = AppStyle.MUTED
        binding.tvNavInicio.setTextColor(
            if (currentScreen == Screen.INICIO) active else inactive
        )
        binding.tvNavFavoritos.setTextColor(
            if (currentScreen == Screen.FAVORITOS) active else inactive
        )
        binding.tvNavHistorial.setTextColor(
            if (currentScreen == Screen.HISTORIAL) active else inactive
        )
    }

    // ---------- Transmitir un link ----------

    /** Transmite el link del campo grande. */
    private fun transmitirLink() {
        val link = binding.etLink.text.toString().trim()
        if (link.isBlank()) {
            Toast.makeText(this, "Pega un link primero.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            Toast.makeText(
                this,
                "Ese link no se ve bien, tiene que empezar por https://",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val target = UniversalCast.activeTarget()
        if (target == null) {
            Toast.makeText(this, "Primero conecta una tele.", Toast.LENGTH_LONG).show()
            return
        }
        // Video o audio directo: va directo a la tele.
        val lower = link.lowercase().substringBefore('?').substringBefore('#')
        if (lower.endsWith(".mp4") || lower.endsWith(".mp3") ||
            lower.endsWith(".m3u8") || lower.endsWith(".mpd")
        ) {
            transmitirDirecto(link)
            return
        }
        // YouTube en Roku: DIAL abre la app de YouTube en la tele.
        val ytId = RokuClient.extractYouTubeId(link)
        if (ytId != null && target is RokuCastTarget) {
            binding.btnTransmitir.isEnabled = false
            lifecycleScope.launch {
                val code = try {
                    RokuClient(target.ip).launchYouTube(ytId)
                } catch (e: Exception) {
                    -1
                }
                binding.btnTransmitir.isEnabled = true
                if (code in 200..299) {
                    LibraryStore.addHistory(this@PortalActivity, link)
                    refreshHistory()
                    Toast.makeText(
                        this@PortalActivity,
                        "Abriendo YouTube en la tele…",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    transmitirConYtDlp(link)
                }
            }
            return
        }
        transmitirConYtDlp(link)
    }

    /** Video directo a la tele vinculada (cualquier protocolo). */
    private fun transmitirDirecto(link: String) {
        val fmt = when {
            link.lowercase().contains(".m3u8") -> "hls"
            link.lowercase().contains(".mpd") -> "dash"
            link.lowercase().contains(".mp3") -> "mp3"
            else -> "mp4"
        }
        binding.btnTransmitir.isEnabled = false
        lifecycleScope.launch {
            // v1.2.0: si la URL delata un códec que la Roku no
            // reproduce (.webm, .avi), avisar antes de mandar.
            // .mp4/.mkv/.mov/.m3u8 no se pueden saber por la URL:
            // se mandan como antes, sin avisar.
            if (UniversalCast.activeTarget() is RokuCastTarget) {
                val info = VideoCodec.fromUrl(link)
                if (info != null && !info.compatible) {
                    if (!preguntarCodec(info)) {
                        binding.btnTransmitir.isEnabled = true
                        return@launch
                    }
                }
            }
            val res = UniversalCast.castVideo(
                this@PortalActivity, link, "Video", fmt
            )
            binding.btnTransmitir.isEnabled = true
            Toast.makeText(this@PortalActivity, res.message, Toast.LENGTH_LONG).show()
            if (res.ok) {
                LibraryStore.addHistory(this@PortalActivity, link)
                refreshHistory()
            }
        }
    }

    /** v1.2.0 — Diálogo de códec incompatible con la tele:
     *  «Este video es HEVC, tu tele no lo reproduce…» con
     *  «Mandar de todos modos» y «Cancelar». true = mandar igual. */
    private suspend fun preguntarCodec(info: VideoCodec.CodecInfo): Boolean =
        suspendCancellableCoroutine { cont ->
            AlertDialog.Builder(this@PortalActivity)
                .setTitle("Video no compatible con la tele")
                .setMessage(VideoCodec.warningText(info))
                .setPositiveButton("Mandar de todos modos") { _, _ ->
                    if (cont.isActive) cont.resumeWith(Result.success(true))
                }
                .setNegativeButton("Cancelar") { _, _ ->
                    if (cont.isActive) cont.resumeWith(Result.success(false))
                }
                .setOnCancelListener {
                    if (cont.isActive) cont.resumeWith(Result.success(false))
                }
                .show()
        }

    /** Saca el video del link con yt-dlp y lo manda a la tele.
     *  En Roku pasa por CastHelper.castLink (canal propio); en
     *  Chromecast/DLNA, por la URL directa de yt-dlp. Si yt-dlp no
     *  puede con el link, se abre en el navegador para elegir el
     *  video ahí. */
    private fun transmitirConYtDlp(link: String) {
        val target = UniversalCast.activeTarget() ?: return
        binding.btnTransmitir.isEnabled = false
        Toast.makeText(this, "Extrayendo video…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                if (target is RokuCastTarget) {
                    val res = CastHelper.castLink(
                        this@PortalActivity, RokuClient(target.ip), link,
                        onProgress = { },
                        // v1.2.0: si yt-dlp dice que el video es
                        // HEVC/VP9/AV1/Opus, avisar antes de mandar.
                        onIncompatible = { info -> preguntarCodec(info) }
                    )
                    binding.btnTransmitir.isEnabled = true
                    Toast.makeText(this@PortalActivity, res.message, Toast.LENGTH_LONG).show()
                    if (res.ok) {
                        LibraryStore.addHistory(this@PortalActivity, link)
                        refreshHistory()
                    } else {
                        abrirNavegador(link)
                    }
                    return@launch
                }
                val qualities = YtDlpExtractor.listQualities(this@PortalActivity, link)
                val options = if (target is DlnaCastTarget) {
                    // DLNA solo reproduce MP4 directo.
                    qualities.options.filter { it.fmt == "mp4" }
                        .ifEmpty { qualities.options }
                } else {
                    qualities.options
                }
                val opt = YtDlpExtractor.pickOption(options, null)
                    ?: throw YtDlpExtractor.YtDlpException(
                        "Ese enlace no trae un video que la tele pueda reproducir."
                    )
                val res = UniversalCast.castVideo(
                    this@PortalActivity, opt.url, qualities.title, opt.fmt
                )
                binding.btnTransmitir.isEnabled = true
                Toast.makeText(this@PortalActivity, res.message, Toast.LENGTH_LONG).show()
                if (res.ok) {
                    LibraryStore.addHistory(this@PortalActivity, link)
                    refreshHistory()
                }
            } catch (e: YtDlpExtractor.YtDlpException) {
                binding.btnTransmitir.isEnabled = true
                Toast.makeText(this@PortalActivity, e.message, Toast.LENGTH_LONG).show()
                abrirNavegador(link)
            } catch (e: Exception) {
                binding.btnTransmitir.isEnabled = true
                Toast.makeText(
                    this@PortalActivity,
                    "No pude sacar el video de ese enlace. Abriendo en el navegador…",
                    Toast.LENGTH_LONG
                ).show()
                abrirNavegador(link)
            }
        }
    }

    // ---------- Galería (v1.1.8) ----------

    /** Abre el selector del sistema para elegir un video o una
     *  foto de la galería. Sin permiso de almacenamiento: la URI
     *  elegida se copia al caché en prepararLocal. */
    private fun abrirGaleria() {
        if (UniversalCast.activeTarget() == null) {
            Toast.makeText(this, "Primero conecta una tele.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "image/*"))
        }
        galleryPicker.launch(intent)
    }

    /** Copia el archivo elegido al caché y sigue a elegir la
     *  tele de destino. También lo usa el video compartido
     *  desde la Galería (ACTION_SEND). */
    private fun prepararLocal(uri: Uri) {
        binding.btnGaleria.isEnabled = false
        binding.tvCodecInfo.visibility = View.GONE
        Toast.makeText(this, "Copiando…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val media = GalleryCast.copyToCache(this@PortalActivity, uri)
            if (media == null) {
                binding.btnGaleria.isEnabled = true
                Toast.makeText(
                    this@PortalActivity,
                    "No pude leer ese archivo de la galería.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            elegirDestinoLocal(media)
        }
    }

    /** Hoja de destinos (la misma de «Buscar teles»): la tele
     *  elegida recibe el archivo local. */
    private fun elegirDestinoLocal(media: GalleryCast.LocalMedia) {
        lifecycleScope.launch {
            val targets = try {
                DeviceDiscovery.discoverAll(this@PortalActivity)
            } catch (e: Exception) {
                emptyList()
            }
            binding.btnGaleria.isEnabled = true
            if (targets.isEmpty()) {
                Toast.makeText(
                    this@PortalActivity,
                    "No encontré teles en este Wi-Fi. Revisa que la tele " +
                        "esté prendida y en la misma red que el teléfono.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            DestinationPicker.show(
                this@PortalActivity, targets,
                onPick = { target -> transmitirLocal(target, media) },
                onSearch = { elegirDestinoLocal(media) }
            )
        }
    }

    /** Vincula la tele elegida (como en la puerta) y le manda
     *  el archivo local por la URL del servidor. */
    private fun transmitirLocal(target: CastTarget, media: GalleryCast.LocalMedia) {
        lifecycleScope.launch {
            UniversalCast.releasePreviousCast(target)
            CastSession.activeTarget = target
            TargetStore.save(this@PortalActivity, target)
            if (target is RokuCastTarget) {
                CastSession.rokuIp = target.ip
                CastSession.rokuName = target.name
                CastSession.tvWarning = null
                getSharedPreferences("roku", Context.MODE_PRIVATE).edit()
                    .putString("last_ip", target.ip)
                    .putString("last_name", target.name)
                    .apply()
            }
            updateTvCard()
            // v1.2.0: antes de mandar, detectar el códec real del
            // archivo (H.264/AAC o HEVC/VP9/Opus…). Solo en Roku y
            // solo video: las fotos y el audio no tienen códec de
            // video, y en Chromecast/DLNA los códecs que valen son
            // otros. Si es compatible, se manda directo sin pasos
            // extra; si no, se avisa y Remy decide.
            if (target is RokuCastTarget && !media.isPhoto &&
                media.mime.startsWith("video/")
            ) {
                val info = withContext(Dispatchers.IO) {
                    val detected = VideoCodec.detectFile(media.file)
                    // v1.2.1: posición del índice moov (inicio/final)
                    // para el diagnóstico: un moov al final exige que
                    // el servidor sirva bien los rangos de sufijo.
                    detected?.copy(
                        moovPosition = VideoCodec.moovPosition(media.file)
                    )
                }
                if (info != null) {
                    binding.tvCodecInfo.text = info.describe()
                    binding.tvCodecInfo.visibility = View.VISIBLE
                }
                if (info != null && !info.compatible) {
                    if (!preguntarCodec(info)) return@launch
                }
            }
            val res = GalleryCast.castLocal(this@PortalActivity, target, media)
            Toast.makeText(this@PortalActivity, res.message, Toast.LENGTH_LONG).show()
            // v1.2.3: video/audio de galería a Roku abre su
            // reproductor (barra para adelantar, pausa, quitar).
            // Las fotos no llevan reproductor.
            if (res.ok && target is RokuCastTarget && !media.isPhoto) {
                GalleryPlayback.markActive(this@PortalActivity, target, media)
                updatePlayerButton()
                startActivity(
                    Intent(this@PortalActivity, GalleryPlayerActivity::class.java)
                )
            }
        }
    }

    /** Muestra «Reproductor de la película» si hay transmisión de
     *  galería activa o guardada para reengancharse. */
    private fun updatePlayerButton() {
        val show = CastSession.galleryActive || GalleryPlayback.hasSaved(this)
        binding.btnReproductor.visibility = if (show) View.VISIBLE else View.GONE
    }

    // ---------- Favoritos ----------

    /** Agrega el link del campo como favorito (nombre = el sitio). */
    private fun agregarFavorito() {
        val link = binding.etLink.text.toString().trim()
        if (link.isBlank() ||
            (!link.startsWith("http://") && !link.startsWith("https://"))
        ) {
            Toast.makeText(
                this,
                "Pega primero el link en el campo de arriba.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        LibraryStore.addFavorite(this, "", link)
        refreshFavorites()
        Toast.makeText(this, "Agregado a favoritos.", Toast.LENGTH_SHORT).show()
    }

    /** Tarjetas horizontales de favoritos: icono oficial + nombre.
     *  Tocar transmite; mantener presionado quita el favorito. */
    private fun refreshFavorites() {
        val favs = LibraryStore.favorites(this)
        binding.rowFavoritos.removeAllViews()
        binding.tvFavoritosVacio.visibility =
            if (favs.isEmpty()) View.VISIBLE else View.GONE
        for (fav in favs) {
            val density = resources.displayMetrics.density
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(AppStyle.SURFACE)
                    cornerRadius = 16f * density
                }
                setPadding(dp(14), dp(14), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    dp(104), LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            }
            val icon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(LibraryStore.brandIconRes(fav.brand))
            }
            val label = TextView(this).apply {
                text = fav.name
                setTextColor(AppStyle.TEXT)
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            card.addView(icon)
            card.addView(label)
            card.setOnClickListener {
                binding.etLink.setText(fav.url)
                transmitirLink()
            }
            card.setOnLongClickListener {
                LibraryStore.removeFavorite(this, fav.url)
                refreshFavorites()
                Toast.makeText(this, "Quitado de favoritos.", Toast.LENGTH_SHORT).show()
                true
            }
            binding.rowFavoritos.addView(card)
        }
    }

    // ---------- Historial ----------

    /** Filas de historial: link + fecha y hora. Tocar reabre el
     *  link; ✕ borra esa entrada. */
    private fun refreshHistory() {
        val history = LibraryStore.history(this)
        binding.listaHistorial.removeAllViews()
        binding.tvHistorialVacio.visibility =
            if (history.isEmpty()) View.VISIBLE else View.GONE
        for (entry in history) {
            val density = resources.displayMetrics.density
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(AppStyle.SURFACE)
                    cornerRadius = 12f * density
                }
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val textos = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            val tvLink = TextView(this).apply {
                text = entry.url
                setTextColor(AppStyle.TEXT)
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val tvFecha = TextView(this).apply {
                text = LibraryStore.formatTime(entry.timeMs)
                setTextColor(AppStyle.MUTED)
                textSize = 11f
            }
            textos.addView(tvLink)
            textos.addView(tvFecha)
            val btnBorrar = TextView(this).apply {
                text = "✕"
                setTextColor(AppStyle.MUTED)
                textSize = 18f
                setPadding(dp(10), dp(4), dp(4), dp(4))
            }
            btnBorrar.setOnClickListener {
                LibraryStore.removeHistory(this, entry.url)
                refreshHistory()
            }
            row.addView(textos)
            row.addView(btnBorrar)
            row.setOnClickListener {
                binding.etLink.setText(entry.url)
                transmitirLink()
            }
            binding.listaHistorial.addView(row)
        }
    }

    // ---------- Navegador ----------

    private fun abrirNavegador(url: String) {
        startActivity(
            Intent(this, BrowserActivity::class.java).putExtra("url", url)
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
