package com.mustafaajami.maknun

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

object QuranMeta {

    private const val PREFS_NAME = "maknun_meta"
    private const val KEY_PAGES = "page_starts"

    @Volatile
    private var pageStarts: IntArray = IntArray(0)

    fun setPageStarts(context: Context, csv: String) {
        val parsed = parsePageStarts(csv)
        if (parsed.isNotEmpty()) {
            pageStarts = parsed
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PAGES, csv)
                .apply()
        }
    }

    private fun ensurePageStartsLoaded(context: Context) {
        if (pageStarts.isNotEmpty()) return
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PAGES, null)
            ?: return
        val parsed = parsePageStarts(saved)
        if (parsed.isNotEmpty()) {
            pageStarts = parsed
        }
    }

    private fun parsePageStarts(csv: String): IntArray {
        if (csv.isBlank()) return IntArray(0)
        val parts = csv.split(',')
        val result = IntArray(parts.size)
        for (i in parts.indices) {
            val v = parts[i].trim().toIntOrNull() ?: return IntArray(0)
            if (v <= 0) return IntArray(0)
            result[i] = v
        }
        return result
    }

    fun pageOf(context: Context, s: Int, a: Int): Int {
        ensurePageStartsLoaded(context)
        val starts = pageStarts
        if (starts.isEmpty()) return 0
        val key = s * 1000 + a.coerceAtLeast(1)
        var lo = 0
        var hi = starts.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= key) lo = mid else hi = mid - 1
        }
        return lo + 1
    }

    fun pageRange(context: Context, page: Int): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
        ensurePageStartsLoaded(context)
        val starts = pageStarts
        if (page !in 1..starts.size) return null
        val startPacked = starts[page - 1]
        val startRef = (startPacked / 1000) to (startPacked % 1000)
        val endRef = if (page < starts.size) {
            val nextPacked = starts[page]
            prevRef(nextPacked / 1000, nextPacked % 1000) ?: startRef
        } else {
            114 to surahCount(114)
        }
        return startRef to endRef
    }

    fun pageAyahs(context: Context, page: Int): List<Pair<Int, Int>> {
        val range = pageRange(context, page) ?: return emptyList()
        val (startRef, endRef) = range
        val endKey = endRef.first * 1000 + endRef.second
        val list = mutableListOf<Pair<Int, Int>>()
        var cur: Pair<Int, Int>? = startRef
        while (cur != null) {
            list.add(cur)
            if (cur.first * 1000 + cur.second >= endKey) break
            cur = nextRef(cur.first, cur.second)
        }
        return list
    }

    val SURAH_NAMES = arrayOf(
        "الفاتحة", "البقرة", "آل عمران", "النساء", "المائدة", "الأنعام",
        "الأعراف", "الأنفال", "التوبة", "يونس", "هود", "يوسف",
        "الرعد", "إبراهيم", "الحجر", "النحل", "الإسراء", "الكهف",
        "مريم", "طه", "الأنبياء", "الحج", "المؤمنون", "النور",
        "الفرقان", "الشعراء", "النمل", "القصص", "العنكبوت", "الروم",
        "لقمان", "السجدة", "الأحزاب", "سبأ", "فاطر", "يس",
        "الصافات", "ص", "الزمر", "غافر", "فصلت", "الشورى",
        "الزخرف", "الدخان", "الجاثية", "الأحقاف", "محمد", "الفتح",
        "الحجرات", "ق", "الذاريات", "الطور", "النجم", "القمر",
        "الرحمن", "الواقعة", "الحديد", "المجادلة", "الحشر", "الممتحنة",
        "الصف", "الجمعة", "المنافقون", "التغابن", "الطلاق", "التحريم",
        "الملك", "القلم", "الحاقة", "المعارج", "نوح", "الجن",
        "المزمل", "المدثر", "القيامة", "الإنسان", "المرسلات", "النبأ",
        "النازعات", "عبس", "التكوير", "الانفطار", "المطففين", "الانشقاق",
        "البروج", "الطارق", "الأعلى", "الغاشية", "الفجر", "البلد",
        "الشمس", "الليل", "الضحى", "الشرح", "التين", "العلق",
        "القدر", "البينة", "الزلزلة", "العاديات", "القارعة", "التكاثر",
        "العصر", "الهمزة", "الفيل", "قريش", "الماعون", "الكوثر",
        "الكافرون", "النصر", "المسد", "الإخلاص", "الفلق", "الناس"
    )

    val SURAH_COUNTS = intArrayOf(
        7, 286, 200, 176, 120, 165,
        206, 75, 129, 109, 123, 111,
        43, 52, 99, 128, 111, 110,
        98, 135, 112, 78, 118, 64,
        77, 227, 93, 88, 69, 60,
        34, 30, 73, 54, 45, 83,
        182, 88, 75, 85, 54, 53,
        89, 59, 37, 35, 38, 29,
        18, 45, 60, 49, 62, 55,
        78, 96, 29, 22, 24, 13,
        14, 11, 11, 18, 12, 12,
        30, 52, 52, 44, 28, 28,
        20, 56, 40, 31, 50, 40,
        46, 42, 29, 19, 36, 25,
        22, 17, 19, 26, 30, 20,
        15, 21, 11, 8, 8, 19,
        5, 8, 8, 11, 11, 8,
        3, 9, 5, 4, 7, 3,
        6, 3, 5, 4, 5, 6
    )

    val RECITER_NAMES = mapOf(
        "Alafasy_128kbps" to "مشاري العفاسي",
        "Abdul_Basit_Murattal_192kbps" to "عبد الباسط عبد الصمد (مرتل)",
        "Husary_128kbps" to "محمود خليل الحصري",
        "Minshawy_Murattal_128kbps" to "محمد صديق المنشاوي (مرتل)",
        "Abdurrahmaan_As-Sudais_192kbps" to "عبد الرحمن السديس",
        "Saood_ash-Shuraym_192kbps" to "سعود الشريم",
        "Maher_AlMuaiqly_128kbps" to "ماهر المعيقلي",
        "Ghamadi_40kbps" to "سعد الغامدي",
        "Hudhaify_128kbps" to "علي الحذيفي",
        "Muhammad_Ayyoub_128kbps" to "محمد أيوب"
    )

    fun surahName(s: Int): String = SURAH_NAMES.getOrElse(s - 1) { "" }

    fun surahCount(s: Int): Int = SURAH_COUNTS.getOrElse(s - 1) { 0 }

    fun reciterName(reciterId: String): String = RECITER_NAMES[reciterId] ?: "مشاري العفاسي"

    fun nextRef(s: Int, a: Int): Pair<Int, Int>? {
        val count = surahCount(s)
        if (count <= 0) return null
        return when {
            a < count -> s to (a + 1)
            s < 114 -> (s + 1) to 1
            else -> null
        }
    }

    fun prevRef(s: Int, a: Int): Pair<Int, Int>? {
        return when {
            a > 1 -> s to (a - 1)
            s > 1 -> (s - 1) to surahCount(s - 1)
            else -> null
        }
    }

    fun pad3(n: Int): String = n.toString().padStart(3, '0')

    fun toArabicDigits(n: Int): String {
        val digits = "٠١٢٣٤٥٦٧٨٩"
        return n.toString().map { ch ->
            if (ch in '0'..'9') digits[ch - '0'] else ch
        }.joinToString("")
    }

    fun audioUrl(reciter: String, s: Int, a: Int): String =
        "https://everyayah.com/data/$reciter/${pad3(s)}${pad3(a)}.mp3"

    fun cachedAudioFile(context: Context, reciter: String, s: Int, a: Int): File {
        val safeReciter = reciter.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val dir = File(context.filesDir, "audio/$safeReciter")
        return File(dir, "${pad3(s)}${pad3(a)}.mp3")
    }

    fun audioUri(context: Context, reciter: String, s: Int, a: Int): Uri {
        val local = cachedAudioFile(context, reciter, s, a)
        return if (local.exists() && local.length() > 0L) {
            Uri.fromFile(local)
        } else {
            Uri.parse(audioUrl(reciter, s, a))
        }
    }

    fun createArtworkBytes(): ByteArray {
        val size = 512
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                Color.parseColor("#12274f"),
                Color.parseColor("#0b1833"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        val goldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#d6b25a")
            style = Paint.Style.STROKE
            strokeWidth = 14f
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 214, 178, 90)
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(36f, 36f, size - 36f, size - 36f, borderPaint)

        val half = 115f
        val cx = size / 2f
        val cy = size / 2f
        canvas.drawRect(cx - half, cy - half, cx + half, cy + half, goldPaint)
        canvas.save()
        canvas.rotate(45f, cx, cy)
        canvas.drawRect(cx - half, cy - half, cx + half, cy + half, goldPaint)
        canvas.restore()

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#e6c870")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 24f, dotPaint)

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
