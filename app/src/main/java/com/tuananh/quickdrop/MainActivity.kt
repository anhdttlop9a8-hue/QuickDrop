package com.tuananh.quickdrop

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tuananh.quickdrop.databinding.ActivityMainBinding
import com.tuananh.quickdrop.engine.LanServerService
import com.tuananh.quickdrop.engine.NetworkUtils
import com.tuananh.quickdrop.engine.SharedFileItem
import com.tuananh.quickdrop.engine.TransferStore
import com.tuananh.quickdrop.ui.LiquidTabBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var sharedAdapter: SharedFilesAdapter
    private lateinit var clipAdapter: ClipboardAdapter
    private lateinit var historyAdapter: HistoryAdapter

    private val storeListener: () -> Unit = { renderState() }
    private var pendingSaveUri: Uri? = null

    private val saveReceivedLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { destUri ->
        val src = pendingSaveUri
        if (destUri == null || src == null) return@registerForActivityResult
        try {
            contentResolver.openInputStream(src)?.use { ins ->
                contentResolver.openOutputStream(destUri)?.use { out ->
                    ins.copyTo(out)
                }
            }
            toast("Đã tải về thư mục bạn chọn!")
        } catch (e: Exception) {
            toast("Lỗi tải về: ${e.message}")
        }
    }

    private val pickFilesLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { addSharedUri(it) }
            if (!TransferStore.isServerRunning) startLanServer()
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        startLanServerInternal()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backdropHost.excludedOverlayIds = setOf(R.id.liquidTabBar)

        setupRecyclerViews()
        setupNavigation()
        setupActions()
        handleIncomingShareIntent(intent)

        TransferStore.currentIp = NetworkUtils.getLocalLanIp()
        TransferStore.subscribe(storeListener)
        renderState()

        // Auto-start LAN server on launch for instant zero-friction sharing
        if (!TransferStore.isServerRunning) startLanServer()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onDestroy() {
        TransferStore.unsubscribe(storeListener)
        super.onDestroy()
    }

    private fun setupRecyclerViews() {
        sharedAdapter = SharedFilesAdapter()
        binding.rvSharedFiles.layoutManager = LinearLayoutManager(this)
        binding.rvSharedFiles.adapter = sharedAdapter

        clipAdapter = ClipboardAdapter()
        binding.rvClipboard.layoutManager = LinearLayoutManager(this)
        binding.rvClipboard.adapter = clipAdapter

        historyAdapter = HistoryAdapter()
        binding.rvHistory.layoutManager = LinearLayoutManager(this)
        binding.rvHistory.adapter = historyAdapter
    }

    private fun setupNavigation() {
        val tabs = listOf(binding.tabDrop, binding.tabClipboard, binding.tabHistory)
        val titles = listOf("QuickDrop", "Clipboard", "Lịch sử")

        binding.liquidTabBar.setTabs(
            listOf(
                LiquidTabBar.TabSpec("Truyền tệp", R.drawable.ic_tab_drop),
                LiquidTabBar.TabSpec("Clipboard", R.drawable.ic_tab_clip),
                LiquidTabBar.TabSpec("Lịch sử", R.drawable.ic_tab_history)
            )
        ) { idx ->
            binding.tvScreenTitle.apply {
                if (text != titles[idx]) {
                    alpha = 0f
                    translationX = -8f
                    text = titles[idx]
                    animate().alpha(1f).translationX(0f).setDuration(220L).start()
                }
            }
            tabs.forEachIndexed { i, v ->
                if (i == idx) {
                    if (v.visibility != View.VISIBLE) {
                        v.visibility = View.VISIBLE
                        v.alpha = 0f
                        v.translationY = 16f
                        v.animate().alpha(1f).translationY(0f).setDuration(240L).start()
                    }
                } else {
                    v.visibility = View.GONE
                }
            }
        }
    }

    private fun setupActions() {
        binding.btnToggleServer.setOnClickListener {
            if (TransferStore.isServerRunning) stopLanServer() else startLanServer()
        }
        binding.btnPickFiles.setOnClickListener {
            pickFilesLauncher.launch(arrayOf("*/*"))
        }
        binding.tvServerUrl.setOnClickListener {
            copyToPhoneClipboard(TransferStore.serverUrl(false))
            toast("Đã sao chép địa chỉ LAN!")
        }
        binding.tvServerPin.setOnClickListener {
            TransferStore.regeneratePin()
            toast("Đã tạo mã PIN mới: ${TransferStore.sessionPin}")
        }
        binding.btnSendClipText.setOnClickListener {
            val txt = binding.etClipComposer.text.toString().trim()
            if (txt.isEmpty()) {
                toast("Hãy nhập nội dung cần gửi")
                return@setOnClickListener
            }
            TransferStore.addClipboard(txt, fromRemote = false)
            binding.etClipComposer.setText("")
            toast("Đã đồng bộ sang trình duyệt PC/iPhone!")
        }
        binding.btnPasteFromPhone.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (clip.isBlank()) {
                toast("Clipboard điện thoại đang trống")
            } else {
                TransferStore.addClipboard(clip, fromRemote = false)
                toast("Đã gửi Clipboard điện thoại sang PC/iPhone!")
            }
        }
    }

    private fun startLanServer() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startLanServerInternal()
        }
    }

    private fun startLanServerInternal() {
        TransferStore.currentIp = NetworkUtils.getLocalLanIp()
        val intent = Intent(this, LanServerService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopLanServer() {
        val intent = Intent(this, LanServerService::class.java).apply {
            action = LanServerService.ACTION_STOP
        }
        startService(intent)
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (uri != null) {
                    addSharedUri(uri)
                    if (!TransferStore.isServerRunning) startLanServer()
                } else if (!text.isNullOrBlank()) {
                    TransferStore.addClipboard(text, fromRemote = false)
                    binding.liquidTabBar.selectTab(1, animate = false)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    uris.forEach { addSharedUri(it) }
                    if (!TransferStore.isServerRunning) startLanServer()
                }
            }
        }
    }

    private fun addSharedUri(uri: Uri) {
        var name = "QuickDrop_File"
        var size = 0L
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nIdx >= 0) name = c.getString(nIdx) ?: name
                    if (sIdx >= 0) size = c.getLong(sIdx)
                }
            }
        } catch (_: Exception) {
        }
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        TransferStore.addSharedFile(SharedFileItem(uri = uri, name = name, sizeBytes = size, mimeType = mime))
    }

    private fun renderState() {
        val running = TransferStore.isServerRunning
        binding.tvServerBadge.text = if (running) "● Đang phát" else "● Đã tắt"
        binding.tvServerBadge.setBackgroundResource(if (running) R.drawable.pill_status_on else R.drawable.pill_status_off)
        binding.tvServerBadge.setTextColor(
            ContextCompat.getColor(this, if (running) R.color.accent_emerald else R.color.text_secondary)
        )

        binding.btnToggleServer.text = if (running) "Dừng Server" else "Bật Server LAN"
        binding.btnToggleServer.setBackgroundResource(if (running) R.drawable.pill_danger else R.drawable.pill_primary)

        val urlDisplay = TransferStore.serverUrl(includePin = false)
        val urlQr = TransferStore.serverUrl(includePin = true)
        binding.tvServerUrl.text = urlDisplay
        binding.tvServerPin.text = "Mã PIN phiên: ${TransferStore.sessionPin}  •  Chạm để đổi"
        binding.tvLiveStatus.text = TransferStore.liveStatusText
        binding.ivQrCode.setImageBitmap(NetworkUtils.generateQrBitmap(urlQr, 480))

        binding.tvSharedHeader.text = "TỆP ĐANG CHIA SẺ SANG PC / IPHONE (${TransferStore.sharedFiles.size})"
        sharedAdapter.notifyDataSetChanged()
        clipAdapter.notifyDataSetChanged()
        historyAdapter.notifyDataSetChanged()
    }

    private fun copyToPhoneClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("QuickDrop", text))
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ==================== ADAPTERS ====================

    private inner class SharedFilesAdapter : RecyclerView.Adapter<SharedFilesAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvName: TextView = v.findViewById(R.id.tvFileName)
            val tvMeta: TextView = v.findViewById(R.id.tvFileMeta)
            val btnAction: TextView = v.findViewById(R.id.btnFileAction)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_file_row, p, false))
        override fun getItemCount() = TransferStore.sharedFiles.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val item = TransferStore.sharedFiles[pos]
            h.tvName.text = item.name
            h.tvMeta.text = NetworkUtils.formatBytes(item.sizeBytes)
            h.btnAction.text = "Gỡ"
            h.btnAction.setOnClickListener { TransferStore.removeSharedFile(item.id) }
        }
    }

    private inner class ClipboardAdapter : RecyclerView.Adapter<ClipboardAdapter.VH>() {
        private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvSource: TextView = v.findViewById(R.id.tvClipSource)
            val tvBody: TextView = v.findViewById(R.id.tvClipBody)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_clip_row, p, false))
        override fun getItemCount() = TransferStore.clipboardItems.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val c = TransferStore.clipboardItems[pos]
            h.tvSource.text = (if (c.fromRemote) "💻 Từ PC / iPhone" else "📱 Từ Điện thoại") + " • " + fmt.format(Date(c.timestampMs))
            h.tvBody.text = c.text
            h.itemView.setOnClickListener {
                copyToPhoneClipboard(c.text)
                toast("Đã sao chép vào Clipboard!")
            }
        }
    }

    private inner class HistoryAdapter : RecyclerView.Adapter<HistoryAdapter.VH>() {
        private val fmt = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvName: TextView = v.findViewById(R.id.tvFileName)
            val tvMeta: TextView = v.findViewById(R.id.tvFileMeta)
            val btnSave: TextView = v.findViewById(R.id.btnFileSave)
            val btnAction: TextView = v.findViewById(R.id.btnFileAction)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_file_row, p, false))
        override fun getItemCount() = TransferStore.history.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val rec = TransferStore.history[pos]
            h.tvName.text = (if (rec.incoming) "📥 " else "📤 ") + rec.name
            h.tvMeta.text = "${NetworkUtils.formatBytes(rec.sizeBytes)} • ${fmt.format(Date(rec.timestampMs))}"
            h.btnSave.visibility = if (rec.incoming && rec.savedUri != null) View.VISIBLE else View.GONE
            h.btnSave.setOnClickListener {
                val uri = rec.savedUri ?: return@setOnClickListener
                pendingSaveUri = uri
                saveReceivedLauncher.launch(rec.name)
            }
            h.btnAction.text = "Mở"
            h.btnAction.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ios_blue))
            h.btnAction.setOnClickListener {
                val uri = rec.savedUri ?: return@setOnClickListener
                try {
                    val open = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(open)
                } catch (_: Exception) {
                    toast("Không có app mở định dạng tệp này")
                }
            }
        }
    }
}
