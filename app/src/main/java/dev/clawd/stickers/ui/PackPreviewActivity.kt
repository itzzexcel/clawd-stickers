package dev.clawd.stickers.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.clawd.stickers.export.TelegramExporter
import dev.clawd.stickers.export.WhatsAppExporter
import dev.clawd.stickers.model.StickerEntry
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.processor.PackBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Full-pack animated preview screen with a 4-column live WebP grid, tap-to-zoom lightbox dialog,
 * and sticky WhatsApp / Telegram (.tgs) export bar.
 */
class PackPreviewActivity : Activity() {

    companion object {
        const val EXTRA_PACK_ID = "extra_pack_id"
        private const val REQ_ADD_WHATSAPP = 201
        private const val GRID_COLUMNS = 4
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val runningDrawables = ArrayList<Any>()
    private lateinit var theme: ShadcnTheme
    private lateinit var packBuilder: PackBuilder
    private lateinit var pack: StickerPack

    private lateinit var statusBadge: TextView
    private lateinit var bottomBarActions: LinearLayout
    private lateinit var exportStatusText: TextView
    private var isExportingTelegram = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        theme = ShadcnTheme(this)
        packBuilder = PackBuilder(filesDir)

        val packId = intent.getStringExtra(EXTRA_PACK_ID)
        val found = packBuilder.loadIndex()?.packs?.firstOrNull { it.identifier == packId }
        if (found == null) {
            Toast.makeText(this, "Sticker pack not found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        pack = found

        buildUi()
        theme.applySystemBars(this)
        refreshExportState()
    }

    override fun onResume() {
        super.onResume()
        if (::pack.isInitialized) refreshExportState()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAllAnimations()
        scope.cancel()
    }

    private fun stopAllAnimations() {
        if (Build.VERSION.SDK_INT >= 28) {
            for (d in runningDrawables) {
                if (d is AnimatedImageDrawable) d.stop()
            }
        }
        runningDrawables.clear()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bgColor)
        }
        theme.applyEdgeToEdgePadding(root, padHDp = 16, padTopDp = 12, padBottomDp = 14)

        // Header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, theme.dp(12))
        }
        val backBtn = theme.makeButton("←", primary = false, heightDp = 38, textSizeSp = 16f).apply {
            setPadding(theme.dp(12), 0, theme.dp(12), 0)
            setOnClickListener { finish() }
        }
        header.addView(backBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(38)
        ).apply { rightMargin = theme.dp(12) })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@PackPreviewActivity).apply {
                text = pack.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(theme.fgColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(this@PackPreviewActivity).apply {
                text = "${pack.stickers.size} animated stickers · ${pack.publisher}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(theme.mutedFg)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = theme.dp(8)
        })

        statusBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(theme.dp(10), theme.dp(4), theme.dp(10), theme.dp(4))
        }
        header.addView(statusBadge)
        root.addView(header)

        // Subtle divider
        root.addView(View(this).apply { setBackgroundColor(theme.borderColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))

        // Hint line
        root.addView(TextView(this).apply {
            text = "Tap any sticker to inspect it at full size."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(theme.mutedFg)
            setPadding(0, theme.dp(10), 0, theme.dp(8))
        })

        // 4-column animated sticker grid
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, theme.dp(12))
        }

        val packDir = File(packBuilder.packsDir, pack.identifier)
        val rows = pack.stickers.chunked(GRID_COLUMNS)
        for (rowItems in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (colIdx in 0 until GRID_COLUMNS) {
                val cellLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx < GRID_COLUMNS - 1) rightMargin = theme.dp(8)
                }
                if (colIdx < rowItems.size) {
                    val sticker = rowItems[colIdx]
                    val file = File(packDir, sticker.imageFile)
                    row.addView(buildStickerCell(sticker, file), cellLp)
                } else {
                    row.addView(View(this), cellLp)
                }
            }
            grid.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = theme.dp(8) })
        }

        scroll.addView(grid)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Sticky bottom export bar
        root.addView(View(this).apply { setBackgroundColor(theme.borderColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, theme.dp(10), 0, 0)
        }
        exportStatusText = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(theme.mutedFg)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, theme.dp(8))
        }
        bottomBar.addView(exportStatusText)

        bottomBarActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottomBar.addView(bottomBarActions)
        root.addView(bottomBar)

        setContentView(root)
        root.requestApplyInsets()
    }

    private fun buildStickerCell(sticker: StickerEntry, file: File): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = theme.buttonDrawable(theme.mutedBg, theme.borderColor, 10, 1)
            setPadding(theme.dp(6), theme.dp(8), theme.dp(6), theme.dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener { showLightbox(sticker, file) }
        }

        val imgFrame = FrameLayout(this)
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        imgFrame.addView(iv, FrameLayout.LayoutParams(theme.dp(62), theme.dp(62), Gravity.CENTER))
        cell.addView(imgFrame, LinearLayout.LayoutParams(theme.dp(62), theme.dp(62)))

        cell.addView(TextView(this).apply {
            text = sticker.accessibilityText.ifBlank { sticker.imageFile }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(theme.mutedFg)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(0, theme.dp(4), 0, 0)
        })

        // Decode animated WebP off the main thread
        scope.launch {
            val drawable = withContext(Dispatchers.IO) {
                ShadcnTheme.loadAnimatedDrawable(this@PackPreviewActivity, file)
            }
            if (!isDestroyed && drawable != null) {
                iv.setImageDrawable(drawable)
                if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                    runningDrawables.add(drawable)
                }
            }
        }
        return cell
    }

    private fun showLightbox(sticker: StickerEntry, file: File) {
        theme.showStickerLightbox(this, scope, sticker, file)
    }

    private fun refreshExportState() {
        val waAdded = WhatsAppExporter.isWhitelisted(this, pack.identifier)
        if (waAdded) {
            statusBadge.text = "✓ WhatsApp"
            statusBadge.setTextColor(theme.okFg)
            statusBadge.background = theme.roundedBox(theme.okBg, theme.okBorder, 999, 1)
        } else {
            statusBadge.text = "${pack.stickers.size} stickers"
            statusBadge.setTextColor(theme.mutedFg)
            statusBadge.background = theme.roundedBox(theme.mutedBg, theme.borderColor, 999, 1)
        }

        bottomBarActions.removeAllViews()
        if (waAdded) {
            val pill = TextView(this).apply {
                text = "✓  In WhatsApp"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.okFg)
                background = theme.roundedBox(theme.okBg, theme.okBorder, 8, 1)
            }
            bottomBarActions.addView(pill, LinearLayout.LayoutParams(0, theme.dp(42), 1f))
        } else {
            val waBtn = theme.makeButton("Add to WhatsApp", primary = true, heightDp = 42, textSizeSp = 13.5f).apply {
                setOnClickListener { launchWhatsApp() }
            }
            bottomBarActions.addView(waBtn, LinearLayout.LayoutParams(0, theme.dp(42), 1f))
        }

        val tgBtn = theme.makeButton("Telegram (.tgs)", primary = false, heightDp = 42, textSizeSp = 13.5f).apply {
            isEnabled = !isExportingTelegram
            setOnClickListener { launchTelegram() }
        }
        bottomBarActions.addView(tgBtn, LinearLayout.LayoutParams(0, theme.dp(42), 1f).apply {
            leftMargin = theme.dp(8)
        })
    }

    private fun launchWhatsApp() {
        if (!WhatsAppExporter.isInstalled(this)) {
            Toast.makeText(this, "WhatsApp is not installed", Toast.LENGTH_LONG).show()
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(WhatsAppExporter.createAddPackIntent(this, pack), REQ_ADD_WHATSAPP)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Could not open WhatsApp sticker importer", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchTelegram() {
        if (isExportingTelegram) return
        if (pack.stickers.size <= TelegramExporter.SAFE_NATIVE_ANIMATED_PER_PACK) {
            runDirectTelegramExport(staticPng = false, chunk = null)
            return
        }
        showSinglePackTelegramDialog()
    }

    private fun showSinglePackTelegramDialog() {
        val chunks = TelegramExporter.buildSinglePackChunks(pack)
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.roundedBox(theme.cardBg, theme.borderColor, 16, 1)
            setPadding(theme.dp(18), theme.dp(18), theme.dp(18), theme.dp(14))
        }
        card.addView(TextView(this).apply {
            text = "Export ${pack.name}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(theme.fgColor)
        })
        card.addView(TextView(this).apply {
            text = "Telegram/Nekogram drops animated stickers above ~8–10 per direct send. Choose how to export these ${pack.stickers.size} stickers:"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(theme.mutedFg)
            setPadding(0, theme.dp(4), 0, theme.dp(12))
        })

        val staticBtn = theme.makeButton("Send Static PNG to Telegram (Instant)", primary = true, heightDp = 42, textSizeSp = 13f).apply {
            setOnClickListener {
                dialog.dismiss()
                runDirectTelegramExport(staticPng = true, chunk = null)
            }
        }
        card.addView(staticBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(42)
        ).apply { bottomMargin = theme.dp(8) })

        val botBtn = theme.makeButton("Open Bot API Uploader (in Home)", primary = false, heightDp = 40, textSizeSp = 12.5f).apply {
            setOnClickListener {
                dialog.dismiss()
                startActivity(Intent(this@PackPreviewActivity, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_TG_BOT_DIALOG, true)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
        }
        card.addView(botBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(40)
        ).apply { bottomMargin = theme.dp(10) })

        card.addView(TextView(this).apply {
            text = "Or send animated (.tgs) in safe ≤8 chunks:"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(theme.mutedFg)
            setPadding(0, 0, 0, theme.dp(6))
        })
        for (chunk in chunks) {
            val rowBtn = theme.makeButton("${chunk.title} (${chunk.stickers.size} stickers)", primary = false, heightDp = 36, textSizeSp = 12f).apply {
                setOnClickListener {
                    dialog.dismiss()
                    runDirectTelegramExport(staticPng = false, chunk = chunk)
                }
            }
            card.addView(rowBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(36)
            ).apply { bottomMargin = theme.dp(6) })
        }

        val closeBtn = theme.makeButton("Cancel", primary = false, heightDp = 36, textSizeSp = 12f).apply {
            setOnClickListener { dialog.dismiss() }
        }
        card.addView(closeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(36)
        ).apply { topMargin = theme.dp(4) })

        dialog.setContentView(card)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun runDirectTelegramExport(staticPng: Boolean, chunk: TelegramExporter.TelegramBatch?) {
        if (isExportingTelegram) return
        isExportingTelegram = true
        exportStatusText.visibility = View.VISIBLE
        exportStatusText.text = if (staticPng) {
            "Rendering static 512×512 PNGs…"
        } else {
            "Preparing Telegram .tgs stickers…"
        }
        refreshExportState()

        scope.launch {
            try {
                val intent = when {
                    staticPng -> TelegramExporter.exportStaticPngPack(this@PackPreviewActivity, pack) { status ->
                        runOnUiThread { exportStatusText.text = status }
                    }
                    chunk != null -> TelegramExporter.exportBatch(this@PackPreviewActivity, chunk) { status ->
                        runOnUiThread { exportStatusText.text = status }
                    }
                    else -> TelegramExporter.exportPack(this@PackPreviewActivity, pack) { status ->
                        runOnUiThread { exportStatusText.text = status }
                    }
                }
                isExportingTelegram = false
                exportStatusText.visibility = View.GONE
                refreshExportState()
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this@PackPreviewActivity, "Telegram / Nekogram is not installed", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                isExportingTelegram = false
                exportStatusText.visibility = View.GONE
                refreshExportState()
                Toast.makeText(
                    this@PackPreviewActivity,
                    "Telegram export error: ${e.message ?: e.javaClass.simpleName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ADD_WHATSAPP) {
            val error = data?.getStringExtra("validation_error")
            if (error != null) {
                Toast.makeText(this, "WhatsApp error: $error", Toast.LENGTH_LONG).show()
            }
            refreshExportState()
        }
    }
}
