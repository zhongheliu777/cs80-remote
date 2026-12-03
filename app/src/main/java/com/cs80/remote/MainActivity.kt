package com.cs80.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.view.inputmethod.InputMethodManager
import android.view.WindowManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MainActivity : Activity() {

    private lateinit var etHost: AutoCompleteTextView
    private lateinit var hostAdapter: ArrayAdapter<String>
    private val hostHistory = ArrayList<String>()
    private lateinit var tvStatus: TextView
    private lateinit var tvNetHint: TextView
    // HOTSPOT_DYNAMIC_PATCH: 从盒子读取的实时热点配置
    private var hotspotSsid = "CS80"   // 实际 SSID 从盒子 /api/net 读取，不内置设备专属值
    private var hotspotPsk = ""
    private var hotspotIp = "10.42.0.1"
    private lateinit var tvBright: TextView
    private lateinit var tvInterval: TextView
    private lateinit var tvPhotos: TextView
    private lateinit var tvPhotoSel: TextView
    private lateinit var tvMusic: TextView
    private lateinit var tvNowPlaying: TextView
    private lateinit var musicList: LinearLayout
    private lateinit var sbBright: SeekBar
    private lateinit var sbVolume: SeekBar
    private lateinit var tvVolume: TextView
    private lateinit var sbInterval: SeekBar
    private lateinit var photosRow: LinearLayout
    private lateinit var etCity: EditText
    private lateinit var etSymbols: EditText
    private lateinit var tvData: TextView

    private val ui = Handler(Looper.getMainLooper())
    private var host = ""
    private var online = false
    private var lastPhotoNames: List<String> = emptyList()
    // PHOTO_THUMB_CACHE: 缩略图缓存。上传/删除只动变化的图，不再全量重拉原图
    // 用 ConcurrentHashMap：loadPhotos(主线程) 与 loadThumb(工作线程) 并发访问
    private val photoThumbCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>()
    private var lastMusicNames: List<String> = emptyList()
    // AUDIT_FIX: name -> 后端真实 path，替代硬编码 /root/Music/
    private val musicPaths = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var lastPlayedName = ""
    private var musicExpanded = false
    private var volumeSetByUser = false   // 用户调过音量后，别让 status 的旧值覆盖滑杆
    private var suppressSeek = false

    private val poll = object : Runnable {
        override fun run() {
            if (host.isNotEmpty()) refreshStatus()
            ui.postDelayed(this, 2500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etHost = findViewById(R.id.etHost)
        tvStatus = findViewById(R.id.tvStatus)
        tvNetHint = findViewById(R.id.tvNetHint)
        tvBright = findViewById(R.id.tvBright)
        tvInterval = findViewById(R.id.tvInterval)
        tvPhotos = findViewById(R.id.tvPhotos)
        tvPhotoSel = findViewById(R.id.tvPhotoSel)
        tvMusic = findViewById(R.id.tvMusic)
        tvNowPlaying = findViewById(R.id.tvNowPlaying)
        musicList = findViewById(R.id.musicList)
        sbBright = findViewById(R.id.sbBright)
        sbVolume = findViewById(R.id.sbVolume)
        tvVolume = findViewById(R.id.tvVolume)
        sbInterval = findViewById(R.id.sbInterval)
        photosRow = findViewById(R.id.photosRow)
        etCity = findViewById(R.id.etCity)
        etSymbols = findViewById(R.id.etSymbols)
        tvData = findViewById(R.id.tvData)

        // IP_HISTORY_PATCH: 打开 App 不弹输入法
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        etHost.clearFocus()

        val sp = getSharedPreferences("cs80", Context.MODE_PRIVATE)
        host = sp.getString("host", "") ?: ""
        etHost.setText(host)
        // IP_HISTORY_PATCH: 历史 IP 下拉（点开即弹出，长按删除）
        loadHostHistory()
        setupHostDropdown()

        findViewById<Button>(R.id.btnConnect).setOnClickListener { connect() }
        findViewById<Button>(R.id.btnPhotos).setOnClickListener { setMode("photos") }
        findViewById<Button>(R.id.btnClock).setOnClickListener { setMode("clock") }
        findViewById<Button>(R.id.btnBoard).setOnClickListener { setMode("board") }
        findViewById<Button>(R.id.btnOff).setOnClickListener { setMode("off") }
        findViewById<Button>(R.id.btnSleep).setOnClickListener { control("sleep") }
        findViewById<Button>(R.id.btnWake).setOnClickListener { control("wake") }
        findViewById<Button>(R.id.btnUpload).setOnClickListener { pickPhotos() }
        findViewById<Button>(R.id.btnPhotoSelect).setOnClickListener { showPhotoSelect() }
        findViewById<Button>(R.id.btnUploadMusic).setOnClickListener { pickMusic() }
        findViewById<Button>(R.id.btnToggleMusic).setOnClickListener {
            musicExpanded = !musicExpanded
            musicList.visibility = if (musicExpanded) View.VISIBLE else View.GONE
            (it as Button).text = if (musicExpanded) "收起" else "展开"
        }
        findViewById<Button>(R.id.btnPrev).setOnClickListener { pcmAction("prev", "上一首") }
        findViewById<Button>(R.id.btnNext).setOnClickListener { pcmAction("next", "下一首") }
        findViewById<Button>(R.id.btnStop).setOnClickListener { pcmAction("stop", "已停止") }
        findViewById<Button>(R.id.btnPlayPause).setOnClickListener { togglePlayPause() }
        findViewById<Button>(R.id.btnSaveCfg).setOnClickListener { saveConfig() }
        // DIRECT_PATCH: 一键填盒子热点地址（热点名/密码由 fetchHotspotInfo 动态读取）
        findViewById<Button>(R.id.btnDirect).setOnClickListener {
            etHost.setText(hotspotIp)
            etHost.clearFocus()
            tvStatus.text = "已填入 $hotspotIp（直连盒子）\n" +
                (if (hotspotPsk.isEmpty())
                    "先连盒子热点，再点「连接」。连上盒子后会自动读取热点信息。"
                else
                    "先在手机 WiFi 里连「$hotspotSsid」，密码 $hotspotPsk；\n连上后再点「连接」。") +
                "\n若家里 WiFi 断开，盒子会自动开热点。"
        }
        // DESKTOP_PATCH: 用 WebView 打开盒子桌面（noVNC/6080）
        findViewById<Button>(R.id.btnDesktop).setOnClickListener {
            if (host.isEmpty()) { toast("先点连接"); return@setOnClickListener }
            val ip = host.substringBeforeLast(':')   // host 形如 192.168.1.10:8787
            val url = "http://$ip:6080/vnc.html"
            val it2 = Intent(this, EditorActivity::class.java)
            it2.putExtra("url", url)
            startActivity(it2)
        }
        // WIFI_SETTINGS_PATCH: 直接打开盒子的网络设置弹窗（?net=1），不用进编辑器
        findViewById<Button>(R.id.btnWifi).setOnClickListener {
            if (host.isEmpty()) { toast("先点连接"); return@setOnClickListener }
            val it2 = Intent(this, EditorActivity::class.java)
            it2.putExtra("url", "http://$host/?net=1")
            startActivity(it2)
        }
        // POWER_ACTION_PATCH: 重启/关机盒子（带确认，防误触）
        findViewById<Button>(R.id.btnReboot).setOnClickListener { confirmPowerAction("reboot") }
        findViewById<Button>(R.id.btnShutdown).setOnClickListener { confirmPowerAction("shutdown") }
        findViewById<Button>(R.id.btnEditLayout).setOnClickListener {
            if (host.isEmpty()) {
                toast("先点连接")
            } else {
                val it = Intent(this, EditorActivity::class.java)
                it.putExtra("url", "http://$host/")
                startActivity(it)
            }
        }

        sbBright.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = (p + 1) * 5
                tvBright.text = "亮度 $v"
                if (fromUser && !suppressSeek) {
                    Thread { httpPost("/api/control", """{"cmd":"brightness","value":$v}""") }.start()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        sbInterval.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val secs = p + 3
                tvInterval.text = "换图间隔 $secs 秒"
                if (fromUser && !suppressSeek) {
                    Thread { httpPost("/api/interval", """{"seconds":$secs}""") }.start()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        sbVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p * 5
                tvVolume.text = "音量 $v"
                if (fromUser && !suppressSeek) {
                    volumeSetByUser = true
                    // 同 web 端：只记偏好，播放中下一首生效（固件不支持流中改音量）
                    Thread { httpPost("/api/pcm", """{"action":"volume","value":$v}""") }.start()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        if (host.isNotEmpty()) {
            tvStatus.text = "正在连接 $host …"
            connect()
        }
        ui.postDelayed(poll, 1000)
    }

    override fun onDestroy() {
        ui.removeCallbacks(poll)
        super.onDestroy()
    }

    // ---------------- 连接 ----------------

    // IP_HISTORY_FIX: 重建下拉。关键：自定义 Filter 返回全部历史（不过滤），
    // 否则 AutoCompleteTextView 会缓存过滤结果，删除后 notifyDataSetChanged 无效、
    // 点击时 position 与数据错位导致选不中。
    private fun setupHostDropdown() {
        hostAdapter = object : ArrayAdapter<String>(this, android.R.layout.simple_dropdown_item_1line, hostHistory) {
            override fun getFilter(): android.widget.Filter = object : android.widget.Filter() {
                override fun performFiltering(constraint: CharSequence?): FilterResults {
                    val snapshot = ArrayList(hostHistory)   // 取最新快照
                    return FilterResults().apply { values = snapshot; count = snapshot.size }
                }
                override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                    notifyDataSetChanged()
                }
            }
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                // IP_HISTORY_FIX2: 直接给 item view 设点击，绕开 AutoCompleteTextView
                // 的 onItemClick（它会和 etHost 的 onClick 打架，导致点了不填入）。
                v.setOnClickListener {
                    val ip = getItem(position) ?: return@setOnClickListener
                    etHost.setText(ip)
                    etHost.dismissDropDown()
                    hideKeyboard()
                }
                v.setOnLongClickListener {
                    val ip = getItem(position) ?: return@setOnLongClickListener false
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("删除历史地址？")
                        .setMessage(ip)
                        .setPositiveButton("删除") { _, _ ->
                            hostHistory.remove(ip)
                            saveHostHistory()
                            setupHostDropdown()   // 重建，立即生效
                            etHost.dismissDropDown()
                            toast("已删除：$ip")
                        }
                        .setNegativeButton("取消", null)
                        .show()
                    true
                }
                return v
            }
        }
        etHost.setAdapter(hostAdapter)
        // IP_HISTORY_FIX2: 获得焦点时弹下拉，不用 onClick（ onClick 会和 item 点击冲突）
        etHost.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && hostHistory.isNotEmpty()) etHost.showDropDown()
        }
    }

    // IP_HISTORY_PATCH: 历史地址存取（JSON 数组）
    private fun loadHostHistory() {
        hostHistory.clear()
        val raw = getSharedPreferences("cs80", Context.MODE_PRIVATE)
            .getString("hostHistory", "") ?: ""
        if (raw.isBlank()) return
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.isNotBlank() && !hostHistory.contains(s)) hostHistory.add(s)
            }
        } catch (_: Exception) {
            // 兼容老版本：只有一个 host 字符串
            val old = getSharedPreferences("cs80", Context.MODE_PRIVATE)
                .getString("host", "") ?: ""
            if (old.isNotBlank()) hostHistory.add(old)
        }
    }

    private fun saveHostHistory() {
        val arr = org.json.JSONArray()
        for (h in hostHistory) arr.put(h)
        getSharedPreferences("cs80", Context.MODE_PRIVATE).edit()
            .putString("hostHistory", arr.toString()).apply()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etHost.windowToken, 0)
        etHost.clearFocus()
    }

    private fun normalize(input: String): String {
        var h = input.trim()
        h = h.removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (h.isEmpty()) return ""
        if (!h.contains(':')) h = "$h:8787"
        return h
    }

    private fun connect() {
        val h = normalize(etHost.text.toString())
        if (h.isEmpty()) {
            toast("先填盒子地址")
            return
        }
        host = h
        val sp = getSharedPreferences("cs80", Context.MODE_PRIVATE)
        sp.edit().putString("host", h).apply()
        // IP_HISTORY_PATCH: 自动保存历史（最新在前，去重，最多8条）
        hostHistory.remove(h)
        hostHistory.add(0, h)
        while (hostHistory.size > 8) hostHistory.removeAt(hostHistory.size - 1)
        saveHostHistory()
        setupHostDropdown()   // IP_HISTORY_FIX: 重建 adapter，避免 Filter 缓存
        hideKeyboard()
        tvStatus.text = "正在连接 $h …"
        Thread {
            val r = httpGet("/api/ping")
            runOnUiThread {
                if (r != null) {
                    online = true
                    toast("已连上")
                    refreshStatus()
                    loadConfig()
                    fetchHotspotInfo()   // HOTSPOT_DYNAMIC_PATCH: 拉当前热点配置
                } else {
                    online = false
                    tvStatus.text = "连不上 $h\n检查：盒子是否开机、手机与盒子是否同一 Wi-Fi、端口 8787 是否被拦"
                }
            }
        }.start()
    }

    // HOTSPOT_DYNAMIC_PATCH: 连上后从盒子读取热点配置，更新界面说明（密码改了也能跟着变）
    private fun fetchHotspotInfo() {
        Thread {
            val r = httpGet("/api/net")
            runOnUiThread {
                if (r == null) return@runOnUiThread
                try {
                    val d = JSONObject(r)
                    val ssid = d.optString("hotspot_ssid", "")
                    val psk = d.optString("hotspot_psk", "")
                    val ip = d.optString("ap_ip", "10.42.0.1")
                    if (ssid.isNotEmpty()) hotspotSsid = ssid
                    if (psk.isNotEmpty()) hotspotPsk = psk
                    if (ip.isNotEmpty()) hotspotIp = ip
                    tvNetHint.text = "直连说明：手机连盒子 WiFi「$hotspotSsid」，密码 $hotspotPsk；\n" +
                        "然后点上面按钮自动填地址 $hotspotIp。若家里 WiFi 断开，盒子会自动开热点。"
                } catch (_: Exception) {
                    // 老版本盒子没有 hotspot_* 字段：保留默认说明
                }
            }
        }.start()
    }

    // ---------------- 状态 ----------------

    private fun refreshStatus() {
        Thread {
            val s = httpGet("/api/status") ?: run {
                runOnUiThread { online = false; tvStatus.text = "连不上 $host" }
                return@Thread
            }
            try {
                val o = JSONObject(s)
                online = true
                val conn = o.optBoolean("connected", false)
                val mode = o.optString("mode", "photos")
                val asleep = o.optBoolean("asleep", false)
                val bright = o.optInt("brightness", 100)
                val interval = o.optInt("interval", 30)
                val frames = o.optLong("frames", 0)
                val current = o.optString("current", "")
                val err = o.optString("error", "")
                var photoSelLabel = "全部循环"
                try {
                    val ps = httpGet("/api/photosel")
                    if (ps != null) {
                        val po = JSONObject(ps)
                        if (po.optString("mode") == "pick") {
                            val na = po.optJSONArray("names")
                            val n = na?.length() ?: 0
                            photoSelLabel = if (n == 1) "定屏：${na!!.optString(0)}" else "循环 $n 张"
                        }
                    }
                } catch (_: Exception) {
                }
                val pcm = o.optJSONObject("pcm")
                val pcmPlaying = pcm?.optBoolean("playing", false) ?: false
                val pcmFile = pcm?.optString("file", "") ?: ""
                val pcmVol = pcm?.optInt("volume", 20) ?: 20
                val nowText = if (pcmPlaying && pcmFile.isNotEmpty()) "♪ $pcmFile" else "未在播放"
                val modeName = when (mode) {
                    "clock" -> "时钟"
                    "photos" -> "相册"
                    "board" -> "信息板"
                    else -> "关屏"
                }
                val sb = StringBuilder()
                sb.append(if (conn) "设备已连接" else "设备未连接")
                sb.append("　·　画面：").append(modeName)
                if (asleep) sb.append("（待机）")
                sb.append("\n已推 ").append(frames).append(" 帧　·　亮度 ").append(bright)
                if (current.isNotEmpty()) sb.append("\n正在显示：").append(current)
                if (err.isNotEmpty()) sb.append("\n提示：").append(err)
                runOnUiThread {
                    tvStatus.text = sb.toString()
                    tvPhotoSel.text = photoSelLabel
                    tvNowPlaying.text = nowText
                    suppressSeek = true
                    sbBright.progress = (bright / 5 - 1).coerceIn(0, 19)
                    tvBright.text = "亮度 $bright"
                    sbInterval.progress = (interval - 3).coerceIn(0, 117)
                    tvInterval.text = "换图间隔 $interval 秒"
                    if (!volumeSetByUser) {
                        sbVolume.progress = (pcmVol / 5).coerceIn(0, 20)
                        tvVolume.text = "音量 $pcmVol"
                    }
                    suppressSeek = false
                }
                loadPhotos()
                loadMusic()
                loadData()
            } catch (_: Exception) {
            }
        }.start()
    }

    // ---------------- 天气 / 行情 ----------------

    private fun loadData() {
        val s = httpGet("/api/data") ?: return
        try {
            val o = JSONObject(s)
            val sb = SpannableStringBuilder()
            val w = o.optJSONObject("weather")
            if (w != null && !w.isNull("temp")) {
                val city = w.optString("city", o.optString("city", ""))
                sb.append("$city　${Math.round(w.optDouble("temp"))}°　${wxWord(w.optInt("code", -1))}")
                if (!w.isNull("humidity")) sb.append("　·　湿度 ${Math.round(w.optDouble("humidity"))}%")
                if (!w.isNull("low") && !w.isNull("high")) {
                    sb.append("　").append(Math.round(w.optDouble("low")).toString()).append("° ~ ")
                        .append(Math.round(w.optDouble("high")).toString()).append("°")
                }
                if (w.optString("error").isNotEmpty()) sb.append("　(旧数据)")
            } else {
                sb.append(w?.optString("error")?.takeIf { it.isNotEmpty() } ?: "天气暂无数据")
            }

            val arr = o.optJSONArray("quotes")
            if (arr != null && arr.length() > 0) {
                for (i in 0 until arr.length()) {
                    val q = arr.getJSONObject(i)
                    sb.append("\n\n")
                    sb.append(q.optString("name")).append("　")
                    if (q.isNull("price")) sb.append("—") else sb.append(String.format("%.2f", q.optDouble("price")))
                    sb.append("　")
                    if (!q.isNull("pct")) {
                        val pct = q.optDouble("pct")
                        val st = sb.length
                        sb.append(String.format("%+.2f%%", pct))
                        sb.setSpan(
                            ForegroundColorSpan(if (pct >= 0) 0xFFEF6F6F.toInt() else 0xFF5FC98D.toInt()),
                            st, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }
            runOnUiThread { tvData.text = sb }
        } catch (_: Exception) {
        }
    }

    private fun wxWord(code: Int): String = when {
        code == 0 -> "晴"
        code in 1..2 -> "多云"
        code == 3 -> "阴"
        code == 45 || code == 48 -> "有雾"
        code in 51..57 -> "毛毛雨"
        code in 61..67 || code in 80..82 -> "雨"
        code in 71..77 || code == 85 || code == 86 -> "雪"
        code >= 95 -> "雷暴"
        code < 0 -> "—"
        else -> "阴"
    }

    private fun loadConfig() {
        Thread {
            val s = httpGet("/api/config") ?: return@Thread
            try {
                val o = JSONObject(s)
                runOnUiThread {
                    if (etCity.text.isEmpty()) etCity.setText(o.optString("city"))
                    if (etSymbols.text.isEmpty()) etSymbols.setText(o.optString("symbols"))
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun saveConfig() {
        val body = JSONObject()
            .put("city", etCity.text.toString().trim())
            .put("symbols", etSymbols.text.toString().trim())
            .toString()
        Thread {
            val r = httpPost("/api/config", body)
            runOnUiThread { toast(if (r != null) "已保存，盒子马上刷新" else "保存失败") }
            refreshStatus()
        }.start()
    }

    // ---------------- 照片 ----------------

    private fun loadPhotos() {
        val s = httpGet("/api/photos") ?: return
        try {
            val o = JSONObject(s)
            val arr = o.optJSONArray("photos") ?: return
            val names = ArrayList<String>()
            for (i in 0 until arr.length()) names.add(arr.getJSONObject(i).optString("name"))
            if (names == lastPhotoNames) return
            lastPhotoNames = names
            // PHOTO_THUMB_CACHE: 清掉已删除图片的缓存，保留其余（上传/删除不再全量重拉）
            val alive = names.toSet()
            val dead = photoThumbCache.keys - alive
            for (k in dead) photoThumbCache.remove(k)
            runOnUiThread {
                tvPhotos.text = "相册（${names.size} 张）"
                photosRow.removeAllViews()
                for (n in names) addThumb(n)
            }
        } catch (_: Exception) {
        }
    }

    private fun addThumb(name: String) {
        val ctx = this
        val iv = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(160)).apply { marginEnd = dp(8) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#14161B"))
            contentDescription = name
            setOnClickListener { showPhotoPreview(name) }
            setOnLongClickListener {
                AlertDialog.Builder(ctx)
                    .setMessage("删除「$name」？")
                    .setPositiveButton("删除") { _, _ ->
                        Thread {
                            httpDelete("/api/photos?name=" + URLEncoder.encode(name, "UTF-8"))
                            lastPhotoNames = emptyList()
                            loadPhotos()
                        }.start()
                    }
                    .setNegativeButton("取消", null)
                    .show()
                true
            }
        }
        photosRow.addView(iv)
        // PHOTO_THUMB_CACHE: 命中缓存直接显示，不下载
        photoThumbCache[name]?.let { iv.setImageBitmap(it) } ?: loadThumb(iv, name)
    }

    private fun loadThumb(iv: ImageView, name: String) {
        Thread {
            try {
                // PHOTO_THUMB_CACHE: thumb=1 拉后端压缩缩略图（~2KB），不再传原图
                val u = URL("http://$host/api/photo?thumb=1&name=" + URLEncoder.encode(name, "UTF-8"))
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 10000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@Thread
                photoThumbCache[name] = bmp
                runOnUiThread { iv.setImageBitmap(bmp) }
            } catch (_: Exception) {
            }
        }.start()
    }

    /** 点击缩略图：弹出全屏大图预览（加载原始分辨率，不压缩） */
    private fun showPhotoPreview(name: String) {
        val ctx = this
        Thread {
            try {
                val u = URL("http://$host/api/photo?name=" + URLEncoder.encode(name, "UTF-8"))
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 15000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                runOnUiThread {
                    // AUDIT3_LIFECYCLE: 下载期间 Activity 可能已销毁，弹窗会崩溃
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (bmp == null) { toast("图片加载失败"); return@runOnUiThread }
                    val big = ImageView(ctx).apply {
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(bmp)
                    }
                    AlertDialog.Builder(ctx)
                        .setTitle(name)
                        .setView(big)
                        .setPositiveButton("关闭", null)
                        .show()
                }
            } catch (_: Exception) {
                runOnUiThread { toast("图片加载失败") }
            }
        }.start()
    }

    /** 选照片弹窗里的缩略图：走服务端 thumb=1，不拉原图（38 张并发拉原图会很慢）。 */
    private fun loadSelectThumb(iv: ImageView, name: String) {
        Thread {
            try {
                val u = URL("http://$host/api/photo?thumb=1&name=" + URLEncoder.encode(name, "UTF-8"))
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 10000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                runOnUiThread {
                    if (bmp != null && !isFinishing && !isDestroyed) iv.setImageBitmap(bmp)
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    /** 选照片：勾 1 张定屏，勾多张循环，全部不勾 = 全部循环。 */
    private fun showPhotoSelect() {
        if (host.isEmpty()) { toast("先点连接"); return }
        Thread {
            val s = httpGet("/api/photosel")
            if (s == null) {
                runOnUiThread { toast("读取失败，检查连接") }
                return@Thread
            }
            try {
                val o = JSONObject(s)
                val pa = o.optJSONArray("photos") ?: JSONArray()
                val names = ArrayList<String>()
                for (i in 0 until pa.length()) names.add(pa.getString(i))
                if (names.isEmpty()) {
                    runOnUiThread { toast("还没有照片，先上传几张") }
                    return@Thread
                }
                val chosen = BooleanArray(names.size)
                val saved = o.optJSONArray("names") ?: JSONArray()
                for (i in 0 until saved.length()) {
                    val idx = names.indexOf(saved.optString(i))
                    if (idx >= 0) chosen[idx] = true
                }
                val isPick = o.optString("mode") == "pick"
                runOnUiThread {
                    val title = if (isPick)
                        "选照片（已选 ${chosen.count { it }} 张；只选 1 张=定屏）"
                    else "选照片（当前：全部循环）"
                    // 缩略图网格：原来只有文件名，根本分不清哪张是哪张
                    val scroll = ScrollView(this)
                    val container = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    var row: LinearLayout? = null
                    for ((i, name) in names.withIndex()) {
                        if (i % 3 == 0) {
                            row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT)
                            }
                            container.addView(row)
                        }
                        val cell = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            setPadding(4, 4, 4, 4)
                        }
                        val img = ImageView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, dp(92))
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setBackgroundColor(Color.parseColor("#14161B"))
                        }
                        val cb = CheckBox(this).apply {
                            text = name
                            textSize = 10f
                            isChecked = chosen[i]
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT)
                        }
                        cb.setOnCheckedChangeListener { _, v -> chosen[i] = v }
                        cell.addView(img)
                        cell.addView(cb)
                        row!!.addView(cell)
                        loadSelectThumb(img, name)
                    }
                    scroll.addView(container)
                    AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(scroll)
                        .setPositiveButton("保存并播放") { _, _ ->
                            val picked = names.filterIndexed { i, _ -> chosen[i] }
                            val body = if (picked.size == 1)
                                JSONObject().put("action", "freeze").put("name", picked[0])
                            else
                                JSONObject().put("action", "pick").put("names", JSONArray(picked))
                            body.put("apply", true)
                            Thread {
                                httpPost("/api/photosel", body.toString())
                                setMode("photos")
                                refreshStatus()
                            }.start()
                        }
                        .setNeutralButton("显示全部") { _, _ ->
                            Thread {
                                httpPost("/api/photosel", """{"action":"all","apply":true}""")
                                setMode("photos")
                                refreshStatus()
                            }.start()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            } catch (_: Exception) {
                runOnUiThread { toast("读取失败") }
            }
        }.start()
    }

    /**
     * 从 content:// URI 读真实文件名。
     * 华为/小米文件管理器的 URI 末段常常是数据库数字 ID（content://.../media/12345），
     * 直接 substringAfterLast('/') 就会把歌存成 12345.mp3 —— 必须查 DISPLAY_NAME。
     */
    private fun displayName(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: ""
            }
        } catch (_: Exception) {
        }
        if (name.isBlank()) {
            val seg = uri.toString().substringAfterLast('/', "")
            if (seg.isNotBlank() && seg.contains('.')) name = seg
        }
        return name.trim()
    }

    private fun pickPhotos() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(i, "选择照片"), 1001)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1002 && resultCode == RESULT_OK && data != null) {
            val uris = mutableListOf<Uri>()
            data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
                ?: data.data?.let { uris.add(it) }
            if (uris.isEmpty()) return
            toast("正在上传 ${uris.size} 首…")
            Thread {
                var ok = 0
                for ((idx, uri) in uris.withIndex()) {
                    try {
                        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                        // 用 DISPLAY_NAME 取原始文件名；URI 末段可能是数字 ID
                        var name = displayName(uri)
                        if (name.isEmpty() || !name.contains('.')) {
                            val mime = contentResolver.getType(uri) ?: "audio/mpeg"
                            val ext = when {
                                mime.contains("mpeg") || mime.contains("mp3") -> ".mp3"
                                mime.contains("wav") -> ".wav"
                                mime.contains("flac") -> ".flac"
                                mime.contains("m4a") || mime.contains("mp4") -> ".m4a"
                                mime.contains("ogg") -> ".ogg"
                                mime.contains("aac") -> ".aac"
                                mime.contains("wma") -> ".wma"
                                else -> ".mp3"
                            }
                            name = "music_${System.currentTimeMillis()}_$idx$ext"
                        }
                        val r = httpPost(
                            "/api/music?name=" + URLEncoder.encode(name, "UTF-8"),
                            bytes, "application/octet-stream"
                        )
                        if (r != null) ok++
                    } catch (_: Exception) {
                    }
                }
                lastMusicNames = emptyList()
                loadMusic()
                runOnUiThread { toast("上传完成：$ok/${uris.size}") }
            }.start()
            return
        }
        if (requestCode != 1001 || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
            ?: data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        toast("正在上传 ${uris.size} 张…")
        Thread {
            var ok = 0
            for ((idx, uri) in uris.withIndex()) {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    // 按真实 MIME 命名：硬编码 .jpg 会让 PNG 内容被 ffmpeg 按 JPEG 解码而失败
                    val mime = contentResolver.getType(uri) ?: "image/jpeg"
                    val ext = when {
                        mime.contains("png") -> ".png"
                        mime.contains("webp") -> ".webp"
                        mime.contains("gif") -> ".gif"
                        mime.contains("bmp") -> ".bmp"
                        else -> ".jpg"
                    }
                    val name = "p_${System.currentTimeMillis()}_$idx$ext"
                    val r = httpPost(
                        "/api/photos?name=" + URLEncoder.encode(name, "UTF-8"),
                        bytes, mime
                    )
                    if (r != null) ok++
                } catch (_: Exception) {
                }
            }
            lastPhotoNames = emptyList()
            loadPhotos()
            runOnUiThread { toast("上传完成：$ok/${uris.size}") }
        }.start()
    }

    // ---------------- 音乐 ----------------

    private fun loadMusic() {
        val s = httpGet("/api/music") ?: return
        try {
            val arr = JSONObject(s).optJSONArray("music") ?: return
            val names = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("name")
                names.add(n)
                // AUDIT_FIX: 记录后端返回的真实路径
                val p = o.optString("path")
                if (n.isNotEmpty() && p.isNotEmpty()) musicPaths[n] = p
            }
            if (names == lastMusicNames) return
            lastMusicNames = names
            runOnUiThread {
                tvMusic.text = "音乐（${names.size} 首）"
                musicList.removeAllViews()
                for (n in names) addMusicRow(n)
            }
        } catch (_: Exception) {
        }
    }

    private fun addMusicRow(name: String) {
        val ctx = this
        val row = TextView(ctx).apply {
            text = "♪  $name"
            textSize = 15f
            setTextColor(Color.parseColor("#DCC69C"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#14161B"))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(6)
            layoutParams = lp
            setOnClickListener { playMusic(name) }
            setOnLongClickListener {
                AlertDialog.Builder(ctx)
                    .setTitle("「$name」")
                    .setItems(arrayOf("播放", "重新匹配歌词", "删除")) { _, which ->
                        when (which) {
                            0 -> playMusic(name)
                            1 -> rematchLyric(name)
                            2 -> AlertDialog.Builder(ctx)
                                .setMessage("删除音乐「$name」？")
                                .setPositiveButton("删除") { _, _ ->
                                    Thread {
                                        httpDelete("/api/music?name=" + URLEncoder.encode(name, "UTF-8"))
                                        lastMusicNames = emptyList()
                                        loadMusic()
                                    }.start()
                                }
                                .setNegativeButton("取消", null)
                                .show()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
                true
            }
        }
        musicList.addView(row)
    }

    private fun playMusic(name: String) {
        lastPlayedName = name
        // AUDIT_FIX: 用后端返回的 path，不再硬编码 /root/Music/（host 可能非 root 运行）
        val path = musicPaths[name] ?: ("/root/Music/" + name)
        val body = JSONObject().put("action", "play").put("path", path).toString()
        Thread {
            val r = httpPost("/api/pcm", body)
            // AUDIT_FIX: 检查响应 ok，不再只判非 null（404/400 也有 body）
            val ok = try { r != null && JSONObject(r).optBoolean("ok") } catch (_: Exception) { false }
            runOnUiThread {
                toast(if (ok) "正在播放：$name" else "播放失败，检查连接")
            }
        }.start()
    }

    /** POWER_ACTION_PATCH: 重启/关机盒子，带二次确认 */
    private fun confirmPowerAction(action: String) {
        if (host.isEmpty()) { toast("先点连接"); return }
        val label = if (action == "reboot") "重启" else "关机"
        AlertDialog.Builder(this)
            .setTitle("确认${label}盒子？")
            .setMessage(if (action == "reboot")
                "音乐和画面会中断，约 1 分钟后恢复。"
            else
                "盒子将关机，之后需物理开机才能恢复。")
            .setPositiveButton(label) { _, _ ->
                Thread {
                    httpPost("/api/power/action", """{"action":"$action"}""")
                    runOnUiThread { toast("${label} 指令已发出") }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 通用播放控制：prev / next / stop */
    private fun pcmAction(action: String, label: String) {
        Thread {
            val r = httpPost("/api/pcm", """{"action":"$action"}""")
            runOnUiThread {
                toast(if (r != null) label else "操作失败，检查连接")
                refreshStatus()
            }
        }.start()
    }

    /** 播放/暂停：host 无 pause，播着就 stop，停着就重播上次曲目 */
    private fun togglePlayPause() {
        Thread {
            val st = httpGet("/api/status")
            val playing = try {
                JSONObject(st ?: "{}").optJSONObject("pcm")?.optBoolean("playing", false) ?: false
            } catch (_: Exception) { false }
            if (playing) {
                httpPost("/api/pcm", """{"action":"stop"}""")
                runOnUiThread { toast("已暂停"); refreshStatus() }
            } else {
                val name = lastPlayedName.ifEmpty { lastMusicNames.firstOrNull() ?: "" }
                if (name.isEmpty()) runOnUiThread { toast("先点一首歌播放") }
                else playMusic(name)
            }
        }.start()
    }

    /** 只重新匹配这一首歌的歌词：先切到这首歌，再清缓存重抓。 */
    private fun rematchLyric(name: String) {
        // AUDIT3_REMATCH: 用 playMusic 里记录的实际路径，不硬编码 /root/Music/
        val path = musicPaths[name] ?: ("/root/Music/" + name)
        Thread {
            val played = httpPost("/api/pcm", """{"action":"play","path":"$path"}""")
            // AUDIT3_REMATCH: httpPost 对 400/404 也返回 body，必须解析 ok 字段
            val playOk = played?.let {
                try { JSONObject(it).optBoolean("ok") } catch (_: Exception) { false }
            } ?: false
            if (!playOk) {
                runOnUiThread { toast("播放失败，检查音乐路径") }
                return@Thread
            }
            Thread.sleep(600) // 等 host 的 current 切到这首歌
            val r = httpPost("/api/lyric", """{"action":"rematch"}""")
            val rematchOk = r?.let {
                try { JSONObject(it).optBoolean("ok") } catch (_: Exception) { false }
            } ?: false
            runOnUiThread {
                toast(if (rematchOk) "已重新匹配「$name」歌词" else "重匹配失败，检查连接")
            }
        }.start()
    }

    private fun pickMusic() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(i, "选择音乐"), 1002)
    }

    // ---------------- 控制 ----------------

    private fun setMode(m: String) {
        val label = when (m) {
            "photos" -> "相册"; "clock" -> "时钟"; "board" -> "信息板"; else -> "关屏"
        }
        Thread {
            val r = httpPost("/api/mode", """{"mode":"$m"}""")
            runOnUiThread { toast(if (r != null) "已切到$label" else "切换失败，检查连接") }
            refreshStatus()
        }.start()
    }

    private fun control(cmd: String) {
        val label = when (cmd) { "sleep" -> "已待机"; "wake" -> "已唤醒"; else -> "已执行" }
        Thread {
            val r = httpPost("/api/control", """{"cmd":"$cmd"}""")
            runOnUiThread { toast(if (r != null) label else "失败，检查连接") }
            refreshStatus()
        }.start()
    }

    // ---------------- HTTP ----------------

    private fun httpGet(path: String): String? = try {
        val c = URL("http://$host$path").openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 12000
        val code = c.responseCode
        val s = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText()
        c.disconnect()
        s
    } catch (_: Exception) {
        null
    }

    private fun httpPost(path: String, json: String): String? =
        httpPost(path, json.toByteArray(Charsets.UTF_8), "application/json")

    private fun httpPost(path: String, body: ByteArray, mime: String): String? = try {
        val c = URL("http://$host$path").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 5000
        c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", mime)
        c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { it.write(body) }
        val code = c.responseCode
        val s = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText()
        c.disconnect()
        s
    } catch (_: Exception) {
        null
    }

    private fun httpDelete(path: String): String? = try {
        val c = URL("http://$host$path").openConnection() as HttpURLConnection
        c.requestMethod = "DELETE"
        c.connectTimeout = 4000
        c.readTimeout = 8000
        val code = c.responseCode
        val s = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText()
        c.disconnect()
        s
    } catch (_: Exception) {
        null
    }

    // ---------------- 工具 ----------------

    private fun toast(s: String) {
        runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
