package com.bizozdenkiz.kilit

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.dreams.DreamService
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.*
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject

data class Gorsel(val id: String, val ad: String, val uri: String?, val sahne: Int, var acik: Boolean = true)
data class Soz(val id: String, val metin: String, val kisi: String, val kaynak: String, val durum: String, var acik: Boolean = true)

/** Ayarlar ve listeler SharedPreferences içinde JSON olarak tutulur. */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE)

    init { // v0.2: hazır sahne fotoğraflarını eski listeye ekle
        if (p.getInt("surum", 1) < 2) {
            val eski = p.getString("gorseller", null)
            if (eski != null) {
                val a = JSONArray(eski); val yeni = JSONArray()
                FOTOGRAFLAR.forEachIndexed { i, f -> yeni.put(JSONObject().put("id", "f$i").put("ad", f.second).put("uri", "asset:sahneler/${f.first}").put("sahne", -1).put("acik", true)) }
                for (i in 0 until a.length()) yeni.put(a.getJSONObject(i))
                p.edit().putString("gorseller", yeni.toString()).putInt("gi", 0).apply()
            }
            if (!p.contains("saat")) p.edit().putInt("saat", SAAT_DIJITAL).apply()
            p.edit().putInt("surum", 2).apply()
        }
    }

    var aralikDk: Int get() = p.getInt("aralik", 60); set(v) = p.edit().putInt("aralik", v).apply()
    var gorselRastgele: Boolean get() = p.getBoolean("gRnd", true); set(v) = p.edit().putBoolean("gRnd", v).apply()
    var sozRastgele: Boolean get() = p.getBoolean("sRnd", true); set(v) = p.edit().putBoolean("sRnd", v).apply()
    var yalnizDogrulanmis: Boolean get() = p.getBoolean("dogru", false); set(v) = p.edit().putBoolean("dogru", v).apply()
    var kaynakGoster: Boolean get() = p.getBoolean("kaynak", true); set(v) = p.edit().putBoolean("kaynak", v).apply()
    var saatStili: Int get() = p.getInt("saat", SAAT_DIJITAL); set(v) = p.edit().putInt("saat", v).apply()
    var hedef: Int get() = p.getInt("hedef", HEDEF_KILIT); set(v) = p.edit().putInt("hedef", v).apply()
    var tema: Int get() = p.getInt("tema", 0); set(v) = p.edit().putInt("tema", v).apply()
    var aktif: Boolean get() = p.getBoolean("aktif", false); set(v) = p.edit().putBoolean("aktif", v).apply()
    var gIndex: Int get() = p.getInt("gi", -1); set(v) = p.edit().putInt("gi", v).apply()
    var sIndex: Int get() = p.getInt("si", -1); set(v) = p.edit().putInt("si", v).apply()

    fun gorseller(): MutableList<Gorsel> {
        val s = p.getString("gorseller", null) ?: return varsayilanGorseller()
        val a = JSONArray(s)
        return MutableList(a.length()) { i -> a.getJSONObject(i).let {
            Gorsel(it.getString("id"), it.getString("ad"), it.optString("uri").ifEmpty { null }, it.optInt("sahne", -1), it.getBoolean("acik")) } }
    }
    fun kaydetGorseller(l: List<Gorsel>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("id", it.id).put("ad", it.ad).put("uri", it.uri ?: "").put("sahne", it.sahne).put("acik", it.acik)) }
        p.edit().putString("gorseller", a.toString()).apply()
    }
    fun sozler(): MutableList<Soz> {
        val s = p.getString("sozler", null) ?: return varsayilanSozler()
        val a = JSONArray(s)
        return MutableList(a.length()) { i -> a.getJSONObject(i).let {
            Soz(it.getString("id"), it.getString("metin"), it.getString("kisi"), it.optString("kaynak"), it.getString("durum"), it.getBoolean("acik")) } }
    }
    fun kaydetSozler(l: List<Soz>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("id", it.id).put("metin", it.metin).put("kisi", it.kisi).put("kaynak", it.kaynak).put("durum", it.durum).put("acik", it.acik)) }
        p.edit().putString("sozler", a.toString()).apply()
    }

    /** Sıradaki öğeyi seçer: yalnızca açık olanlar, rastgele veya sıralı. */
    fun <T> sec(liste: List<T>, acik: (T) -> Boolean, rastgele: Boolean, simdiki: Int): Int {
        val adaylar = liste.indices.filter { acik(liste[it]) }
        if (adaylar.isEmpty()) return -1
        if (!rastgele) return adaylar.firstOrNull { it > simdiki } ?: adaylar.first()
        if (adaylar.size == 1) return adaylar.first()
        var r: Int
        do { r = adaylar.random() } while (r == simdiki)
        return r
    }

    companion object {
        const val SAAT_YOK = 0; const val SAAT_DIJITAL = 1; const val SAAT_ANALOG = 2; const val SAAT_YAPRAK = 3; const val SAAT_DEV = 4
        const val HEDEF_KILIT = 0; const val HEDEF_ANA = 1; const val HEDEF_IKISI = 2
        val SAHNE_ADLARI = listOf("Sade: Ahşap", "Sade: Gece mavisi", "Sade: Eski kâğıt", "Sade: Al sancak", "Sade: Sis")
        val FOTOGRAFLAR = listOf(
            "sahne1_masa.jpg" to "Bayraklı çalışma masası", "sahne2_gece.jpg" to "Gece, yeşil lamba",
            "sahne3_beyaz.jpg" to "Beyaz sadelik", "sahne4_duvar_saati.jpg" to "Sarkaçlı duvar saati",
            "sahne5_daktilo.jpg" to "Daktilo ve arşiv", "sahne6_takvim.jpg" to "Takvim ve çalar saat")

        fun varsayilanGorseller() = (FOTOGRAFLAR.mapIndexed { i, f -> Gorsel("f$i", f.second, "asset:sahneler/${f.first}", -1) } +
            SAHNE_ADLARI.mapIndexed { i, ad -> Gorsel("s$i", ad, null, i, false) }).toMutableList()

        fun varsayilanSozler() = listOf(
            arrayOf("Hattı müdafaa yoktur, sathı müdafaa vardır. O satıh bütün vatandır.", "Mustafa Kemal Atatürk", "Sakarya Meydan Muharebesi, 1921", "v"),
            arrayOf("Milletin hayatı tehlikeye maruz kalmadıkça, savaş bir cinayettir.", "Mustafa Kemal Atatürk", "Adana çiftçileriyle konuşma, 16 Mart 1923", "v"),
            arrayOf("Yurtta sulh, cihanda sulh.", "Mustafa Kemal Atatürk", "20 Nisan 1931", "v"),
            arrayOf("Ne mutlu Türküm diyene!", "Mustafa Kemal Atatürk", "Onuncu Yıl Nutku, 29 Ekim 1933", "v"),
            arrayOf("Tarih yazmak, tarih yapmak kadar mühimdir.", "Mustafa Kemal Atatürk", "H. C. Çambel aktarımı, Belleten, 1939", "v"),
            arrayOf("Hayatta en hakiki mürşit ilimdir.", "Mustafa Kemal Atatürk", "Yaygın olarak Samsun, 1924", "k"),
            arrayOf("Bildiğim tek şey, hiçbir şey bilmediğimdir.", "Sokrates", "Platon'un aktarımıyla, Devlet 354b-c", "v"),
            arrayOf("Düşünüyorum, öyleyse varım.", "René Descartes", "Yöntem Üzerine Konuşma, 1637", "k")
        ).mapIndexed { i, a -> Soz("q$i", a[0], a[1], a[2], a[3]) }.toMutableList()
    }
}

