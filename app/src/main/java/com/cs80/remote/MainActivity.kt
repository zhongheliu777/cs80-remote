package com.cs80.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MainActivity : Activity() {

    private lateinit var etHost: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvBright: TextView
    private lateinit var tvInterval: TextView
    private lateinit var tvPhotos: TextView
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
    private var lastMusicNames: List<String> = emptyList()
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
        tvBright = findViewById(R.id.tvBright)
        tvInterval = findViewById(R.id.tvInterval)
        tvPhotos = findViewById(R.id.tvPhotos)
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

        val sp = getSharedPreferences("cs80", Context.MODE_PRIVATE)
        host = sp.getString("host", "") ?: ""
        etHost.setText(host)

        findViewById<Button>(R.id.btnConnect).setOnClickListener { connect() }
        findViewById<Button>(R.id.btnPhotos).setOnClickListener { setMode("photos") }
        findViewById<Button>(R.id.btnClock).setOnClickListener { setMode("clock") }
        findViewById<Button>(R.id.btnBoard).setOnClickListener { setMode("board") }
        findViewById<Button>(R.id.btnOff).setOnClickListener { setMode("off") }
        findViewById<Button>(R.id.btnSleep).setOnClickListener { control("sleep") }
        findViewById<Button>(R.id.btnWake).setOnClickListener { control("wake") }
        findViewById<Button>(R.id.btnUpload).setOnClickListener { pickPhotos() }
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
        getSharedPreferences("cs80", Context.MODE_PRIVATE).edit().putString("host", h).apply()
        tvStatus.text = "正在连接 $h …"
        Thread {
            val r = httpGet("/api/ping")
            runOnUiThread {
                if (r != null) {
                    online = true
                    toast("已连上")
                    refreshStatus()
                    loadConfig()
                } else {
                    online = false
                    tvStatus.text = "连不上 $h\n检查：盒子是否开机、手机与盒子是否同一 Wi-Fi、端口 8787 是否被拦"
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
        loadThumb(iv, name)
    }

    private fun loadThumb(iv: ImageView, name: String) {
        Thread {
            try {
                val u = URL("http://$host/api/photo?name=" + URLEncoder.encode(name, "UTF-8"))
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 10000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val opt = BitmapFactory.Options().apply { inSampleSize = 4 }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
                runOnUiThread { if (bmp != null) iv.setImageBitmap(bmp) }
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
                        // 用原始文件名，没有就给一个
                        var name = uri.toString().substringAfterLast('/', "")
                        if (name.isEmpty() || !name.contains('.')) name = "music_${System.currentTimeMillis()}_$idx.mp3"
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
            for (i in 0 until arr.length()) names.add(arr.getJSONObject(i).optString("name"))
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
        val path = "/root/Music/" + name
        val body = """{"action":"play","path":"$path"}"""
        Thread {
            val r = httpPost("/api/pcm", body)
            runOnUiThread {
                toast(if (r != null) "正在播放：$name" else "播放失败，检查连接")
            }
        }.start()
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
        val path = "/root/Music/" + name
        Thread {
            val played = httpPost("/api/pcm", """{"action":"play","path":"$path"}""")
            if (played == null) {
                runOnUiThread { toast("播放失败，检查连接") }
                return@Thread
            }
            Thread.sleep(600) // 等 host 的 current 切到这首歌
            val r = httpPost("/api/lyric", """{"action":"rematch"}""")
            runOnUiThread {
                toast(if (r != null) "已重新匹配「$name」歌词" else "重匹配失败，检查连接")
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
