package dev.clawd.stickers.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.clawd.stickers.R
import dev.clawd.stickers.export.TelegramBotApiUploader
import dev.clawd.stickers.export.TelegramExporter
import dev.clawd.stickers.export.WhatsAppExporter
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.model.StickerSource
import dev.clawd.stickers.nativecore.NativeCore
import dev.clawd.stickers.processor.PackBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        const val EXTRA_OPEN_TG_BOT_DIALOG = "extra_open_tg_bot_dialog"
        private const val REQ_ADD_WHATSAPP = 200
        private const val PREVIEW_STRIP_COUNT = 5
        private const val PREFS_NAME = "clawd_stickers_prefs"
        private const val KEY_TG_SENT_BATCHES = "tg_sent_batches"
        private const val KEY_TG_SENT_SMALL = "tg_sent_small_batches"
        private const val KEY_TG_OPENED_OFFICIAL = "tg_opened_official_packs"
        private const val KEY_TG_BOT_TOKEN = "tg_bot_token"
        private const val KEY_TG_BOT_USERNAME = "tg_bot_username"
        private const val KEY_TG_USER_ID = "tg_user_id"
        private const val KEY_TG_BOT_LINKS = "tg_bot_links"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var theme: ShadcnTheme
    private lateinit var packBuilder: PackBuilder
    private val thumbCache = HashMap<String, Bitmap?>()
    private val runningDrawables = ArrayList<Any>()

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
    private lateinit var liveShowcaseCard: LinearLayout
    private lateinit var liveShowcaseMeta: TextView
    private lateinit var liveShowcaseStrip: LinearLayout
    private lateinit var addAllWaBtn: Button
    private lateinit var exportAllTgBtn: Button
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
        if (intent?.getBooleanExtra(EXTRA_OPEN_TG_BOT_DIALOG, false) == true && packs.isNotEmpty()) {
            intent.removeExtra(EXTRA_OPEN_TG_BOT_DIALOG)
            showTelegramBatchDialog(initialTab = 0)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_OPEN_TG_BOT_DIALOG, false) == true && packs.isNotEmpty()) {
            intent.removeExtra(EXTRA_OPEN_TG_BOT_DIALOG)
            showTelegramBatchDialog(initialTab = 0)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPacksUi()
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= 28) {
            for (d in runningDrawables) {
                if (d is AnimatedImageDrawable) d.start()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (Build.VERSION.SDK_INT >= 28) {
            for (d in runningDrawables) {
                if (d is AnimatedImageDrawable) d.stop()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAndClearAnimations()
        scope.cancel()
    }

    private fun stopAndClearAnimations() {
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

        // Live Animated Hero Showcase Card (shown once packs are processed)
        liveShowcaseCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = theme.roundedBox(theme.cardBg, theme.borderColor, 12, 1)
            setPadding(theme.dp(14), theme.dp(12), theme.dp(14), theme.dp(12))

            val showcaseHeader = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, theme.dp(10))

                val dot = View(this@MainActivity).apply {
                    background = theme.roundedBox(theme.okFg, Color.TRANSPARENT, 999, 0)
                }
                addView(dot, LinearLayout.LayoutParams(theme.dp(8), theme.dp(8)).apply {
                    rightMargin = theme.dp(8)
                })
                addView(TextView(this@MainActivity).apply {
                    text = "Live Preview"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(theme.fgColor)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                liveShowcaseMeta = TextView(this@MainActivity).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(theme.mutedFg)
                }
                addView(liveShowcaseMeta)
            }
            addView(showcaseHeader)

            val hScroll = HorizontalScrollView(this@MainActivity).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            liveShowcaseStrip = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            hScroll.addView(liveShowcaseStrip)
            addView(hScroll)
        }
        content.addView(liveShowcaseCard, LinearLayout.LayoutParams(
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

        // Batch Telegram CTA (merged <=50-sticker animated .tgs packs)
        exportAllTgBtn = theme.makeButton("Export All to Telegram", primary = false, heightDp = 42, textSizeSp = 13.5f).apply {
            setOnClickListener { showTelegramBatchDialog() }
        }
        content.addView(exportAllTgBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(42)
        ).apply {
            topMargin = theme.dp(8)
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

        val creditFooter = TextView(this).apply {
            text = "Built by @itzzexcel · GitHub"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(theme.mutedFg)
            gravity = Gravity.CENTER
            setPadding(theme.dp(8), theme.dp(16), theme.dp(8), theme.dp(8))
            setOnClickListener { openExternalUrl("https://github.com/itzzexcel/clawd-stickers") }
        }
        content.addView(creditFooter, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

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
                clearSentTelegramBatches()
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
        clearSentTelegramBatches()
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

    private fun bindLiveAnimatedSticker(iv: ImageView, file: File) {
        scope.launch {
            val drawable = withContext(Dispatchers.IO) {
                ShadcnTheme.loadAnimatedDrawable(this@MainActivity, file)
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
    }

    private fun refreshPacksUi() {
        updateSourcesCardVisibility()
        stopAndClearAnimations()
        packsContainer.removeAllViews()
        liveShowcaseStrip.removeAllViews()
        emptyCard.visibility = if (packs.isEmpty()) View.VISIBLE else View.GONE
        alertBox.visibility = if (packs.isEmpty()) View.VISIBLE else View.GONE
        liveShowcaseCard.visibility = if (packs.isEmpty()) View.GONE else View.VISIBLE

        if (packs.isNotEmpty()) {
            val totalStickers = packs.sumOf { it.stickers.size }
            liveShowcaseMeta.text = "$totalStickers animated · tap any"
            packs.forEachIndexed { idx, p ->
                val featured = p.stickers.firstOrNull() ?: return@forEachIndexed
                val file = File(File(packBuilder.packsDir, p.identifier), featured.imageFile)
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = theme.buttonDrawable(theme.mutedBg, theme.borderColor, 10, 1)
                    setPadding(theme.dp(6), theme.dp(8), theme.dp(6), theme.dp(6))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        theme.showStickerLightbox(
                            activity = this@MainActivity,
                            scope = scope,
                            sticker = featured,
                            file = file,
                            onViewPack = { openPackPreview(p) }
                        )
                    }
                }
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                tile.addView(iv, LinearLayout.LayoutParams(theme.dp(62), theme.dp(62)))
                tile.addView(TextView(this).apply {
                    text = featured.accessibilityText.ifBlank { p.name }
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(theme.mutedFg)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, theme.dp(4), 0, 0)
                })
                bindLiveAnimatedSticker(iv, file)
                liveShowcaseStrip.addView(tile, LinearLayout.LayoutParams(
                    theme.dp(86), LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < packs.size - 1) rightMargin = theme.dp(8)
                })
            }
        }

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
                    val sFile = File(File(packBuilder.packsDir, pack.identifier), s.imageFile)
                    val box = FrameLayout(this).apply {
                        background = theme.roundedBox(theme.mutedBg, theme.borderColor, 8, 1)
                        val iv = ImageView(this@MainActivity).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        }
                        addView(iv, FrameLayout.LayoutParams(theme.dp(40), theme.dp(40), Gravity.CENTER))
                        bindLiveAnimatedSticker(iv, sFile)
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
        exportAllTgBtn.visibility = View.VISIBLE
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
        val officialPacks = TelegramExporter.OFFICIAL_TELEGRAM_PACKS
        val openedOfficial = getSentBatchSet(KEY_TG_OPENED_OFFICIAL)
        val openedCount = officialPacks.count { openedOfficial.contains(it.id) }
        exportAllTgBtn.text = if (openedCount == 0) {
            "Add to Telegram (${officialPacks.size} packs · 1-tap)"
        } else {
            "Add to Telegram ($openedCount/${officialPacks.size} opened)"
        }
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getSentBatchSet(key: String): MutableSet<String> =
        prefs().getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()

    private fun markBatchSent(key: String, batchId: String) {
        val set = getSentBatchSet(key)
        set.add(batchId)
        prefs().edit().putStringSet(key, set).apply()
    }

    private fun getBotToken(): String = prefs().getString(KEY_TG_BOT_TOKEN, "") ?: ""
    private fun getBotUsername(): String = prefs().getString(KEY_TG_BOT_USERNAME, "") ?: ""
    private fun getBotUserId(): Long = prefs().getLong(KEY_TG_USER_ID, 0L)

    private fun saveBotConfig(token: String, username: String, userId: Long) {
        prefs().edit()
            .putString(KEY_TG_BOT_TOKEN, token.trim())
            .putString(KEY_TG_BOT_USERNAME, username.trim().removePrefix("@"))
            .putLong(KEY_TG_USER_ID, userId)
            .apply()
    }

    private fun getBotPackLinks(): MutableMap<String, String> {
        val raw = prefs().getString(KEY_TG_BOT_LINKS, null) ?: return mutableMapOf()
        return try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k, "")
            }
            map
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    private fun saveBotPackLink(batchId: String, url: String) {
        val map = getBotPackLinks()
        map[batchId] = url
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs().edit().putString(KEY_TG_BOT_LINKS, obj.toString()).apply()
    }

    private fun clearSentTelegramBatches() {
        prefs().edit()
            .remove(KEY_TG_SENT_BATCHES)
            .remove(KEY_TG_SENT_SMALL)
            .remove(KEY_TG_OPENED_OFFICIAL)
            .remove(KEY_TG_BOT_LINKS)
            .apply()
    }

    private fun openExternalUrl(url: String) {
        val tgDeepLink = when {
            url.startsWith("https://t.me/addstickers/") ->
                "tg://addstickers?set=" + url.removePrefix("https://t.me/addstickers/")
            url.startsWith("https://t.me/") -> {
                val domain = url.removePrefix("https://t.me/").substringBefore('/').substringBefore('?')
                if (domain.isNotBlank()) "tg://resolve?domain=$domain" else null
            }
            else -> null
        }
        if (tgDeepLink != null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tgDeepLink)))
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to HTTPS URL below.
            }
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            toast("No app found to open $url")
        }
    }

    private fun makeStyledInput(hintText: String, numeric: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            setHintTextColor(theme.mutedFg)
            setTextColor(theme.fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isSingleLine = true
            inputType = if (numeric) {
                InputType.TYPE_CLASS_NUMBER
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            background = theme.roundedBox(theme.bgColor, theme.borderColor, 8, 1)
            setPadding(theme.dp(10), theme.dp(8), theme.dp(10), theme.dp(8))
        }
    }

    private fun showTelegramBatchDialog(initialTab: Int = 0) {
        val officialPacks = TelegramExporter.OFFICIAL_TELEGRAM_PACKS
        val botBatches = TelegramExporter.buildBatches(
            packs,
            maxPerPack = TelegramExporter.MAX_BOT_API_STICKERS_PER_PACK,
            idPrefix = "tg_bot",
            titlePrefix = "Clawd Animated"
        )
        val smallBatches = TelegramExporter.buildBatches(
            packs,
            maxPerPack = TelegramExporter.SAFE_NATIVE_ANIMATED_PER_PACK,
            idPrefix = "tg_small",
            titlePrefix = "Small Pack"
        )
        val totalStickers = if (packs.isNotEmpty()) {
            packs.sumOf { it.stickers.size }
        } else {
            officialPacks.sumOf { it.count }
        }

        var activeTab = initialTab.coerceIn(0, 2)
        var isWorking = false
        var cancelRequested = false
        var setupExpanded = getBotToken().isBlank() || getBotUserId() <= 0L

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialog.setOnCancelListener {
            if (isWorking) cancelRequested = true
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.roundedBox(theme.cardBg, theme.borderColor, 16, 1)
            setPadding(theme.dp(16), theme.dp(16), theme.dp(16), theme.dp(14))
        }

        card.addView(TextView(this).apply {
            text = "Add to Telegram"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(theme.fgColor)
        })
        card.addView(TextView(this).apply {
            text = "$totalStickers animated stickers · add in 4 taps, or publish with your own bot."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(theme.mutedFg)
            setPadding(0, theme.dp(2), 0, theme.dp(10))
        })

        // 3-tab segmented switcher
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
            setPadding(theme.dp(3), theme.dp(3), theme.dp(3), theme.dp(3))
        }
        val tabLabels = listOf("1-Tap (4×120)", "Custom Bot", "Small ≤8")
        val tabButtons = ArrayList<TextView>(3)
        for (i in tabLabels.indices) {
            val tv = TextView(this).apply {
                text = tabLabels[i]
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(theme.dp(6), theme.dp(7), theme.dp(6), theme.dp(7))
                isClickable = true
                isFocusable = true
            }
            tabButtons.add(tv)
            tabBar.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(tabBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = theme.dp(10) })

        val modeHint = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(theme.mutedFg)
            setPadding(0, 0, 0, theme.dp(8))
        }
        card.addView(modeHint)

        // Bot API collapsible setup container
        val botSetupCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
            setPadding(theme.dp(10), theme.dp(9), theme.dp(10), theme.dp(9))
        }
        val botSetupHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val botSetupSummary = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(theme.fgColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val botEditToggle = theme.makeButton("Edit", primary = false, heightDp = 28, textSizeSp = 11f).apply {
            setPadding(theme.dp(10), 0, theme.dp(10), 0)
        }
        botSetupHeader.addView(botSetupSummary, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        botSetupHeader.addView(botEditToggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(28)))
        botSetupCard.addView(botSetupHeader)

        val botSetupForm = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, theme.dp(8), 0, 0)
        }
        val tokenInput = makeStyledInput("Bot token from @BotFather").apply {
            setText(getBotToken())
        }
        val userIdInput = makeStyledInput("Your Telegram User ID (auto-detected)", numeric = true).apply {
            val savedId = getBotUserId()
            if (savedId > 0L) setText(savedId.toString())
        }
        botSetupForm.addView(tokenInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = theme.dp(6) })
        botSetupForm.addView(userIdInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = theme.dp(6) })

        val setupActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val botFatherBtn = theme.makeButton("@BotFather", primary = false, heightDp = 34, textSizeSp = 11.5f).apply {
            setOnClickListener { openExternalUrl("https://t.me/BotFather") }
        }
        val verifyBotBtn = theme.makeButton("Verify & Detect ID", primary = true, heightDp = 34, textSizeSp = 11.5f)
        setupActions.addView(botFatherBtn, LinearLayout.LayoutParams(0, theme.dp(34), 1f))
        setupActions.addView(verifyBotBtn, LinearLayout.LayoutParams(0, theme.dp(34), 1.35f).apply {
            leftMargin = theme.dp(6)
        })
        botSetupForm.addView(setupActions)

        val openBotStartBtn = theme.makeButton("Open bot & tap /start", primary = false, heightDp = 32, textSizeSp = 11.5f).apply {
            visibility = View.GONE
        }
        botSetupForm.addView(openBotStartBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(32)
        ).apply { topMargin = theme.dp(6) })

        botSetupCard.addView(botSetupForm)
        card.addView(botSetupCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = theme.dp(10) })

        val statusText = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(theme.fgColor)
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 8, 1)
            setPadding(theme.dp(10), theme.dp(7), theme.dp(10), theme.dp(7))
        }
        val dialogProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            max = 100
            progressTintList = ColorStateList.valueOf(theme.primaryBg)
            progressBackgroundTintList = ColorStateList.valueOf(theme.borderColor)
        }

        val primaryActionBtn = theme.makeButton("Upload All Remaining", primary = true, heightDp = 42, textSizeSp = 13f)
        card.addView(primaryActionBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(42)
        ).apply { bottomMargin = theme.dp(8) })
        card.addView(statusText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = theme.dp(6) })
        card.addView(dialogProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(6)
        ).apply { bottomMargin = theme.dp(8) })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listCol)
        val maxScrollH = (resources.displayMetrics.heightPixels * 0.34f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxScrollH))

        lateinit var renderAll: () -> Unit

        botEditToggle.setOnClickListener {
            setupExpanded = !setupExpanded
            renderAll()
        }

        verifyBotBtn.setOnClickListener {
            if (isWorking) return@setOnClickListener
            val rawToken = tokenInput.text.toString().trim()
            if (rawToken.isEmpty()) {
                statusText.visibility = View.VISIBLE
                statusText.text = "Paste your bot token from @BotFather first."
                return@setOnClickListener
            }
            verifyBotBtn.isEnabled = false
            statusText.visibility = View.VISIBLE
            statusText.text = "Checking token with Telegram…"
            openBotStartBtn.visibility = View.GONE
            scope.launch {
                try {
                    val session = TelegramBotApiUploader.validateTokenAndDetectUser(rawToken)
                    val manualId = userIdInput.text.toString().trim().toLongOrNull() ?: 0L
                    val resolvedId = session.detectedUserId ?: manualId
                    if (resolvedId > 0L) {
                        userIdInput.setText(resolvedId.toString())
                        saveBotConfig(rawToken, session.bot.username, resolvedId)
                        setupExpanded = false
                        val who = session.detectedUserLabel?.let { " ($it)" } ?: ""
                        statusText.text = "✓ Connected @${session.bot.username} · ID $resolvedId$who"
                    } else {
                        saveBotConfig(rawToken, session.bot.username, 0L)
                        setupExpanded = true
                        openBotStartBtn.text = "Open @${session.bot.username} & tap /start"
                        openBotStartBtn.setOnClickListener {
                            openExternalUrl("https://t.me/${session.bot.username}")
                        }
                        openBotStartBtn.visibility = View.VISIBLE
                        statusText.text = "Bot @${session.bot.username} verified! Open it, tap /start, then tap Verify again (or enter your User ID manually)."
                    }
                    verifyBotBtn.isEnabled = true
                    renderAll()
                } catch (e: Exception) {
                    verifyBotBtn.isEnabled = true
                    statusText.visibility = View.VISIBLE
                    statusText.text = "Error: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }

        fun resolveBotCredentialsOrWarn(): Triple<String, String, Long>? {
            val token = tokenInput.text.toString().trim().ifBlank { getBotToken() }
            val userId = userIdInput.text.toString().trim().toLongOrNull() ?: getBotUserId()
            val username = getBotUsername()
            if (token.isBlank() || userId <= 0L || username.isBlank()) {
                setupExpanded = true
                statusText.visibility = View.VISIBLE
                statusText.text = "Enter your @BotFather token and tap \"Verify & Detect ID\" first."
                renderAll()
                return null
            }
            saveBotConfig(token, username, userId)
            return Triple(token, username, userId)
        }

        fun runBotUpload(targets: List<TelegramExporter.TelegramBatch>, openFirstLink: Boolean = false) {
            if (isWorking) return
            val creds = resolveBotCredentialsOrWarn() ?: return
            val (token, botUsername, userId) = creds

            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            isWorking = true
            cancelRequested = false
            statusText.visibility = View.VISIBLE
            dialogProgress.visibility = View.VISIBLE
            dialogProgress.isIndeterminate = false
            dialogProgress.progress = 0
            renderAll()

            scope.launch {
                try {
                    var lastUrl: String? = null
                    for ((idx, batch) in targets.withIndex()) {
                        if (cancelRequested) throw CancellationException("Upload cancelled")
                        val prefix = if (targets.size > 1) "Pack ${idx + 1}/${targets.size} · " else ""
                        statusText.text = "${prefix}Preparing ${batch.stickers.size} .tgs files…"
                        val tgsPairs = TelegramExporter.ensureTgsFiles(this@MainActivity, batch.items) { msg ->
                            val m = Regex("""\((\d+)/(\d+)\)""").find(msg)
                            val pct = if (m != null) {
                                (m.groupValues[1].toInt() * 100 / m.groupValues[2].toInt().coerceAtLeast(1)).coerceIn(0, 100)
                            } else 0
                            runOnUiThread {
                                statusText.text = "$prefix$msg"
                                dialogProgress.progress = pct
                            }
                        }
                        val slug = batch.id.replace(Regex("[^a-zA-Z0-9_]"), "_")
                        val result = TelegramBotApiUploader.uploadAnimatedBatch(
                            token = token,
                            botUsername = botUsername,
                            userId = userId,
                            packTitle = batch.title,
                            batchSlug = slug,
                            tgsItems = tgsPairs,
                            onProgress = { done, total, msg ->
                                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else 0
                                runOnUiThread {
                                    statusText.text = "$prefix$msg"
                                    dialogProgress.progress = pct
                                }
                            },
                            isCancelled = { cancelRequested },
                            onPackCreated = { _, url ->
                                runOnUiThread {
                                    saveBotPackLink(batch.id, url)
                                    refreshPacksUi()
                                    renderAll()
                                }
                            }
                        )
                        saveBotPackLink(batch.id, result.shareUrl)
                        lastUrl = result.shareUrl
                        refreshPacksUi()
                        renderAll()
                    }
                    isWorking = false
                    dialogProgress.visibility = View.GONE
                    statusText.text = "✓ Uploaded ${targets.size} animated pack(s)! Tap Open to add in Telegram/Nekogram."
                    renderAll()
                    if (openFirstLink && lastUrl != null) {
                        openExternalUrl(lastUrl)
                    }
                } catch (_: CancellationException) {
                    isWorking = false
                    cancelRequested = false
                    dialogProgress.visibility = View.GONE
                    statusText.text = "Upload cancelled."
                    renderAll()
                } catch (e: Exception) {
                    isWorking = false
                    cancelRequested = false
                    dialogProgress.visibility = View.GONE
                    statusText.text = "Error: ${e.message ?: e.javaClass.simpleName}"
                    renderAll()
                } finally {
                    dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        fun runDirectIntent(batch: TelegramExporter.TelegramBatch) {
            if (isWorking) return
            isWorking = true
            statusText.visibility = View.VISIBLE
            statusText.text = "Preparing ${batch.title} (${batch.stickers.size} stickers)…"
            dialogProgress.visibility = View.VISIBLE
            dialogProgress.isIndeterminate = false
            dialogProgress.progress = 0
            renderAll()

            scope.launch {
                try {
                    val intent = TelegramExporter.exportBatch(this@MainActivity, batch) { msg ->
                        val m = Regex("""\((\d+)/(\d+)\)""").find(msg)
                        val pct = if (m != null) {
                            (m.groupValues[1].toInt() * 100 / m.groupValues[2].toInt().coerceAtLeast(1)).coerceIn(0, 100)
                        } else 0
                        runOnUiThread {
                            statusText.text = "${batch.title}: $msg"
                            dialogProgress.progress = pct
                        }
                    }
                    isWorking = false
                    statusText.visibility = View.GONE
                    dialogProgress.visibility = View.GONE
                    markBatchSent(KEY_TG_SENT_SMALL, batch.id)
                    renderAll()
                    refreshPacksUi()
                    try {
                        startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                        showError("Telegram / Nekogram is not installed on this device.")
                        dialog.dismiss()
                    }
                } catch (e: Exception) {
                    isWorking = false
                    statusText.visibility = View.VISIBLE
                    statusText.text = "Error: ${e.message ?: e.javaClass.simpleName}"
                    dialogProgress.visibility = View.GONE
                    renderAll()
                }
            }
        }

        renderAll = {
            for (i in tabButtons.indices) {
                val active = i == activeTab
                tabButtons[i].setTextColor(if (active) theme.fgColor else theme.mutedFg)
                tabButtons[i].background = if (active) {
                    theme.roundedBox(theme.cardBg, theme.borderColor, 8, 1)
                } else {
                    null
                }
                tabButtons[i].setOnClickListener {
                    if (!isWorking && activeTab != i) {
                        activeTab = i
                        statusText.visibility = View.GONE
                        dialogProgress.visibility = View.GONE
                        renderAll()
                    }
                }
            }

            botSetupCard.visibility = if (activeTab == 1 && botBatches.isNotEmpty()) View.VISIBLE else View.GONE
            if (activeTab == 1 && botBatches.isNotEmpty()) {
                val savedUser = getBotUsername()
                val savedId = getBotUserId()
                botSetupSummary.text = if (savedUser.isNotBlank() && savedId > 0L) {
                    "✓ @$savedUser · ID $savedId"
                } else {
                    "Bot Setup (required for animated 9×50)"
                }
                botEditToggle.text = if (setupExpanded) "Hide" else "Edit"
                botEditToggle.isEnabled = !isWorking
                botSetupForm.visibility = if (setupExpanded) View.VISIBLE else View.GONE
            }

            listCol.removeAllViews()
            when (activeTab) {
                0 -> {
                    modeHint.text = "No bot, no token, no waiting! Tap any pack below to add all 408 animated stickers directly in Telegram / Nekogram."
                    val opened = getSentBatchSet(KEY_TG_OPENED_OFFICIAL)
                    val firstUnopened = officialPacks.firstOrNull { !opened.contains(it.id) }
                    primaryActionBtn.isEnabled = true
                    primaryActionBtn.text = if (firstUnopened != null) {
                        "Open Next: ${firstUnopened.title} (${firstUnopened.count})"
                    } else {
                        "✓ All ${officialPacks.size} Packs Opened (Tap to Reopen #1)"
                    }
                    primaryActionBtn.setOnClickListener {
                        val target = firstUnopened ?: officialPacks[0]
                        markBatchSent(KEY_TG_OPENED_OFFICIAL, target.id)
                        renderAll()
                        refreshPacksUi()
                        openExternalUrl(target.url)
                    }

                    for (pack in officialPacks) {
                        val isOpened = opened.contains(pack.id)
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
                            setPadding(theme.dp(12), theme.dp(9), theme.dp(10), theme.dp(9))
                        }
                        val info = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(TextView(this@MainActivity).apply {
                                text = pack.title
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                setTextColor(theme.fgColor)
                            })
                            addView(TextView(this@MainActivity).apply {
                                text = pack.subtitle
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                setTextColor(theme.mutedFg)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                        }
                        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            rightMargin = theme.dp(8)
                        })
                        val btn = if (isOpened) {
                            theme.makeButton("✓ Open", primary = false, heightDp = 32, textSizeSp = 11.5f).apply {
                                setTextColor(theme.okFg)
                                background = theme.buttonDrawable(theme.okBg, theme.okBorder, 999, 1)
                                setPadding(theme.dp(10), 0, theme.dp(10), 0)
                            }
                        } else {
                            theme.makeButton("Add", primary = true, heightDp = 32, textSizeSp = 11.5f).apply {
                                setPadding(theme.dp(14), 0, theme.dp(14), 0)
                            }
                        }
                        btn.setOnClickListener {
                            markBatchSent(KEY_TG_OPENED_OFFICIAL, pack.id)
                            renderAll()
                            refreshPacksUi()
                            openExternalUrl(pack.url)
                        }
                        row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(32)))
                        listCol.addView(row, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = theme.dp(8) })
                    }
                }
                1 -> {
                    if (botBatches.isEmpty()) {
                        modeHint.text = "Download & process packs on Home first to publish your own custom bot copy."
                        primaryActionBtn.text = "Download & Process Packs First"
                        primaryActionBtn.isEnabled = false
                    } else {
                        modeHint.text = "Creates ${botBatches.size} animated .tgs packs (≤50 each, 1 request/pack via Bot API). Auto-retries HTTP 429."
                        val links = getBotPackLinks()
                        val remaining = botBatches.filter { !links.containsKey(it.id) }
                        if (isWorking) {
                            primaryActionBtn.text = "Cancel Upload"
                            primaryActionBtn.isEnabled = true
                            primaryActionBtn.setOnClickListener {
                                cancelRequested = true
                                statusText.text = "Cancelling after current step…"
                            }
                        } else if (remaining.isNotEmpty()) {
                            primaryActionBtn.text = "Upload All Remaining (${remaining.size} packs)"
                            primaryActionBtn.isEnabled = true
                            primaryActionBtn.setOnClickListener { runBotUpload(remaining, openFirstLink = remaining.size == 1) }
                        } else {
                            primaryActionBtn.text = "✓ All ${botBatches.size} Animated Packs Ready"
                            primaryActionBtn.isEnabled = true
                            primaryActionBtn.setOnClickListener {
                                links[botBatches[0].id]?.let { openExternalUrl(it) }
                            }
                        }

                        for (batch in botBatches) {
                            val url = links[batch.id]
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
                                setPadding(theme.dp(12), theme.dp(9), theme.dp(10), theme.dp(9))
                            }
                            val info = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(TextView(this@MainActivity).apply {
                                    text = batch.title
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                    setTextColor(theme.fgColor)
                                })
                                addView(TextView(this@MainActivity).apply {
                                    text = batch.subtitle
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                    setTextColor(theme.mutedFg)
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                })
                            }
                            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                rightMargin = theme.dp(8)
                            })
                            val btn = if (url != null) {
                                theme.makeButton("✓ Open", primary = false, heightDp = 32, textSizeSp = 11.5f).apply {
                                    setTextColor(theme.okFg)
                                    background = theme.buttonDrawable(theme.okBg, theme.okBorder, 999, 1)
                                    setPadding(theme.dp(10), 0, theme.dp(10), 0)
                                    setOnClickListener { openExternalUrl(url) }
                                }
                            } else {
                                theme.makeButton("Upload", primary = true, heightDp = 32, textSizeSp = 11.5f).apply {
                                    setPadding(theme.dp(12), 0, theme.dp(12), 0)
                                    setOnClickListener { runBotUpload(listOf(batch), openFirstLink = true) }
                                }
                            }
                            btn.isEnabled = !isWorking || url != null
                            row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(32)))
                            listCol.addView(row, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = theme.dp(8) })
                        }
                    }
                }
                else -> {
                    if (smallBatches.isEmpty()) {
                        modeHint.text = "Download & process packs on Home first to export direct ≤8 animated .tgs chunks."
                        primaryActionBtn.text = "Download & Process Packs First"
                        primaryActionBtn.isEnabled = false
                    } else {
                        modeHint.text = "Direct animated .tgs in chunks of ≤8 stickers (avoids Telegram/Nekogram's ~10-sticker burst flood limit). Wait ~60s between sends."
                        val sent = getSentBatchSet(KEY_TG_SENT_SMALL)
                        val firstUnsent = smallBatches.firstOrNull { !sent.contains(it.id) }
                        primaryActionBtn.isEnabled = !isWorking
                        primaryActionBtn.text = if (firstUnsent != null) {
                            "Send Next: ${firstUnsent.title} (${firstUnsent.stickers.size})"
                        } else {
                            "✓ All ${smallBatches.size} Small Packs Sent (Tap to Resend #1)"
                        }
                        primaryActionBtn.setOnClickListener {
                            runDirectIntent(firstUnsent ?: smallBatches[0])
                        }
                        for (batch in smallBatches) {
                            val isSent = sent.contains(batch.id)
                            listCol.addView(buildDirectBatchRow(batch, isSent, !isWorking) {
                                runDirectIntent(batch)
                            }, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = theme.dp(8) })
                        }
                    }
                }
            }
        }
        renderAll()

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, theme.dp(10), 0, 0)
        }
        val resetBtn = theme.makeButton("Reset Progress", primary = false, heightDp = 36, textSizeSp = 12f).apply {
            setOnClickListener {
                if (!isWorking) {
                    clearSentTelegramBatches()
                    renderAll()
                    refreshPacksUi()
                }
            }
        }
        val closeBtn = theme.makeButton("Close", primary = false, heightDp = 36, textSizeSp = 12f).apply {
            setOnClickListener {
                if (isWorking) cancelRequested = true
                dialog.dismiss()
            }
        }
        footer.addView(resetBtn, LinearLayout.LayoutParams(0, theme.dp(36), 1f))
        footer.addView(closeBtn, LinearLayout.LayoutParams(0, theme.dp(36), 1f).apply {
            leftMargin = theme.dp(8)
        })
        card.addView(footer)

        dialog.setContentView(card)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun buildDirectBatchRow(
        batch: TelegramExporter.TelegramBatch,
        isSent: Boolean,
        enabled: Boolean,
        onSend: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = theme.roundedBox(theme.mutedBg, theme.borderColor, 10, 1)
            setPadding(theme.dp(12), theme.dp(9), theme.dp(10), theme.dp(9))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = batch.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.fgColor)
            })
            addView(TextView(this@MainActivity).apply {
                text = batch.subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(theme.mutedFg)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = theme.dp(8)
        })
        val btn = if (isSent) {
            theme.makeButton("✓ Sent", primary = false, heightDp = 32, textSizeSp = 11.5f).apply {
                setTextColor(theme.okFg)
                background = theme.buttonDrawable(theme.okBg, theme.okBorder, 999, 1)
                setPadding(theme.dp(10), 0, theme.dp(10), 0)
            }
        } else {
            theme.makeButton("Send", primary = true, heightDp = 32, textSizeSp = 11.5f).apply {
                setPadding(theme.dp(12), 0, theme.dp(12), 0)
            }
        }
        btn.isEnabled = enabled
        btn.setOnClickListener { onSend() }
        row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, theme.dp(32)))
        return row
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
        if (pack.stickers.size <= TelegramExporter.SAFE_NATIVE_ANIMATED_PER_PACK) {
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
                        showError("Telegram / Nekogram is not installed on this device.")
                    }
                } catch (e: Exception) {
                    setBusy(false)
                    showError("Telegram export error: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            return
        }
        showSinglePackTelegramDialog(pack)
    }

    private fun showSinglePackTelegramDialog(pack: StickerPack) {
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

        val botBtn = theme.makeButton("Upload Animated (.tgs) via Bot API", primary = true, heightDp = 42, textSizeSp = 13f).apply {
            setOnClickListener {
                dialog.dismiss()
                val token = getBotToken()
                val username = getBotUsername()
                val userId = getBotUserId()
                if (token.isBlank() || username.isBlank() || userId <= 0L) {
                    showTelegramBatchDialog(initialTab = 1)
                    return@setOnClickListener
                }
                setBusy(true, "Preparing ${pack.name} for Bot API…", 0, indeterminate = false)
                scope.launch {
                    try {
                        val items = pack.stickers.map { TelegramExporter.TelegramBatchItem(pack.identifier, it) }
                        val tgsPairs = TelegramExporter.ensureTgsFiles(this@MainActivity, items) { msg ->
                            runOnUiThread { progressLabel.text = msg }
                        }
                        val result = TelegramBotApiUploader.uploadAnimatedBatch(
                            token = token,
                            botUsername = username,
                            userId = userId,
                            packTitle = pack.name,
                            batchSlug = pack.identifier,
                            tgsItems = tgsPairs,
                            onProgress = { done, total, msg ->
                                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else 0
                                runOnUiThread {
                                    progressBar.progress = pct
                                    progressLabel.text = msg
                                }
                            },
                            isCancelled = { false }
                        )
                        setBusy(false)
                        openExternalUrl(result.shareUrl)
                    } catch (e: Exception) {
                        setBusy(false)
                        showError("Bot API error: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            }
        }
        card.addView(botBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(42)
        ).apply { bottomMargin = theme.dp(8) })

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
                    setBusy(true, "Preparing ${chunk.title}…", 0, indeterminate = true)
                    scope.launch {
                        try {
                            val intent = TelegramExporter.exportBatch(this@MainActivity, chunk) { msg ->
                                runOnUiThread { progressLabel.text = msg }
                            }
                            setBusy(false)
                            try {
                                startActivity(intent)
                            } catch (_: ActivityNotFoundException) {
                                showError("Telegram / Nekogram is not installed on this device.")
                            }
                        } catch (e: Exception) {
                            setBusy(false)
                            showError("Telegram export error: ${e.message ?: e.javaClass.simpleName}")
                        }
                    }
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