/** Görsel + saat + söz katmanlarını tek bir bitmap'e çizer. */
object Cizici {
    private val GUNLER = arrayOf("Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi")
    private val AYLAR = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
    val TEMA_RENK = intArrayOf(0xFFC8102E.toInt(), 0xFF7CC4FF.toInt(), 0xFF8A5A2B.toInt(), 0xFFD0405A.toInt(), 0xFFE2574C.toInt())
    val TEMA_ADLARI = listOf("Cumhuriyet Klasik", "Gece Cam", "Sepya Arşiv", "Dinamik", "Yumuşak Beyaz")
    val TEMA_YAZI: Array<Typeface> = arrayOf(Typeface.create("serif", Typeface.NORMAL), Typeface.create("sans-serif-thin", Typeface.NORMAL),
        Typeface.create("serif-monospace", Typeface.NORMAL), Typeface.create("sans-serif-condensed", Typeface.NORMAL), Typeface.create("sans-serif-light", Typeface.NORMAL))
    /** Her temanın önerdiği saat stili: tema seçilince bu stil gelir, sonra değiştirilebilir. */
    val TEMA_SAAT = intArrayOf(Store.SAAT_DIJITAL, Store.SAAT_DEV, Store.SAAT_YAPRAK, Store.SAAT_ANALOG, Store.SAAT_DIJITAL)

