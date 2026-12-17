package com.elanticristo616.browser

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * v1.2.3 — REPRODUCTOR de la transmisión de galería a Roku.
 *
 * Pantalla completa, texto grande y alto contraste: título, tele,
 * estado, barra arrastrable grande para adelantar a donde Remy
 * quiera (seek exacto positionSet del canal receptor), −10 s,
 * Pausar/Reanudar, +10 s y «Quitar transmisión».
 *
 * Salirse de esta pantalla o de la app NO quita nada: la
 * transmisión sigue (servicio en primer plano + servidor local) y
 * al volver aquí se recupera el estado real de la tele. Solo el
 * botón «Quitar transmisión» la termina.
 */
class GalleryPlayerActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvTv: TextView
    private lateinit var tvState: TextView
    private lateinit var tvTimes: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnPlayPause: Button
    private lateinit var btnQuit: Button
    private var dragging = false
    private var alive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        // Permiso de notificaciones: para los controles de la
        // transmisión fuera de la app (Android 13+).
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7
            )
        }
        lifecycleScope.launch {
            alive = GalleryPlayback.tryReattach(this@GalleryPlayerActivity)
            if (!alive) {
                tvState.text = "Ya no hay transmisión en la tele."
                seek.isEnabled = false
                btnPlayPause.isEnabled = false
                btnQuit.text = "Volver"
            }
            refreshUi()
        }
        // Sondeo suave: pedir posición y pintar el estado real.
        lifecycleScope.launch {
            var tick = 0
            while (isActive) {
                delay(1000)
                tick++
                if (alive && tick % 2 == 0) {
                    try { CastSession.receiver?.positionGet() } catch (e: Exception) { }
                }
                if (!dragging) refreshUi()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Al volver, el estado ya viene actualizado por los reportes
        // del canal; pedir posición fresca por si acaso.
        lifecycleScope.launch {
            if (!alive) {
                alive = GalleryPlayback.tryReattach(this@GalleryPlayerActivity)
            } else {
                try { CastSession.receiver?.positionGet() } catch (e: Exception) { }
            }
            refreshUi()
        }
    }

    private fun refreshUi() {
        val saved = GalleryPlayback.saved(this)
        tvTitle.text = CastSession.receiverTitle ?: saved?.title ?: "Galería"
        val tvName = CastSession.rokuName ?: saved?.tvName ?: "Roku TV"
        tvTv.text = "En $tvName"
        val state = CastSession.receiverState
        if (alive) {
            tvState.text = when (state) {
                "playing" -> "▶ Reproduciendo en la tele"
                "paused" -> "⏸ En pausa en la tele"
                "buffering" -> "Cargando en la tele…"
                "finished" -> "Terminó en la tele."
                "stopped" -> "Se detuvo en la tele."
                else -> "Transmitiendo a la tele…"
            }
            btnPlayPause.text =
                if (state == "paused") "▶  Reanudar" else "⏸  Pausar"
        }
        val pos = CastSession.receiverPosition
        val dur = CastSession.receiverDuration
        if (dur > 0) {
            seek.max = dur.toInt()
            if (!dragging && pos >= 0) seek.progress = pos.toInt()
            tvTimes.text =
                "${CastHelper.fmtTime(if (pos >= 0) pos else 0.0)}  /  ${CastHelper.fmtTime(dur)}"
        } else {
            tvTimes.text = "—  /  —"
        }
    }

    private fun buildUi(): View {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AppStyle.background()
            setPadding(dp(22), dp(28), dp(22), dp(28))
        }

        val header = TextView(this).apply {
            text = "REPRODUCTOR"
            textSize = 15f
            setTextColor(AppStyle.TEAL)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.25f
            gravity = Gravity.CENTER
        }
        root.addView(header)

        tvTitle = TextView(this).apply {
            textSize = 27f
            setTextColor(AppStyle.TEXT)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
        }
        root.addView(tvTitle)

        tvTv = TextView(this).apply {
            textSize = 19f
            setTextColor(AppStyle.MUTED)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        root.addView(tvTv)

        tvState = TextView(this).apply {
            textSize = 21f
            setTextColor(AppStyle.GOLD)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(22) }
        }
        root.addView(tvState)

        // Tarjeta del reproductor
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AppStyle.card(24f, d)
            setPadding(dp(20), dp(24), dp(20), dp(24))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(26) }
        }

        tvTimes = TextView(this).apply {
            textSize = 24f
            setTextColor(AppStyle.TEXT)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        card.addView(tvTimes)

        seek = SeekBar(this).apply {
            max = 100
            // Barra y pulgar grandes: fácil de agarrar y arrastrar.
            setPadding(dp(10), dp(26), dp(10), dp(26))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(84)
            )
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = CastSession.receiverDuration
                    tvTimes.text =
                        "${CastHelper.fmtTime(progress.toDouble())}  /  " +
                            if (dur > 0) CastHelper.fmtTime(dur) else "—"
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {
                dragging = true
            }

            override fun onStopTrackingTouch(bar: SeekBar?) {
                dragging = false
                val target = bar?.progress ?: return
                lifecycleScope.launch {
                    val res = CastHelper.receiverSeekTo(target)
                    Toast.makeText(
                        this@GalleryPlayerActivity, res.message, Toast.LENGTH_SHORT
                    ).show()
                    refreshUi()
                }
            }
        })
        card.addView(seek)

        val hint = TextView(this).apply {
            text = "Arrastra la barra para adelantar a donde quieras"
            textSize = 15f
            setTextColor(AppStyle.MUTED)
            gravity = Gravity.CENTER
        }
        card.addView(hint)

        // −10 s | Pausar/Reanudar | +10 s
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(22) }
        }
        fun controlButton(label: String, weight: Float): Button =
            Button(this).apply {
                text = label
                textSize = 19f
                setTextColor(AppStyle.TEXT)
                typeface = Typeface.DEFAULT_BOLD
                isAllCaps = false
                background = AppStyle.surfaceLight(18f, d)
                layoutParams = LinearLayout.LayoutParams(0, dp(72), weight)
                    .apply { marginStart = dp(5); marginEnd = dp(5) }
            }
        val btnBack = controlButton("−10 s", 1f)
        btnBack.setOnClickListener { seekBy(-10) }
        btnPlayPause = Button(this).apply {
            text = "⏸  Pausar"
            textSize = 21f
            setTextColor(AppStyle.TEXT)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = AppStyle.gradientButton(d)
            layoutParams = LinearLayout.LayoutParams(0, dp(72), 1.5f)
                .apply { marginStart = dp(5); marginEnd = dp(5) }
        }
        btnPlayPause.setOnClickListener {
            lifecycleScope.launch {
                val paused = CastSession.receiverState == "paused"
                val res = CastHelper.receiverCommand(
                    if (paused) "resume" else "pause"
                )
                Toast.makeText(
                    this@GalleryPlayerActivity, res.message, Toast.LENGTH_SHORT
                ).show()
                delay(600)
                try { CastSession.receiver?.positionGet() } catch (e: Exception) { }
                refreshUi()
            }
        }
        val btnFwd = controlButton("+10 s", 1f)
        btnFwd.setOnClickListener { seekBy(10) }
        row.addView(btnBack)
        row.addView(btnPlayPause)
        row.addView(btnFwd)
        card.addView(row)
        root.addView(card)

        val note = TextView(this).apply {
            text = "Puedes salirte de la app: la película sigue en la tele " +
                "y al volver aquí seguirá en su minuto."
            textSize = 16f
            setTextColor(AppStyle.MUTED)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(24) }
        }
        root.addView(note)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(spacer)

        btnQuit = Button(this).apply {
            text = "Quitar transmisión"
            textSize = 21f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xFFB71C1C.toInt())
                cornerRadius = 28f * d
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(68)
            )
        }
        btnQuit.setOnClickListener {
            if (!alive) {
                finish()
                return@setOnClickListener
            }
            btnQuit.isEnabled = false
            lifecycleScope.launch {
                val res = GalleryPlayback.quit(this@GalleryPlayerActivity)
                Toast.makeText(
                    this@GalleryPlayerActivity, res.message, Toast.LENGTH_SHORT
                ).show()
                finish()
            }
        }
        root.addView(btnQuit)
        return root
    }

    private fun seekBy(delta: Int) {
        lifecycleScope.launch {
            val ip = CastSession.rokuIp
            val res = CastHelper.receiverSeek(
                if (ip != null) RokuClient(ip) else null, delta
            )
            Toast.makeText(this@GalleryPlayerActivity, res.message, Toast.LENGTH_SHORT)
                .show()
            delay(600)
            refreshUi()
        }
    }
}
