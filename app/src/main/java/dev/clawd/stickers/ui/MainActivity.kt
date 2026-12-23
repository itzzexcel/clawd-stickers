package dev.clawd.stickers.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.clawd.stickers.R
import dev.clawd.stickers.export.TelegramExporter
import dev.clawd.stickers.export.WhatsAppExporter
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.model.StickerSource
import dev.clawd.stickers.nativecore.NativeCore
import dev.clawd.stickers.processor.PackBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : Activity() {

    companion object {
        private const val REQ_ADD_WHATSAPP = 200
        private const val PREVIEW_STRIP_COUNT = 5
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var theme: ShadcnTheme
    private lateinit var packBuilder: PackBuilder
    private val thumbCache = HashMap<String, Bitmap?>()

    private var packs: List<StickerPack> = emptyList()
    private val selectedSources = linkedSetOf(StickerSource.CLAWD_400, StickerSource.CLAWDMOJI)
    private val sourceCheckBoxes = ArrayList<CheckBox>()
    private var sourcesExpanded = true
    private var isBusy = false
    private var addAllWhatsAppMode = false

    private lateinit var headerBadge: TextView
    private lateinit var sourcesCollapsedRow: LinearLayout
    private lateinit var sourcesSummaryText: TextView
    private lateinit var toggleSourcesBtn: Button
    private lateinit var quickSyncBtn: Button
    private lateinit var sourcesExpandedBody: LinearLayout
    private lateinit var collapseSourcesBtn: Button
    private lateinit var processBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var progressContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressLabel: TextView
    private lateinit var errorBanner: LinearLayout
    private lateinit var errorMessageText: TextView
    private lateinit var alertBox: LinearLayout
    private lateinit var addAllWaBtn: Button
    private lateinit var packsContainer: LinearLayout
    private lateinit var emptyCard: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        theme = ShadcnTheme(this)
        packBuilder = PackBuilder(filesDir)
        packs = packBuilder.loadIndex()?.packs ?: emptyList()
        sourcesExpanded = packs.isEmpty()
        buildUi()
        theme.applySystemBars(this)
        refreshPacksUi()
    }

    override fun onResume() {
        super.onResume()
        refreshPacksUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bgColor)
        }
        theme.applyEdgeToEdgePadding(root, padHDp = 16, padTopDp = 14, padBottomDp = 14)

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, theme.dp(12))
        }
        val logoBox = FrameLayout(this).apply {
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
            val icon = ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_launcher_foreground)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            addView(icon, FrameLayout.LayoutParams(theme.dp(42), theme.dp(42), Gravity.CENTER))
        }
        headerRow.addView(logoBox, LinearLayout.LayoutParams(theme.dp(44), theme.dp(44)).apply {
            rightMargin = theme.dp(12)
        })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "Clawd Stickers"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                letterSpacing = -0.02f
                setTextColor(theme.fgColor)
            })
            addView(TextView(this@MainActivity).apply {
                text = if (NativeCore.isAvailable) {
                    "C++20 · libwebp · WhatsApp & Telegram"
                } else {
                    "WhatsApp & Telegram · on-device converter"
                }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(theme.mutedFg)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = theme.dp(8)
        })

        headerBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(theme.dp(10), theme.dp(4), theme.dp(10), theme.dp(4))
        }
        headerRow.addView(headerBadge)
        root.addView(headerRow)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, theme.dp(24))
        }

        // Collapsible Official Sources Card
        val sourcesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.roundedBox(theme.cardBg, theme.borderColor, 12, 1)
            setPadding(theme.dp(14), theme.dp(12), theme.dp(14), theme.dp(12))
        }

        // Compact collapsed header bar
        sourcesCollapsedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sourcesSummaryText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(theme.fgColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sourcesCollapsedRow.addView(sourcesSummaryText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = theme.dp(8)
        })

        toggleSourcesBtn = theme.makeButton("Sources ▾", primary = false, heightDp = 34, textSizeSp = 12f).apply {
            setPadding(theme.dp(10), 0, theme.dp(10), 0)
            setOnClickListener {
                sourcesExpanded = !sourcesExpanded
                updateSourcesCardVisibility()
            }
        }
        sourcesCollapsedRow.addView(toggleSourcesBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(34)
        ).apply { rightMargin = theme.dp(6) })

        quickSyncBtn = theme.makeButton("Sync", primary = true, heightDp = 34, textSizeSp = 12f).apply {
            setPadding(theme.dp(12), 0, theme.dp(12), 0)
            setOnClickListener { startDownloadAndProcess() }
        }
        sourcesCollapsedRow.addView(quickSyncBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(34)
        ))
        sourcesCard.addView(sourcesCollapsedRow)

        // Expanded sources body
        sourcesExpandedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val bodyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bodyHeader.addView(TextView(this).apply {
            text = "Official Sources"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(theme.fgColor)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        collapseSourcesBtn = theme.makeButton("Hide ▴", primary = false, heightDp = 30, textSizeSp = 11.5f).apply {
            setPadding(theme.dp(10), 0, theme.dp(10), 0)
            setOnClickListener {
                sourcesExpanded = false
                updateSourcesCardVisibility()
            }
        }
        bodyHeader.addView(collapseSourcesBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(30)
        ))
        sourcesExpandedBody.addView(bodyHeader)

        sourcesExpandedBody.addView(TextView(this).apply {
            text = "Downloaded from GitHub and converted on-device to animated WebP (WhatsApp) and vector TGS (Telegram)."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(theme.mutedFg)
            setPadding(0, theme.dp(4), 0, theme.dp(10))
        })

        sourceCheckBoxes.clear()
        StickerSource.entries.forEach { source ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = theme.roundedBox(theme.mutedBg, theme.borderColor, 8, 1)
                setPadding(theme.dp(10), theme.dp(8), theme.dp(10), theme.dp(8))
            }
            val cb = CheckBox(this).apply {
                isChecked = selectedSources.contains(source)
                buttonTintList = ColorStateList.valueOf(theme.primaryBg)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedSources.add(source) else selectedSources.remove(source)
                    updateSourcesSummaryText()
                }
            }
            sourceCheckBoxes.add(cb)
            row.addView(cb)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "${source.displayName}  ·  ${source.licenseLabel}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(theme.fgColor)
                })
                addView(TextView(this@MainActivity).apply {
                    text = "${source.repoLabel} — ${source.description}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(theme.mutedFg)
                })
            }
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = theme.dp(6)
            })
            row.setOnClickListener { if (!isBusy) cb.isChecked = !cb.isChecked }

            sourcesExpandedBody.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = theme.dp(8) })
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        processBtn = theme.makeButton("Download & Process on Device", primary = true, heightDp = 42, textSizeSp = 13.5f).apply {
            setOnClickListener { startDownloadAndProcess() }
        }
        btnRow.addView(processBtn, LinearLayout.LayoutParams(0, theme.dp(42), 1f))

        clearBtn = theme.makeButton("Clear", primary = false, heightDp = 42, textSizeSp = 13f).apply {
            setOnClickListener { clearDownloadedData() }
        }
        btnRow.addView(clearBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(42)
        ).apply { leftMargin = theme.dp(8) })

        sourcesExpandedBody.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = theme.dp(4) })
        sourcesCard.addView(sourcesExpandedBody)

        // Live progress (always visible inside card when busy, regardless of collapsed state)
        progressContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, theme.dp(12), 0, 0)

            progressBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = 0
                progressTintList = ColorStateList.valueOf(theme.primaryBg)
                progressBackgroundTintList = ColorStateList.valueOf(theme.borderColor)
            }
            addView(progressBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(6)))

            progressLabel = TextView(this@MainActivity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(theme.mutedFg)
                setPadding(0, theme.dp(6), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(progressLabel)
        }
        sourcesCard.addView(progressContainer)
        content.addView(sourcesCard)

        // Dismissible destructive error banner
        errorBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = theme.roundedBox(theme.errBg, theme.errBorder, 10, 1)
            setPadding(theme.dp(12), theme.dp(10), theme.dp(10), theme.dp(10))

            val errCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "Something went wrong"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(theme.errFg)
                })
                errorMessageText = TextView(this@MainActivity).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(theme.errFg)
                    setPadding(0, theme.dp(2), 0, 0)
                }
                addView(errorMessageText)
            }
            addView(errCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = theme.dp(8)
            })

            val dismissBtn = theme.makeButton("✕", primary = false, heightDp = 30, textSizeSp = 12f).apply {
                setTextColor(theme.errFg)
                background = theme.buttonDrawable(Color.TRANSPARENT, theme.errBorder, 6, 1)
                setPadding(theme.dp(8), 0, theme.dp(8), 0)
                setOnClickListener { errorBanner.visibility = View.GONE }
            }
            addView(dismissBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(30)
            ))
        }
        content.addView(errorBanner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = theme.dp(12) })

        // Alert Callout
        alertBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
            setPadding(theme.dp(14), theme.dp(12), theme.dp(14), theme.dp(12))
            addView(TextView(this@MainActivity).apply {
                text = "Keep installed for WhatsApp"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.fgColor)
            })
            addView(TextView(this@MainActivity).apply {
                text = "Tap any pack to preview animations. WhatsApp reads packs from this app; Telegram imports .tgs packs directly."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(theme.mutedFg)
                setPadding(0, theme.dp(2), 0, 0)
            })
        }
        content.addView(alertBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = theme.dp(12) })

        // Batch WhatsApp CTA
        addAllWaBtn = theme.makeButton("Add All Remaining to WhatsApp", primary = true, heightDp = 42, textSizeSp = 13.5f).apply {
            setOnClickListener {
                addAllWhatsAppMode = true
                addNextUnaddedWhatsAppPack()
            }
        }
        content.addView(addAllWaBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(42)
        ).apply {
            topMargin = theme.dp(12)
        })

        // Empty state card
        emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = theme.roundedBox(theme.cardBg, theme.borderColor, 12, 1)
            setPadding(theme.dp(20), theme.dp(28), theme.dp(20), theme.dp(28))
            addView(TextView(this@MainActivity).apply {
                text = "No packs processed yet"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.fgColor)
            })
            addView(TextView(this@MainActivity).apply {
                text = "Tap \"Download & Process on Device\" above to fetch the official GitHub archives and preview them before exporting."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(theme.mutedFg)
                gravity = Gravity.CENTER
                setPadding(0, theme.dp(4), 0, 0)
            })
        }
        content.addView(emptyCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = theme.dp(12) })

        packsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(packsContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = theme.dp(12) })

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.requestApplyInsets()

        updateSourcesSummaryText()
        updateSourcesCardVisibility()
    }

    private fun updateSourcesSummaryText() {
        val names = selectedSources.joinToString(", ") { it.displayName }.ifBlank { "None selected" }
        sourcesSummaryText.text = "Sources · $names"
    }

    private fun updateSourcesCardVisibility() {
        val showCollapsed = !sourcesExpanded && packs.isNotEmpty()
        sourcesCollapsedRow.visibility = if (showCollapsed) View.VISIBLE else View.GONE
        sourcesExpandedBody.visibility = if (showCollapsed) View.GONE else View.VISIBLE
        collapseSourcesBtn.visibility = if (packs.isNotEmpty()) View.VISIBLE else View.GONE
        clearBtn.visibility = if (packs.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun showError(message: String) {
        errorMessageText.text = message
        errorBanner.visibility = View.VISIBLE
    }

    private fun startDownloadAndProcess() {
        if (isBusy) return
        if (selectedSources.isEmpty()) {
            showError("Select at least one official source to download.")
            return
        }
        errorBanner.visibility = View.GONE
        val toFetch = selectedSources.toList()
        setBusy(true, "Preparing downloads…", 0, indeterminate = true)
        scope.launch {
            try {
                val index = withContext(Dispatchers.IO) {
                    packBuilder.downloadAndProcess(toFetch) { p ->
                        val isDl = p.stage == "Downloading"
                        val pct = if (!isDl && p.total > 0) (p.current * 100 / p.total).coerceIn(0, 100) else 0
                        runOnUiThread {
                            progressBar.isIndeterminate = isDl
                            progressBar.progress = pct
                            progressLabel.text = if (isDl) {
                                p.detail
                            } else {
                                "${p.stage} · ${p.current}/${p.total} ($pct%)"
                            }
                            processBtn.text = if (isDl) "Downloading…" else "Processing $pct%…"
                        }
                    }
                }
                thumbCache.clear()
                packs = index.packs
                sourcesExpanded = false
                setBusy(false)
                refreshPacksUi()
                toast("Processed ${packs.size} packs on device!")
            } catch (e: Exception) {
                setBusy(false)
                showError(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun clearDownloadedData() {
        if (isBusy) return
        packBuilder.clearAll()
        File(cacheDir, "telegram").deleteRecursively()
        thumbCache.clear()
        packs = emptyList()
        sourcesExpanded = true
        errorBanner.visibility = View.GONE
        refreshPacksUi()
        toast("Cleared downloaded sticker data")
    }

    private fun setBusy(busy: Boolean, label: String = "", progress: Int = 0, indeterminate: Boolean = true) {
        isBusy = busy
        processBtn.isEnabled = !busy
        quickSyncBtn.isEnabled = !busy
        clearBtn.isEnabled = !busy
        sourceCheckBoxes.forEach { it.isEnabled = !busy }
        progressContainer.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            progressBar.isIndeterminate = indeterminate
            progressBar.progress = progress
            progressLabel.text = label
            processBtn.text = "Downloading…"
            quickSyncBtn.text = "…"
        } else {
            processBtn.text = "Download & Process on Device"
            quickSyncBtn.text = "Sync"
        }
    }

    private fun loadCachedBitmap(packId: String, fileName: String, targetPx: Int): Bitmap? {
        val key = "$packId/$fileName@$targetPx"
        if (thumbCache.containsKey(key)) return thumbCache[key]
        val file = File(File(packBuilder.packsDir, packId), fileName)
        if (!file.exists()) {
            thumbCache[key] = null
            return null
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        while (opts.outWidth / sample > targetPx * 2 || opts.outHeight / sample > targetPx * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        thumbCache[key] = bmp
        return bmp
    }

    private fun openPackPreview(pack: StickerPack) {
        val intent = Intent(this, PackPreviewActivity::class.java).apply {
            putExtra(PackPreviewActivity.EXTRA_PACK_ID, pack.identifier)
        }
        startActivity(intent)
    }

    private fun refreshPacksUi() {
        updateSourcesCardVisibility()
        packsContainer.removeAllViews()
        emptyCard.visibility = if (packs.isEmpty()) View.VISIBLE else View.GONE
        alertBox.visibility = if (packs.isEmpty()) View.VISIBLE else View.GONE

        var waAddedCount = 0
        for (pack in packs) {
            val waAdded = WhatsAppExporter.isWhitelisted(this, pack.identifier)
            if (waAdded) waAddedCount++

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = theme.roundedBox(theme.cardBg, theme.borderColor, 12, 1)
                setPadding(theme.dp(12), theme.dp(12), theme.dp(12), theme.dp(12))
            }

            // Clickable header + 5-sticker mini preview strip
            val previewTouchArea = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                background = theme.buttonDrawable(Color.TRANSPARENT, Color.TRANSPARENT, 8, 0)
                setOnClickListener { openPackPreview(pack) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val thumbBox = FrameLayout(this).apply {
                background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
                val iv = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    loadCachedBitmap(pack.identifier, pack.trayImageFile, theme.dp(40))?.let { setImageBitmap(it) }
                }
                addView(iv, FrameLayout.LayoutParams(theme.dp(40), theme.dp(40), Gravity.CENTER))
            }
            top.addView(thumbBox, LinearLayout.LayoutParams(theme.dp(48), theme.dp(48)))

            val sourceLabel = if (pack.sourceId == StickerSource.CLAWDMOJI.id) "ClawdMoji" else "Clawd 400"
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = pack.name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(theme.fgColor)
                    maxLines = 2
                })
                addView(TextView(this@MainActivity).apply {
                    text = "${pack.stickers.size} stickers · $sourceLabel"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(theme.mutedFg)
                    setPadding(0, theme.dp(2), 0, 0)
                })
            }
            top.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = theme.dp(12)
                rightMargin = theme.dp(8)
            })

            top.addView(TextView(this).apply {
                text = "Preview →"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.mutedFg)
            })
            previewTouchArea.addView(top)

            // 5-sticker mini preview strip
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, theme.dp(10), 0, 0)
            }
            val previewItems = pack.stickers.take(PREVIEW_STRIP_COUNT)
            for (i in 0 until PREVIEW_STRIP_COUNT) {
                val boxLp = LinearLayout.LayoutParams(0, theme.dp(48), 1f).apply {
                    if (i < PREVIEW_STRIP_COUNT - 1) rightMargin = theme.dp(6)
                }
                if (i < previewItems.size) {
                    val s = previewItems[i]
                    val box = FrameLayout(this).apply {
                        background = theme.roundedBox(theme.mutedBg, theme.borderColor, 8, 1)
                        val iv = ImageView(this@MainActivity).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        }
                        addView(iv, FrameLayout.LayoutParams(theme.dp(38), theme.dp(38), Gravity.CENTER))
                        scope.launch {
                            val bmp = withContext(Dispatchers.IO) {
                                loadCachedBitmap(pack.identifier, s.imageFile, theme.dp(38))
                            }
                            if (!isDestroyed && bmp != null) iv.setImageBitmap(bmp)
                        }
                    }
                    strip.addView(box, boxLp)
                } else {
                    strip.addView(View(this), boxLp)
                }
            }
            previewTouchArea.addView(strip)
            card.addView(previewTouchArea)

            // Export buttons row
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, theme.dp(10), 0, 0)
            }
            if (waAdded) {
                val pill = TextView(this).apply {
                    text = "✓  In WhatsApp"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(theme.okFg)
                    background = theme.roundedBox(theme.okBg, theme.okBorder, 8, 1)
                }
                actions.addView(pill, LinearLayout.LayoutParams(0, theme.dp(36), 1f))
            } else {
                val waBtn = theme.makeButton("WhatsApp", primary = true, heightDp = 36, textSizeSp = 12.5f).apply {
                    setOnClickListener {
                        addAllWhatsAppMode = false
                        launchWhatsAppAdd(pack)
                    }
                }
                actions.addView(waBtn, LinearLayout.LayoutParams(0, theme.dp(36), 1f))
            }

            val tgBtn = theme.makeButton("Telegram (.tgs)", primary = false, heightDp = 36, textSizeSp = 12.5f).apply {
                setOnClickListener { launchTelegramExport(pack) }
            }
            actions.addView(tgBtn, LinearLayout.LayoutParams(0, theme.dp(36), 1f).apply {
                leftMargin = theme.dp(8)
            })
            card.addView(actions)

            packsContainer.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = theme.dp(10) })
        }

        val total = packs.size
        val remaining = total - waAddedCount
        headerBadge.text = if (total == 0) "0 packs" else "$waAddedCount / $total"
        if (total > 0 && remaining == 0) {
            headerBadge.setTextColor(theme.okFg)
            headerBadge.background = theme.roundedBox(theme.okBg, theme.okBorder, 999, 1)
        } else {
            headerBadge.setTextColor(theme.mutedFg)
            headerBadge.background = theme.roundedBox(theme.mutedBg, theme.borderColor, 999, 1)
        }

        addAllWaBtn.visibility = if (total == 0) View.GONE else View.VISIBLE
        if (total > 0) {
            if (remaining == 0) {
                addAllWaBtn.text = "✓  All $total Packs Added to WhatsApp"
                addAllWaBtn.setTextColor(theme.mutedFg)
                addAllWaBtn.background = theme.roundedBox(theme.secondaryBg, theme.borderColor, 8, 1)
                addAllWaBtn.isEnabled = false
            } else {
                addAllWaBtn.text = "Add All Remaining to WhatsApp ($remaining)"
                addAllWaBtn.setTextColor(theme.primaryFg)
                addAllWaBtn.background = theme.buttonDrawable(theme.primaryBg, Color.TRANSPARENT, 8, 0)
                addAllWaBtn.isEnabled = true
            }
        }
    }

    private fun addNextUnaddedWhatsAppPack() {
        val next = packs.firstOrNull { !WhatsAppExporter.isWhitelisted(this, it.identifier) }
        if (next == null) {
            addAllWhatsAppMode = false
            toast("All packs are added to WhatsApp!")
            return
        }
        launchWhatsAppAdd(next)
    }

    private fun launchWhatsAppAdd(pack: StickerPack) {
        if (!WhatsAppExporter.isInstalled(this)) {
            addAllWhatsAppMode = false
            showError("WhatsApp is not installed on this device.")
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(WhatsAppExporter.createAddPackIntent(this, pack), REQ_ADD_WHATSAPP)
        } catch (_: ActivityNotFoundException) {
            addAllWhatsAppMode = false
            showError("Could not open WhatsApp sticker importer.")
        }
    }

    private fun launchTelegramExport(pack: StickerPack) {
        if (isBusy) return
        errorBanner.visibility = View.GONE
        setBusy(true, "Preparing ${pack.name} for Telegram…", 0, indeterminate = true)
        scope.launch {
            try {
                val intent = TelegramExporter.exportPack(this@MainActivity, pack) { status ->
                    runOnUiThread { progressLabel.text = status }
                }
                setBusy(false)
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    showError("Telegram is not installed on this device.")
                }
            } catch (e: Exception) {
                setBusy(false)
                showError("Telegram export error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ADD_WHATSAPP) {
            val error = data?.getStringExtra("validation_error")
            refreshPacksUi()
            if (error != null) {
                addAllWhatsAppMode = false
                showError("WhatsApp rejected pack: $error")
                return
            }
            if (addAllWhatsAppMode && resultCode == RESULT_OK) {
                addNextUnaddedWhatsAppPack()
            } else {
                addAllWhatsAppMode = false
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