    fun arkaPlanKucuk(ctx: Context, g: Gorsel): Bitmap {
        val b = Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888); arkaPlan(ctx, Canvas(b), 108, 192, g); return b
    }

    /** temaOver/saatOver: ayarları değiştirmeden başka bir temanın önizlemesini çizmek için. */
    fun ciz(ctx: Context, w: Int, h: Int, g: Gorsel?, s: Soz?, st: Store, saatCiz: Boolean = true, temaOver: Int = -1, saatOver: Int = -1): Bitmap {
        val tema = if (temaOver >= 0) temaOver else st.tema
        val saatStili = if (saatOver >= 0) saatOver else st.saatStili
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        arkaPlan(ctx, c, w, h, g)
        val golge = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x66000000, 0x00000000, 0x00000000, 0x88000000.toInt()), floatArrayOf(0f, .35f, .55f, 1f), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), golge)
        if (saatCiz) saat(c, w, h, tema, saatStili)
        if (s != null) soz(c, w, h, s, st, tema)
        return bmp
    }

    private val onbellek = android.util.LruCache<String, Bitmap>(4)

    /** Görseli ekran boyutuna yakın örnekleme ile açar; hazır sahneler APK içindeki assets klasöründen gelir. */
    fun yukle(ctx: Context, u: String, w: Int, h: Int): Bitmap? {
        val anahtar = "$u@$w"
        onbellek.get(anahtar)?.let { return it }
        fun ac() = if (u.startsWith("asset:")) ctx.assets.open(u.removePrefix("asset:")) else ctx.contentResolver.openInputStream(Uri.parse(u))
        return runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ac()?.use { BitmapFactory.decodeStream(it, null, o) }
            var ornek = 1
            while (o.outWidth / (ornek * 2) >= w && o.outHeight / (ornek * 2) >= h) ornek *= 2
            ac()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = ornek }) }
        }.getOrNull()?.also { onbellek.put(anahtar, it) }
    }

    private fun arkaPlan(ctx: Context, c: Canvas, w: Int, h: Int, g: Gorsel?) {
        val kaynak: Bitmap? = g?.uri?.let { u -> yukle(ctx, u, w, h) }
        if (kaynak != null) {
            val olcek = max(w / kaynak.width.toFloat(), h / kaynak.height.toFloat())
            val dw = kaynak.width * olcek; val dh = kaynak.height * olcek
            c.drawBitmap(kaynak, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            return
        }
        val renkler = when (g?.sahne ?: 0) {
            0 -> intArrayOf(0xFF3B2A1E.toInt(), 0xFF7A4F2E.toInt(), 0xFF4A2F1A.toInt())
            1 -> intArrayOf(0xFF2B4A8A.toInt(), 0xFF0D1428.toInt(), 0xFF070B1A.toInt())
            2 -> intArrayOf(0xFFF1E2C4.toInt(), 0xFFD4B483.toInt(), 0xFFB58D56.toInt())
            3 -> intArrayOf(0xFFE3172F.toInt(), 0xFFA50E22.toInt(), 0xFF7D0A17.toInt())
            else -> intArrayOf(0xFF9FB3BF.toInt(), 0xFF5D7482.toInt(), 0xFF33454F.toInt())
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), renkler, null, Shader.TileMode.CLAMP) })
        if (g?.sahne == 3) { // ay yıldız
            val beyaz = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val cx = w * .42f; val cy = h * .36f; val r = w * .18f
            c.drawCircle(cx, cy, r, beyaz)
            c.drawCircle(cx + r * .25f, cy, r * .8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC8102E.toInt() })
            val y = Path(); val yr = r * .32f; val ycx = cx + r * .95f
            for (i in 0 until 10) { val a = Math.toRadians((i * 36 - 90).toDouble()); val rr = if (i % 2 == 0) yr else yr * .4f
                val px = ycx + (rr * Math.cos(a)).toFloat(); val py = cy + (rr * Math.sin(a)).toFloat(); if (i == 0) y.moveTo(px, py) else y.lineTo(px, py) }
            y.close(); c.drawPath(y, beyaz)
        }
    }

    private fun saat(c: Canvas, w: Int, h: Int, tema: Int, saatStili: Int) {
        val k = Calendar.getInstance(Locale("tr"))
        val hh = "%02d".format(k.get(Calendar.HOUR_OF_DAY)); val mm = "%02d".format(k.get(Calendar.MINUTE))
        val tarih = "${k.get(Calendar.DAY_OF_MONTH)} ${AYLAR[k.get(Calendar.MONTH)]} ${GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1]}"
        val beyaz = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; setShadowLayer(12f, 0f, 3f, 0x88000000.toInt()) }
        val yaziTipi = TEMA_YAZI[tema]
        val ust = h * .2f
        when (saatStili) {
            Store.SAAT_DIJITAL -> { beyaz.textSize = w * .22f; beyaz.typeface = yaziTipi
                if (tema == 0) { val bw = w * .62f; c.drawRoundRect(RectF((w - bw) / 2, ust - w * .22f, (w + bw) / 2, ust + w * .11f), w * .05f, w * .05f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (TEMA_RENK[0] and 0x00FFFFFF) or 0xE6000000.toInt() }) }
                c.drawText("$hh:$mm", w / 2f, ust, beyaz); beyaz.textSize = w * .045f; c.drawText(tarih, w / 2f, ust + w * .08f, beyaz) }
            Store.SAAT_DEV -> { beyaz.textSize = w * .36f; beyaz.typeface = yaziTipi
                c.drawText(hh, w / 2f, ust, beyaz); c.drawText(mm, w / 2f, ust + w * .3f, beyaz); beyaz.textSize = w * .045f; c.drawText(tarih, w / 2f, ust + w * .38f, beyaz) }
            Store.SAAT_ANALOG -> { val cx = w / 2f; val cy = h * .2f; val r = w * .22f
                val cizgi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = w * .006f; strokeCap = Paint.Cap.ROUND }
                c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }); c.drawCircle(cx, cy, r, cizgi)
                for (i in 0 until 12) { c.save(); c.rotate(i * 30f, cx, cy); c.drawLine(cx, cy - r * .9f, cx, cy - r * (if (i % 3 == 0) .75f else .83f), cizgi); c.restore() }
                val sa = (k.get(Calendar.HOUR) + k.get(Calendar.MINUTE) / 60f) * 30f; val da = k.get(Calendar.MINUTE) * 6f
                c.save(); c.rotate(sa, cx, cy); c.drawLine(cx, cy, cx, cy - r * .5f, Paint(cizgi).apply { strokeWidth = w * .014f }); c.restore()
                c.save(); c.rotate(da, cx, cy); c.drawLine(cx, cy, cx, cy - r * .78f, cizgi); c.restore()
                beyaz.textSize = w * .045f; c.drawText(tarih, cx, cy + r + w * .07f, beyaz) }
            Store.SAAT_YAPRAK -> { val yw = w * .42f; val l = (w - yw) / 2; val t = h * .08f; val yh = yw * 1.05f
                c.drawRoundRect(RectF(l, t, l + yw, t + yh), 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFBF8F1.toInt(); setShadowLayer(24f, 0f, 10f, 0x88000000.toInt()) })
                c.drawRect(l, t, l + yw, t + yh * .2f, Paint().apply { color = TEMA_RENK[tema] })
                val y = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = yw * .1f; isFakeBoldText = true }
                c.drawText("${AYLAR[k.get(Calendar.MONTH)].uppercase(Locale("tr"))} ${k.get(Calendar.YEAR)}", w / 2f, t + yh * .14f, y)
                y.color = TEMA_RENK[tema]; y.textSize = yw * .45f; c.drawText("${k.get(Calendar.DAY_OF_MONTH)}", w / 2f, t + yh * .65f, y)
                y.color = 0xFF222222.toInt(); y.textSize = yw * .09f; y.isFakeBoldText = false; c.drawText("${GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1]} · $hh:$mm", w / 2f, t + yh * .85f, y) }
        }
    }

    private fun soz(c: Canvas, w: Int, h: Int, s: Soz, st: Store, tema: Int) {
        val pad = w * .06f; val kw = (w - pad * 4).toInt()
        val koyuYazi = tema == 2 || tema == 4
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = if (koyuYazi) 0xFF222222.toInt() else Color.WHITE; textSize = w * .046f
            typeface = if (tema == 0) Typeface.SERIF else if (tema == 2) Typeface.MONOSPACE else Typeface.SANS_SERIF }
        val metin = "“${s.metin}”"
        val l1 = StaticLayout.Builder.obtain(metin, 0, metin.length, tp, kw).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.15f).build()
        val alt = if (st.kaynakGoster) "— ${s.kisi}" + (if (s.kaynak.isNotBlank()) ", ${s.kaynak}" else "") else ""
        val tp2 = TextPaint(tp).apply { textSize = w * .032f; alpha = 220 }
        val l2 = StaticLayout.Builder.obtain(alt, 0, alt.length, tp2, kw).build()
        val kh = l1.height + (if (alt.isEmpty()) 0 else l2.height + (w * .02f).toInt()) + pad * 1.6f
        val top = h * .78f - kh
        val kutu = RectF(pad, top, w - pad, top + kh)
        val kutuRenk = when (tema) { 1 -> 0x33FFFFFF; 2 -> 0xD9F3E6CF.toInt(); 4 -> 0xE6F3F1ED.toInt(); 3 -> 0x99000000.toInt(); else -> 0x8C1E120A.toInt() }
        c.drawRoundRect(kutu, if (tema == 2) 6f else 36f, if (tema == 2) 6f else 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kutuRenk })
        if (tema == 1) c.drawRoundRect(kutu, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w * .003f; color = 0x66FFFFFF })
        if (tema == 2) { val cz = Paint().apply { color = 0x338A5A2B; strokeWidth = 1.5f }; var yy = top + pad * .8f + tp.textSize * 1.1f
            while (yy < top + kh - pad * .4f) { c.drawLine(pad * 1.5f, yy, w - pad * 1.5f, yy, cz); yy += tp.textSize * 1.15f } }
        if (tema == 0 || tema == 3) c.drawRect(pad, top + 24f, pad + w * .012f, top + kh - 24f, Paint().apply { color = TEMA_RENK[tema] })
        c.save(); c.translate(pad * 2, top + pad * .8f); l1.draw(c)
        if (alt.isNotEmpty()) { c.translate(0f, l1.height + w * .02f); l2.draw(c) }
        c.restore()
    }
}

/** Sıradaki görsel ve sözü seçip duvar kâğıdı olarak uygular. */
object Degistirici {
    fun uygula(ctx: Context, ilerlet: Boolean = true) {
        val st = Store(ctx)
        val gl = st.gorseller(); val sl = st.sozler()
        if (ilerlet) {
            st.gIndex = st.sec(gl, { it.acik }, st.gorselRastgele, st.gIndex)
            st.sIndex = st.sec(sl, { it.acik && (!st.yalnizDogrulanmis || it.durum == "v") }, st.sozRastgele, st.sIndex)
        }
        val dm = ctx.resources.displayMetrics
        val w = minOf(dm.widthPixels, dm.heightPixels); val h = maxOf(dm.widthPixels, dm.heightPixels)
        val bmp = Cizici.ciz(ctx, w, h, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex), st)
        val wm = WallpaperManager.getInstance(ctx)
        val bayrak = when (st.hedef) { Store.HEDEF_ANA -> WallpaperManager.FLAG_SYSTEM; Store.HEDEF_IKISI -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK; else -> WallpaperManager.FLAG_LOCK }
        wm.setBitmap(bmp, null, true, bayrak)
        bmp.recycle()
    }

    fun zamanla(ctx: Context) {
        val st = Store(ctx)
        val wmgr = WorkManager.getInstance(ctx)
        if (!st.aktif) { wmgr.cancelUniqueWork(IS); return }
        val dk = st.aralikDk.toLong().coerceAtLeast(15)
        // Saat başına hizala: ilk çalışma bir sonraki tam saate (veya aralığa) ertelenir.
        val k = Calendar.getInstance()
        val gecikme = if (dk >= 60) ((60 - k.get(Calendar.MINUTE)) * 60L - k.get(Calendar.SECOND)) else 0L
        val is_ = PeriodicWorkRequestBuilder<DegisimIsi>(dk, TimeUnit.MINUTES)
            .setInitialDelay(gecikme, TimeUnit.SECONDS).build()
        wmgr.enqueueUniquePeriodicWork(IS, ExistingPeriodicWorkPolicy.UPDATE, is_)
    }
    private const val IS = "saatlik_degisim"
}

class DegisimIsi(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result = runCatching { Degistirici.uygula(applicationContext) }.fold({ Result.success() }, { Result.retry() })
}

/** Şarjdayken çalışan ekran koruyucu: saat ve söz her dakika yenilenir, görsel/söz saat başı değişir. */
class SaatDream : DreamService() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var iv: ImageView
    private var sonSaat = -1
    private val tik = object : Runnable { override fun run() { ciz(); h.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L) } }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFullscreen = true; isInteractive = false
        iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        setContentView(iv)
    }
    override fun onDreamingStarted() { super.onDreamingStarted(); h.post(tik) }
    override fun onDreamingStopped() { h.removeCallbacks(tik); super.onDreamingStopped() }

    private fun ciz() {
        val st = Store(this)
        val saat = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val gl = st.gorseller(); val sl = st.sozler()
        if (saat != sonSaat) {
            if (sonSaat != -1) { st.gIndex = st.sec(gl, { it.acik }, st.gorselRastgele, st.gIndex)
                st.sIndex = st.sec(sl, { it.acik && (!st.yalnizDogrulanmis || it.durum == "v") }, st.sozRastgele, st.sIndex) }
            sonSaat = saat
        }
        val stilEski = st.saatStili
        if (stilEski == Store.SAAT_YOK) st.saatStili = Store.SAAT_DIJITAL
        val w = iv.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val hh = iv.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        iv.setImageBitmap(Cizici.ciz(this, w, hh, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex), st))
        st.saatStili = stilEski
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var st: Store
    private lateinit var kok: LinearLayout
    private lateinit var onizleme: ImageView
    private lateinit var gorselKutu: LinearLayout
    private lateinit var sozKutu: LinearLayout
    private lateinit var temaKutu: LinearLayout
    private var saatSpinner: Spinner? = null
    private val arka = Executors.newSingleThreadExecutor()
    private val dp get() = resources.displayMetrics.density

    private val gorselSec = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val l = st.gorseller()
        uris.forEach { u ->
            runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            l.add(Gorsel("u${System.nanoTime()}", u.lastPathSegment?.substringAfterLast('/')?.take(24) ?: "Görselim", u.toString(), -1))
        }
        st.kaydetGorseller(l); st.gIndex = l.size - 1; gorselListesi(); onizle()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this)
        kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(24), px(16), px(48)) }
        setContentView(ScrollView(this).apply { addView(kok) })

        baslik("Atatürk Kilit", 26f)
        not("Önizleme: kilit ekranınız böyle görünecek.")
        onizleme = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
        kok.addView(onizleme, LinearLayout.LayoutParams(MATCH_PARENT, px(420)))
        satir(buton("Sonraki görsel ve söz") { arka.execute { st.gIndex = st.sec(st.gorseller(), { it.acik }, st.gorselRastgele, st.gIndex)
            st.sIndex = st.sec(st.sozler(), { it.acik && (!st.yalnizDogrulanmis || it.durum == "v") }, st.sozRastgele, st.sIndex); runOnUiThread { onizle() } } },
            buton("Şimdi uygula") { arka.execute { val ok = runCatching { Degistirici.uygula(this, false) }.isSuccess
                runOnUiThread { Toast.makeText(this, if (ok) "Duvar kâğıdı uygulandı" else "Uygulanamadı", Toast.LENGTH_SHORT).show() } } })

        baslik("Genel")
        anahtar("Otomatik değiştir", st.aktif) { st.aktif = it; Degistirici.zamanla(this) }
        secim("Değişim sıklığı", listOf("15 dakika", "30 dakika", "Saat başı", "3 saat", "Günlük"), listOf(15, 30, 60, 180, 1440).indexOf(st.aralikDk).coerceAtLeast(2)) {
            st.aralikDk = listOf(15, 30, 60, 180, 1440)[it]; Degistirici.zamanla(this) }
        secim("Nereye uygulansın", listOf("Yalnızca kilit ekranı", "Yalnızca ana ekran", "İkisi birden"), st.hedef) { st.hedef = it }
        baslik("Tema şablonları")
        not("Bir şablona dokunun; yazı tipi, renk, söz kutusu ve saat stili birlikte değişir.")
        temaKutu = LinearLayout(this)
        kok.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(temaKutu) })
        baslik("Saat ve uygulama")
        saatSpinner = secim("Saat stili", listOf("Kapalı (telefonun saati yeterli)", "Dijital", "Analog", "Takvim yaprağı", "Dev rakam"), st.saatStili) { st.saatStili = it; onizle() }
        not("Kilit ekranında telefonun kendi saati de görünür. Saat stilleri en iyi ekran koruyucuda görünür.")
        buton("Ekran koruyucuyu aç (şarjdayken)") { runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) } }.also { kok.addView(it) }

        baslik("Görseller")
        anahtar("Rastgele sıra", st.gorselRastgele) { st.gorselRastgele = it }
        satir(buton("+ Telefondan görsel ekle") { gorselSec.launch(arrayOf("image/*")) },
            buton("Tümü") { val l = st.gorseller(); l.forEach { it.acik = true }; st.kaydetGorseller(l); gorselListesi() })
        not("İşaretli görseller dönüşe girer. Yalnızca seçtiklerinizin dönmesi için diğerlerinin işaretini kaldırın.")
        gorselKutu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; kok.addView(gorselKutu)

        baslik("Sözler")
        anahtar("Rastgele sıra", st.sozRastgele) { st.sozRastgele = it }
        anahtar("Yalnızca doğrulanmış sözler", st.yalnizDogrulanmis) { st.yalnizDogrulanmis = it }
        anahtar("Kaynak satırını göster", st.kaynakGoster) { st.kaynakGoster = it; onizle() }
        buton("+ Söz ekle") { sozEkle() }.also { kok.addView(it) }
        sozKutu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; kok.addView(sozKutu)

        gorselListesi(); sozListesi(); onizle()
    }

    private fun temalar() {
        temaKutu.removeAllViews()
        val g = st.gorseller().getOrNull(st.gIndex); val s = st.sozler().getOrNull(st.sIndex)
        Cizici.TEMA_ADLARI.forEachIndexed { i, ad ->
            val kart = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(px(4), px(4), px(4), px(4))
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(14).toFloat()
                    if (i == st.tema) setStroke(px(3), Cizici.TEMA_RENK[i]) else setStroke(px(1), 0x33888888) }
                setOnClickListener { st.tema = i; st.saatStili = Cizici.TEMA_SAAT[i]; saatSpinner?.setSelection(st.saatStili, false); onizle() } }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            kart.addView(iv, LinearLayout.LayoutParams(px(110), px(238)))
            kart.addView(TextView(this).apply { text = ad; textSize = 12f; gravity = Gravity.CENTER; setPadding(0, px(4), 0, 0)
                if (i == st.tema) setTypeface(typeface, Typeface.BOLD) }, LinearLayout.LayoutParams(px(110), WRAP_CONTENT))
            temaKutu.addView(kart, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(8) })
            arka.execute {
                val bmp = Cizici.ciz(this, 330, 714, g, s, st, temaOver = i, saatOver = Cizici.TEMA_SAAT[i])
                runOnUiThread { iv.setImageBitmap(bmp) }
            }
        }
    }

    private fun onizle() {
        val g = st.gorseller(); val s = st.sozler()
        if (st.gIndex !in g.indices) st.gIndex = st.sec(g, { it.acik }, false, -1)
        if (st.sIndex !in s.indices) st.sIndex = st.sec(s, { it.acik }, false, -1)
        arka.execute {
            val bmp = Cizici.ciz(this, 540, 1170, g.getOrNull(st.gIndex), s.getOrNull(st.sIndex), st)
            runOnUiThread { onizleme.setImageBitmap(bmp); if (::temaKutu.isInitialized) temalar() }
        }
    }

    private fun gorselListesi() {
        gorselKutu.removeAllViews()
        val l = st.gorseller()
        l.forEachIndexed { i, g ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4), 0, px(4)) }
            val kucuk = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setOnClickListener { st.gIndex = i; onizle() } }
            r.addView(kucuk, LinearLayout.LayoutParams(px(54), px(96)).apply { marginEnd = px(8) })
            arka.execute { val b = Cizici.arkaPlanKucuk(this, g); runOnUiThread { kucuk.setImageBitmap(b) } }
            r.addView(CheckBox(this).apply { text = g.ad + if (g.uri != null && !g.uri.startsWith("asset:")) " (benim)" else ""; isChecked = g.acik
                setOnCheckedChangeListener { _, c -> val x = st.gorseller(); x[i].acik = c; st.kaydetGorseller(x) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            r.addView(TextView(this).apply { text = "Göster"; setPadding(px(12), px(12), px(12), px(12)); setOnClickListener { st.gIndex = i; onizle() } })
            if (g.uri != null && !g.uri.startsWith("asset:")) r.addView(TextView(this).apply { text = "Sil"; setPadding(px(12), px(12), px(12), px(12))
                setOnClickListener { val x = st.gorseller(); x.removeAt(i); st.kaydetGorseller(x); st.gIndex = -1; gorselListesi(); onizle() } })
            gorselKutu.addView(r)
        }
    }

    private fun sozListesi() {
        sozKutu.removeAllViews()
        st.sozler().forEachIndexed { i, s ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4), 0, px(4)) }
            val etiket = when (s.durum) { "v" -> "Doğrulandı"; "k" -> "Kontrol edilmedi"; else -> "Benim eklediğim" }
            r.addView(CheckBox(this).apply { text = "“${s.metin}”\n${s.kisi} · $etiket"; isChecked = s.acik
                setOnCheckedChangeListener { _, c -> val x = st.sozler(); x[i].acik = c; st.kaydetSozler(x) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            r.addView(TextView(this).apply { text = "Sil"; setPadding(px(12), px(12), px(12), px(12))
                setOnClickListener { val x = st.sozler(); x.removeAt(i); st.kaydetSozler(x); st.sIndex = -1; sozListesi(); onizle() } })
            sozKutu.addView(r)
        }
    }

    private fun sozEkle() {
        val f = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(8), px(20), 0) }
        val m = EditText(this).apply { hint = "Söz metni"; minLines = 2 }
        val k = EditText(this).apply { hint = "Kimin sözü" }
        val y = EditText(this).apply { hint = "Kaynak ve yıl (isteğe bağlı)" }
        listOf(m, k, y).forEach { f.addView(it) }
        AlertDialog.Builder(this).setTitle("Söz ekle").setView(f).setNegativeButton("Vazgeç", null)
            .setPositiveButton("Ekle") { _, _ -> if (m.text.isBlank()) return@setPositiveButton
                val l = st.sozler(); l.add(Soz("u${System.nanoTime()}", m.text.toString().trim(), k.text.toString().trim().ifEmpty { "Bilinmiyor" }, y.text.toString().trim(), "u"))
                st.kaydetSozler(l); st.sIndex = l.size - 1; sozListesi(); onizle() }.show()
    }

    // --- küçük arayüz yardımcıları ---
    private fun px(v: Int) = (v * dp).toInt()
    private fun baslik(t: String, size: Float = 20f) = kok.addView(TextView(this).apply { text = t; textSize = size; setTypeface(typeface, Typeface.BOLD); setPadding(0, px(20), 0, px(8)) })
    private fun not(t: String) = kok.addView(TextView(this).apply { text = t; textSize = 13f; alpha = .7f; setPadding(0, px(2), 0, px(8)) })
    private fun buton(t: String, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f() } }
    private fun satir(vararg v: View) = kok.addView(LinearLayout(this).apply { v.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) } })
    private fun anahtar(t: String, ilk: Boolean, f: (Boolean) -> Unit) = kok.addView(MaterialSwitch(this).apply { text = t; isChecked = ilk; minHeight = px(48); setOnCheckedChangeListener { _, c -> f(c) } })
    private fun secim(t: String, ops: List<String>, ilk: Int, f: (Int) -> Unit): Spinner {
        kok.addView(TextView(this).apply { text = t; setPadding(0, px(8), 0, 0) })
        return Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, ops)
            setSelection(ilk.coerceIn(0, ops.size - 1), false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = f(pos)
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }.also { kok.addView(it) }
    }
}
