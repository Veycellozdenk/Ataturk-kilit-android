package com.bizozdenkiz.kilit

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.Typeface
import android.net.Uri
import android.media.ExifInterface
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
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.ViewOutlineProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import kotlin.math.abs
import kotlin.math.sqrt
import android.content.ComponentName
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions

data class Gorsel(val id: String, val ad: String, val uri: String?, val sahne: Int, var acik: Boolean = true)
data class Soz(val id: String, val metin: String, val kisi: String, val kaynak: String, val durum: String, var acik: Boolean = true, val kategori: String = "")

/** Ayarlar ve listeler SharedPreferences içinde JSON olarak tutulur. */
class Store(private val ctx: Context) {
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
        if (p.getInt("surum", 1) < 3) { // v0.3: büyük söz havuzu (assets/sozler.tsv)
            val eskiS = p.getString("sozler", null)
            if (eskiS != null) {
                val a = JSONArray(eskiS); val yeni = JSONArray(); val mevcut = HashSet<String>()
                for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (o.getString("id").startsWith("q")) continue; yeni.put(o); mevcut.add(o.getString("metin")) }
                hazirSozler(ctx).forEach { s -> if (s.metin !in mevcut) yeni.put(sozJson(s)) }
                p.edit().putString("sozler", yeni.toString()).putInt("si", -1).apply()
            }
            p.edit().putInt("surum", 3).apply()
        }
        senkron()
    }

    /** APK ile gelen yeni görselleri (Atatürk fotoğrafları, saatli sahneler) kayıtlı listenin başına bir kez ekler. */
    private fun senkron() {
        // Saati üstte olan eski sahneler telefonun kilit saatiyle çakışır: bir kez kapatılır (elle açılabilir).
        if (!p.getBoolean("kilitSaatiGoc", false)) p.edit().putBoolean("kilitSaati", true).putBoolean("kilitSaatiGoc", true).apply() // eski sürümde kapalı kalmış olabilir
        if (!p.getBoolean("ustSaatliKapali", false)) {
            p.getString("gorseller", null)?.let { s -> val a = JSONArray(s); for (i in 0 until a.length()) a.getJSONObject(i).let { o -> if (o.getString("id").startsWith("nyeni")) o.put("acik", false) }; p.edit().putString("gorseller", a.toString()).apply() }
            p.edit().putBoolean("ustSaatliKapali", true).apply()
        }
        // Eski (eskitme görünümlü) Atatürk fotoğrafları ve hareketsiz saat/takvim sahneleri APK'dan kaldırıldı: kayıtlı listeden de silinir.
        // Kural: "asset:" ile başlayan ama artık APK'da olmayan her hazır görsel listeden çıkar; kullanıcının eklediği görseller dokunulmaz.
        // v4: canlı ibreli saat/takvim sahneleri (yeni/alt/cer) geri geldi; v2-v3'te listeden silinenler bir kez yeniden eklenir.
        if (p.getInt("varlikSurum", 0) in 2..3) p.edit().putStringSet("gorulen", (p.getStringSet("gorulen", emptySet()) ?: emptySet()).filterNot { it.startsWith("n") }.toSet()).apply()
        if (p.getInt("varlikSurum", 0) < VARLIK_SURUM) {
            p.getString("gorseller", null)?.let { s ->
                val mevcut = yeniGorseller(ctx).map { it.uri }.toHashSet()
                val a = JSONArray(s); val kalan = JSONArray()
                for (i in 0 until a.length()) { val o = a.getJSONObject(i); val u = o.optString("uri"); if (!u.startsWith("asset:") || u in mevcut) kalan.put(o) }
                p.edit().putString("gorseller", kalan.toString()).putInt("gi", -1).apply()
            }
            p.edit().putInt("varlikSurum", VARLIK_SURUM).apply()
        }
        val eski = p.getString("gorseller", null) ?: return
        val gorulen = p.getStringSet("gorulen", emptySet()) ?: emptySet()
        val hazir = yeniGorseller(ctx).filter { it.id !in gorulen }
        if (hazir.isEmpty()) return
        val a = JSONArray(eski); val ids = HashSet<String>()
        for (i in 0 until a.length()) ids.add(a.getJSONObject(i).getString("id"))
        val yeni = JSONArray()
        hazir.filter { it.id !in ids }.forEach { g -> yeni.put(JSONObject().put("id", g.id).put("ad", g.ad).put("uri", g.uri).put("sahne", -1).put("acik", g.acik)) }
        for (i in 0 until a.length()) yeni.put(a.getJSONObject(i))
        p.edit().putString("gorseller", yeni.toString()).putStringSet("gorulen", gorulen + hazir.map { it.id }).apply()
    }

    var aralikDk: Int get() = p.getInt("aralik", 60); set(v) = p.edit().putInt("aralik", v).apply()
    var sonDegisim: Long get() = p.getLong("sonDegisim", 0L); set(v) = p.edit().putLong("sonDegisim", v).apply()
    var gorselRastgele: Boolean get() = p.getBoolean("gRnd", true); set(v) = p.edit().putBoolean("gRnd", v).apply()
    var sozRastgele: Boolean get() = p.getBoolean("sRnd", true); set(v) = p.edit().putBoolean("sRnd", v).apply()
    var yalnizDogrulanmis: Boolean get() = p.getBoolean("dogru", false); set(v) = p.edit().putBoolean("dogru", v).apply()
    var kaynakGoster: Boolean get() = p.getBoolean("kaynak", true); set(v) = p.edit().putBoolean("kaynak", v).apply()
    var saatStili: Int get() = p.getInt("saat", SAAT_DIJITAL); set(v) = p.edit().putInt("saat", v).apply()
    var hedef: Int get() = p.getInt("hedef", HEDEF_KILIT); set(v) = p.edit().putInt("hedef", v).apply()
    var tema: Int get() = p.getInt("tema", 0); set(v) = p.edit().putInt("tema", v).apply()
    var uiTema: Int get() = p.getInt("ui", 0); set(v) = p.edit().putInt("ui", v).apply()
    var aktif: Boolean get() = p.getBoolean("aktif", true); set(v) = p.edit().putBoolean("aktif", v).apply()
    var gIndex: Int get() = p.getInt("gi", -1); set(v) = p.edit().putInt("gi", v).apply()
    var sIndex: Int get() = p.getInt("si", -1); set(v) = p.edit().putInt("si", v).apply()
    var sahneSaati: Boolean get() = p.getBoolean("sahneSaati", true); set(v) = p.edit().putBoolean("sahneSaati", v).apply()
    /** Kilit ekranında telefonun kendi saati zaten var: uygulama saati orada varsayılan olarak gizli (üst üste binmesin). */
    var kilitSaati: Boolean get() = p.getBoolean("kilitSaati", true); set(v) = p.edit().putBoolean("kilitSaati", v).apply()
    /** Telefonun kendi kilit saati nerede: 0 ortada büyük, 1 üstte küçük, 2 üst yarıda çok büyük. */
    var telSaat: Int get() = p.getInt("telSaat", 0); set(v) = p.edit().putInt("telSaat", v).apply()
    var saatBoyut: Int get() = p.getInt("saatBoyut", 2); set(v) = p.edit().putInt("saatBoyut", v).apply()
    var fotoTamEkran: Boolean get() = p.getBoolean("fotoTam", true); set(v) = p.edit().putBoolean("fotoTam", v).apply()
    /** Atatürk fotoğraflarında yalnızca Atatürk'ün sözleri gösterilir (kapalıysa genel sözler de gelir). */
    var ataturkSozu: Boolean get() = p.getBoolean("ataturkSozu", true); set(v) = p.edit().putBoolean("ataturkSozu", v).apply()
    /** Xiaomi düzeni: saat telefonun kendi saati, takvim yaprağı onun sağında; kartlar telefon saatiyle çakışmaz. */
    var xiaomiDuzen: Boolean get() = p.getBoolean("xiaomiDuzen", Degistirici.xiaomi); set(v) = p.edit().putBoolean("xiaomiDuzen", v).apply()
    fun ataturkMu(s: Soz) = s.kategori == "Atatürk" || s.kisi.lowercase(Locale("tr")).let { k -> listOf("atatürk", "ataturk", "mustafa kemal").any { it in k } }
    /** Görsele uygun sözü seçer: Atatürk fotoğrafında (ayar açıksa) yalnız Atatürk sözleri. Mevcut söz uygunsa ve ilerlet=false ise korunur. */
    fun sozSec(gl: List<Gorsel>, sl: List<Soz>, ilerlet: Boolean) {
        val yalnizAta = ataturkSozu && gl.getOrNull(gIndex)?.uri?.startsWith("asset:ataturk/") == true
        val uygun: (Soz) -> Boolean = { it.acik && (!yalnizDogrulanmis || it.durum == "v") && (!yalnizAta || ataturkMu(it)) }
        val simdiki = sl.getOrNull(sIndex)
        if (ilerlet || simdiki == null || !uygun(simdiki)) { val i = sec(sl, uygun, sozRastgele, sIndex); sIndex = if (i >= 0) i else sec(sl, { it.acik }, sozRastgele, sIndex) }
    }
    var uygulandi: Boolean get() = p.getBoolean("uygulandi", false); set(v) = p.edit().putBoolean("uygulandi", v).apply()
    /** Kilit ekranı saatini ve saat başı değişimi canlı tutan ön plan servisi (Xiaomi'de varsayılan açık). */
    var saatServisi: Boolean get() = p.getBoolean("saatServisi", Degistirici.xiaomi); set(v) = p.edit().putBoolean("saatServisi", v).apply()
    var parallaxGuc: Int get() = p.getInt("pGuc", 2); set(v) = p.edit().putInt("pGuc", v).apply()
    /** Parallax hareketi (telefon eğildikçe kayma). Kapalıyken sensör kullanılmaz, resim sabit durur. */
    var parallaxAcik: Boolean get() = p.getBoolean("pAcik", true); set(v) = p.edit().putBoolean("pAcik", v).apply()
    /** 3B derinlik: fotoğraftaki kişi ayrı katman olur, arka plandan farklı kayar. */
    var derinlik: Boolean get() = p.getBoolean("derinlik", true); set(v) = p.edit().putBoolean("derinlik", v).apply()

    /** Görsele özel yerleşim: [saat konumu, söz konumu (0 otomatik, 1 üst, 2 orta, 3 alt), saat stili (-1 genel ayar)]. */
    fun yerlesim(id: String): IntArray = p.getString("y_$id", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 3 }?.toIntArray() ?: intArrayOf(0, 0, -1)
    fun kaydetYerlesim(id: String, y: IntArray) = p.edit().putString("y_$id", y.joinToString(",")).apply()
    /** Elle düzenleme: saat grubunun merkezi (ekran oranı) ve büyüklüğü [cx, cy, ölçek]; yoksa otomatik yer. */
    fun serbest(id: String): FloatArray? = p.getString("sb_$id", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
    fun kaydetSerbest(id: String, v: FloatArray?) = p.edit().apply { if (v == null) remove("sb_$id") else putString("sb_$id", v.joinToString(",")) }.apply()
    /** Eklenen fotoğrafta görünen alan: [yakınlık (1 = ekranı tam doldurur), odak x, odak y (0-1)]. */
    fun kirp(id: String): FloatArray? = p.getString("kr_$id", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
    fun serbestSoz(id: String): FloatArray? = p.getString("ss_$id", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
    fun kaydetSerbestSoz(id: String, v: FloatArray?) = p.edit().apply { if (v == null) remove("ss_$id") else putString("ss_$id", v.joinToString(",")) }.apply()
    fun kaydetKirp(id: String, v: FloatArray?) = p.edit().apply { if (v == null) remove("kr_$id") else putString("kr_$id", v.joinToString(",")) }.apply()

    fun gorseller(): MutableList<Gorsel> {
        val s = p.getString("gorseller", null) ?: return varsayilanGorseller(ctx)
        val a = JSONArray(s)
        return MutableList(a.length()) { i -> a.getJSONObject(i).let {
            Gorsel(it.getString("id"), it.getString("ad"), it.optString("uri").ifEmpty { null }, it.optInt("sahne", -1), it.getBoolean("acik")) } }
    }
    fun kaydetGorseller(l: List<Gorsel>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("id", it.id).put("ad", it.ad).put("uri", it.uri ?: "").put("sahne", it.sahne).put("acik", it.acik)) }
        p.edit().putString("gorseller", a.toString()).apply()
    }
    fun sozler(): MutableList<Soz> {
        val s = p.getString("sozler", null) ?: return hazirSozler(ctx).map { it.copy() }.toMutableList()
        val a = JSONArray(s)
        return MutableList(a.length()) { i -> a.getJSONObject(i).let {
            Soz(it.getString("id"), it.getString("metin"), it.getString("kisi"), it.optString("kaynak"), it.getString("durum"), it.getBoolean("acik"), it.optString("kategori")) } }
    }
    fun kaydetSozler(l: List<Soz>) {
        val a = JSONArray(); l.forEach { a.put(sozJson(it)) }
        p.edit().putString("sozler", a.toString()).apply()
    }
    private fun sozJson(it: Soz) = JSONObject().put("id", it.id).put("metin", it.metin).put("kisi", it.kisi).put("kaynak", it.kaynak).put("durum", it.durum).put("acik", it.acik).put("kategori", it.kategori)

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

    /** Sıradaki görsele geçer; hiçbir görsel seçili değilse eldeki görsel kalır (duvar kâğıdı boş zemine dönmez). */
    fun gorselIlerle(gl: List<Gorsel>) { val i = sec(gl, { it.acik }, gorselRastgele, gIndex); if (i >= 0) gIndex = i }

    companion object {
        const val SAAT_YOK = 0; const val SAAT_DIJITAL = 1; const val SAAT_ANALOG = 2; const val SAAT_YAPRAK = 3; const val SAAT_DEV = 4
        /** Hazır görsel takımı değişince artar: eski hazır görseller kayıtlı listeden temizlenir. */
        const val VARLIK_SURUM = 4
        const val HEDEF_KILIT = 0; const val HEDEF_ANA = 1; const val HEDEF_IKISI = 2
        val SAHNE_ADLARI = listOf("Sade: Ahşap", "Sade: Gece mavisi", "Sade: Eski kâğıt", "Sade: Al sancak", "Sade: Sis")
        /** Eski sabit saatli/takvimli sahneler kaldırıldı (v1.0 derleme 100+): liste boş. */
        val FOTOGRAFLAR = emptyList<Pair<String, String>>()

        fun varsayilanGorseller(ctx: Context) = (yeniGorseller(ctx).map { it.copy() } + FOTOGRAFLAR.mapIndexed { i, f -> Gorsel("f$i", f.second, "asset:sahneler/${f.first}", -1) } +
            SAHNE_ADLARI.mapIndexed { i, ad -> Gorsel("s$i", ad, null, i, false) }).toMutableList()

        @Volatile private var hazirOnbellek: List<Soz>? = null
        /** Hazır söz havuzu: assets/sozler.tsv (metin, kişi, kaynak, durum v/k, kategori). */
        fun hazirSozler(ctx: Context): List<Soz> = hazirOnbellek ?: runCatching {
            ctx.assets.open("sozler.tsv").bufferedReader(Charsets.UTF_8).readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .mapIndexedNotNull { i, satir -> val a = satir.split('\t'); if (a.size < 5) null else Soz("h$i", a[0], a[1], a[2], a[3], true, a[4]) }
        }.getOrElse { emptyList() }.also { hazirOnbellek = it }
    }
}

/** Atatürk fotoğrafları: Wikimedia Commons'taki kamu malı (public domain) fotoğraflar; künyeler assets/ataturk/kaynaklar.tsv içinde. */
object Ataturk {
    class Foto(val dosya: String, val baslik: String, val yil: String, val lisans: String)
    @Volatile private var l: List<Foto>? = null
    fun liste(ctx: Context): List<Foto> = l ?: runCatching {
        ctx.assets.open("ataturk/kaynaklar.tsv").bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { s -> val a = s.split('\t'); if (a.size < 4) null else Foto(a[0], a[1], a[2], a[3]) }
    }.getOrElse { emptyList() }.also { l = it }
    fun bul(ctx: Context, uri: String?): Foto? = if (uri == null || !uri.startsWith("asset:ataturk/")) null else liste(ctx).firstOrNull { "asset:ataturk/${it.dosya}" == uri }
}

/** Kendi saat kadranı ve takvim yaprağı olan sahneler. Konumlar görsele oranla (0-1): assets/sahneler/yerler.tsv */
object Sahneler {
    /** fl..fb: masadaki/duvardaki boş çerçevenin iç alanı (yoksa 0); içine saatlik bir Atatürk fotoğrafı yerleştirilir. */
    class Yer(val ad: String, val cx: Float, val cy: Float, val r: Float, val tl: Float, val tt: Float, val tr: Float, val tb: Float,
              val fl: Float = 0f, val ft: Float = 0f, val fr: Float = 0f, val fb: Float = 0f)
    @Volatile private var m: Map<String, Yer>? = null
    fun liste(ctx: Context): Map<String, Yer> = m ?: LinkedHashMap<String, Yer>().also { h ->
        runCatching { ctx.assets.open("sahneler/yerler.tsv").bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .forEach { s -> val a = s.split('\t'); if (a.size >= 9) h[a[0]] = Yer(a[1], a[2].toFloat(), a[3].toFloat(), a[4].toFloat(), a[5].toFloat(), a[6].toFloat(), a[7].toFloat(), a[8].toFloat(),
                if (a.size >= 13) a[9].toFloat() else 0f, if (a.size >= 13) a[10].toFloat() else 0f, if (a.size >= 13) a[11].toFloat() else 0f, if (a.size >= 13) a[12].toFloat() else 0f) } }
        m = h }
    fun bul(ctx: Context, uri: String?): Yer? = if (uri == null || !uri.startsWith("asset:sahneler/")) null else liste(ctx)[uri.removePrefix("asset:sahneler/")]
}

/** APK içindeki dosyayı açar. Hazır görseller derlemede WebP'ye çevrilir; adları (kayıtlı ayarlarda da) .jpg kalır, burada .webp karşılığı açılır. */
fun varlikAc(ctx: Context, ad: String): java.io.InputStream {
    if (ad.endsWith(".jpg")) try { return ctx.assets.open(ad.removeSuffix(".jpg") + ".webp") } catch (_: java.io.FileNotFoundException) {}
    return ctx.assets.open(ad)
}

@Volatile private var yeniOnbellek: List<Gorsel>? = null
/** APK ile gelen yeni görseller: önce Atatürk fotoğrafları, sonra canlı saatli sahneler. */
fun yeniGorseller(ctx: Context): List<Gorsel> = yeniOnbellek ?: (Ataturk.liste(ctx).map { a -> Gorsel("a${a.dosya}", "Atatürk" + (if (a.yil.isNotBlank()) " · ${a.yil}" else ""), "asset:ataturk/${a.dosya}", -1) } +
    Sahneler.liste(ctx).map { (d, y) -> Gorsel("n$d", y.ad, "asset:sahneler/$d", -1, !d.startsWith("yeni")) }).also { yeniOnbellek = it }

/** Görsel + saat + söz katmanlarını tek bir bitmap'e çizer. Bütün ölçüler ekranın kısa kenarına oranlanır: her telefonda aynı oranda görünür. */
object Cizici {
    private val GUNLER = arrayOf("Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi")
    private val AYLAR = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
    val TEMA_RENK = intArrayOf(0xFFC8102E.toInt(), 0xFF7CC4FF.toInt(), 0xFF8A5A2B.toInt(), 0xFFD0405A.toInt(), 0xFFE2574C.toInt())
    val TEMA_ADLARI = listOf("Cumhuriyet Klasik", "Gece Cam", "Sepya Arşiv", "Dinamik", "Yumuşak Beyaz")
    val TEMA_YAZI: Array<Typeface> = arrayOf(Typeface.create("serif", Typeface.NORMAL), Typeface.create("sans-serif-thin", Typeface.NORMAL),
        Typeface.create("serif-monospace", Typeface.NORMAL), Typeface.create("sans-serif-condensed", Typeface.NORMAL), Typeface.create("sans-serif-light", Typeface.NORMAL))
    /** Her temanın önerdiği saat stili: tema seçilince bu stil gelir, sonra değiştirilebilir. */
    val TEMA_SAAT = intArrayOf(Store.SAAT_DIJITAL, Store.SAAT_DEV, Store.SAAT_YAPRAK, Store.SAAT_ANALOG, Store.SAAT_DIJITAL)
    val KONUM_AD = listOf("Otomatik (boş alana göre)", "Üst", "Orta", "Alt")

    /** Ölçü birimi: ekranın kısa kenarı (çok geniş ekranlarda yüksekliğin yarısı). */
    fun birim(w: Int, h: Int) = minOf(w.toFloat(), h * .5f)

    fun arkaPlanKucuk(ctx: Context, g: Gorsel, w: Int = 108, h: Int = 192): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); arkaPlan(ctx, Canvas(b), w, h, g); return b
    }

    /** katman: 0 = hepsi, 1 = yalnızca arka plan (parallax arka katmanı), 2 = yalnızca saat, tarih ve söz (saydam ön katman). */
    /** Xiaomi kilit ekranı: saati telefon gösterir (sol üst); takvim yaprağı onun sağında, fotoğraf ve söz altta. onizleme=true ise telefon saatinin yeri de çizilir. */
    fun xiaomiKilit(ctx: Context, w: Int, h: Int, g: Gorsel?, s: Soz?, st: Store, onizleme: Boolean): Bitmap {
        val bmp = ciz(ctx, w, h, g, s, st, saatCiz = false, ibre = true, kilit = true, tamZorla = true)
        val c = Canvas(bmp)
        c.drawRect(0f, 0f, w.toFloat(), h * .38f, Paint().apply { shader = LinearGradient(0f, 0f, 0f, h * .38f, 0x99000000.toInt(), 0, Shader.TileMode.CLAMP) })
        val k = Calendar.getInstance()
        // Telefonun kendi saati: 0 ortada büyük (takvim onun altına), 1-2 sol üstte (takvim sağ üste). Ayarlar > Telefon saatinin yeri.
        val orta = st.telSaat == 0
        if (Sahneler.bul(ctx, g?.uri) == null) {
            var yh = h * (if (orta) .15f else .2f); var yw = minOf(w * .4f, yh * .92f)
            var yx = if (orta) (w - yw) / 2f else w * .94f - yw; var yy = if (orta) h * .245f else h * .115f
            // Hazır Atatürk fotoğrafı ekranı tam kaplar: takvim başa binmeyecek boş yere (ortada, sağ/sol üstte ya da sözün yanında) konur.
            if (orta && Ataturk.bul(ctx, g?.uri) != null) xiaomiGeo(ctx, w, h, g!!.uri!!)?.let { x -> yx = x[4]; yy = x[5]; yw = x[6]; yh = x[7] }
            saatGrubu(c, w, h, yx + yw / 2f, yy + yh / 2f) { yaprak(it, yx, yy, yw, yh, st.tema, k, GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1], true) }
        }
        if (onizleme) {
            val cc = ogeUst.get() ?: c // parallax önizlemesinde telefon saati taslağı da sabit üst katmanda
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = h * .062f; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); setShadowLayer(h * .004f, 0f, 0f, 0x66000000) }
            val saatYazi = "%02d:%02d".format(k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
            if (orta) {
                p.textAlign = Paint.Align.CENTER
                p.textSize = h * .022f; cc.drawText("${GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1]}, ${k.get(Calendar.DAY_OF_MONTH)} ${AYLAR[k.get(Calendar.MONTH)]}", w / 2f, h * .105f, p)
                p.textSize = h * .085f; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); cc.drawText(saatYazi, w / 2f, h * .215f, p)
                p.textSize = h * .017f; p.alpha = 190; p.typeface = Typeface.DEFAULT; cc.drawText("telefonun saati", w / 2f, h * .075f, p)
            } else {
                cc.drawText(saatYazi, w * .065f, h * .185f, p)
                cc.drawText("${k.get(Calendar.DAY_OF_MONTH)}/${k.get(Calendar.MONTH) + 1}", w * .065f, h * .255f, p)
                p.textSize = h * .02f; p.alpha = 190; cc.drawText("telefonun saati", w * .065f, h * .29f, p)
            }
        }
        return bmp
    }

    fun ciz(ctx: Context, w: Int, h: Int, g: Gorsel?, s: Soz?, st: Store, saatCiz: Boolean = true, temaOver: Int = -1, saatOver: Int = -1, katman: Int = 0, ibre: Boolean = saatCiz, kilit: Boolean = false, tamZorla: Boolean = false): Bitmap {
        val tema = if (temaOver >= 0) temaOver else st.tema
        val y = if (g != null) st.yerlesim(g.id) else intArrayOf(0, 0, -1)
        val saatStili = when { saatOver >= 0 -> saatOver; y[2] >= 0 -> y[2]; else -> st.saatStili }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        serbestT.set(g?.let { gg -> HashMap<String, FloatArray>().apply { st.serbest(gg.id)?.let { put("saat", it) }; st.serbestSoz(gg.id)?.let { put("soz", it) } } })
        val kr = if (g?.uri?.startsWith("asset:") == false) st.kirp(g!!.id) else null
        val foto = Ataturk.bul(ctx, g?.uri)
        if (foto != null) {
            val uri = g!!.uri!!
            if (st.fotoTamEkran || tamZorla) {
                // Kilit ekranında telefonun büyük saati ortada durur: kartlar üst bölgeye, yüz ortaya, söz alta.
                // Kilit ekranı önizlemeyle birebir aynı: kullanıcının yerleşim ayarı her yerde geçerli.
                if (katman != 2) fotoTam(ctx, c, w, h, uri, st, if (saatCiz) saatStili else Store.SAAT_YOK, y[0] == 1)
                if (katman != 1) fotoTamUst(ctx, uri, c, w, h, s, st, tema, if (saatCiz) saatStili else Store.SAAT_YOK, y[0] == 1, foto)
                return bmp
            }
            val ters = y[0] == 3
            val k = fotoKutu(ctx, uri, w, h, ters)
            if (katman != 2) fotoZemin(ctx, c, w, h, uri)
            if (katman != 1) { fotoCerceve(ctx, c, w, h, uri, k); fotoUst(c, w, h, k, s, st, tema, if (saatCiz) saatStili else Store.SAAT_YOK, ters, foto) }
            return bmp
        }
        val sahne = if (st.sahneSaati) Sahneler.bul(ctx, g?.uri) else null
        // Duvar saati üstte olan sahneler: telefonun saati ortadaysa sahne aşağı alınır, duvar saati onun altında kalır.
        val asagi = sahne != null && tamZorla && st.telSaat == 0 && sahne.cy < .3f
        val analiz: FloatArray
        var yer: FloatArray? = null // sahnenin ekrandaki yeri, ekrana oranla: [genişlik, yükseklik, x, y]
        if (katman != 2) {
            val r = arkaPlan(ctx, c, w, h, g, sahne, kr, asagi)
            if (r != null) yer = floatArrayOf(r[0] / w, r[1] / h, r[2] / w, r[3] / h)
            if (sahne != null && r != null) { cerceveFoto(ctx, c, sahne, r); sahneSaati(c, sahne, r, tema, ibre) }
            analiz = sakinlik(bmp)
            if (katman == 1) return bmp
        } else {
            val kb = Bitmap.createBitmap(maxOf(1, w / 6), maxOf(1, h / 6), Bitmap.Config.ARGB_8888)
            arkaPlan(ctx, Canvas(kb), kb.width, kb.height, g, sahne, kr, asagi)?.let { r -> yer = floatArrayOf(r[0] / kb.width, r[1] / kb.height, r[2] / kb.width, r[3] / kb.height) }
            analiz = sakinlik(kb); kb.recycle()
        }
        val u = birim(w, h)
        val golge = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x66000000, 0x00000000, 0x00000000, 0x88000000.toInt()), floatArrayOf(0f, .35f, .55f, 1f), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), golge)
        val saatVar = saatCiz && saatStili != Store.SAAT_YOK && (sahne == null || y[2] >= 0)
        var (sk, zk) = konumlar(analiz, y[0], y[1], saatVar)
        if (sahne != null && y[1] == 0) zk = 2
        if (saatVar) saatGrubu(c, w, h, w / 2f, h * floatArrayOf(.19f, .45f, .72f)[sk.coerceIn(0, 2)]) { saat(it, w, h, u, tema, saatStili, sk) }
        // Saati ve takvimi altta olan sahnelerde söz, eşyaların hemen üstündeki boş duvara konur (telefon saati ortada büyük değilse).
        // Saati ve takvimi altta olan sahnelerde üst kısım telefonun saatine bırakılır; söz eşyaların altındaki masaya sığdırılır.
        if (sahne != null && y[1] == 0) {
            val yr = yer ?: floatArrayOf(1f, 1f, 0f, 0f)
            fun ey(v: Float) = yr[3] + v * yr[1]
            val saatR = sahne.r * yr[0] * w / h
            val altK = maxOf(ey(sahne.cy) + saatR, if (sahne.tr > sahne.tl) ey(sahne.tb) else 0f, if (sahne.fb > sahne.ft) ey(sahne.fb) else 0f)
            var ustK = ey(sahne.cy) - saatR
            if (sahne.tr > sahne.tl) ustK = minOf(ustK, ey(sahne.tt))
            if (sahne.fb > sahne.ft) ustK = minOf(ustK, ey(sahne.ft))
            val altS = if (asagi) .89f else .855f
            val altB = maxOf(altK + .015f, .44f); val altBos = altS - altB; val ustBos = ustK - .02f - .44f
            if (altBos >= .08f && altBos >= ustBos) { if (s != null) sozBlok(c, w, u, s, st, tema, h * altB, h * altS); return bmp }
            if (ustBos >= .08f) { if (s != null) sozBlok(c, w, u, s, st, tema, h * .44f, h * (ustK - .02f)); return bmp }
        }
        if (s != null) soz(c, w, h, u, s, st, tema, zk)
        return bmp
    }

    /** Üst, orta ve alt bantların kalabalığı (parlaklık değişimi): düşük değer = boş alan, yazıya uygun. */
    private fun sakinlik(b: Bitmap): FloatArray {
        val bant = floatArrayOf(.05f, .35f, .62f, .92f); val sonuc = FloatArray(3)
        val adim = maxOf(1, b.width / 36)
        for (i in 0 until 3) {
            var n = 0; var top = 0.0; var kare = 0.0; var kenar = 0.0
            var yy = (b.height * bant[i]).toInt()
            while (yy < (b.height * bant[i + 1]).toInt()) {
                var xx = 0; var once = -1.0
                while (xx < b.width) { val p = b.getPixel(xx, yy); val l = Color.red(p) * .3 + Color.green(p) * .59 + Color.blue(p) * .11
                    top += l; kare += l * l; if (once >= 0) kenar += abs(l - once); once = l; n++; xx += adim }
                yy += adim
            }
            val nn = maxOf(1, n); val ort = top / nn
            sonuc[i] = (sqrt(maxOf(0.0, kare / nn - ort * ort)) + kenar / nn * 2).toFloat()
        }
        return sonuc
    }

    /** Saat ve söz için bant seçer: 0 üst, 1 orta, 2 alt. Kullanıcı seçimi (1-3) varsa o kullanılır. */
    private fun konumlar(p: FloatArray, saatY: Int, sozY: Int, saatVar: Boolean): Pair<Int, Int> {
        // Otomatikte üst bölge hiç kullanılmaz: orası telefonun kendi kilit saatine (Xiaomi vb.) ayrılır.
        val sk = if (saatY > 0) saatY - 1 else 2
        var zk = if (sozY > 0) sozY - 1 else if (saatVar) 1 else 2
        if (saatVar && zk == sk) zk = if (sk == 2) 0 else 2
        return sk to zk
    }

    /** Bellek sınırlı önbellek (yüksek çözünürlüklü fotoğraflar büyük yer kaplar). */
    private val onbellek = object : android.util.LruCache<String, Bitmap>(40 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val yuzler = HashMap<String, RectF?>()

    /** Fotoğraftaki yüzleri bulur (Android FaceDetector). Dönüş: bütün yüzleri (saç ve çene dahil) içine alan kutu, görsele oranla (0-1); bulunamazsa null. */
    private fun yuz(b: Bitmap, anahtar: String): RectF? {
        synchronized(yuzler) { if (yuzler.containsKey(anahtar)) return yuzler[anahtar] }
        val sonuc = runCatching {
            val s = minOf(1f, 640f / maxOf(b.width, b.height))
            var ww = (b.width * s).toInt(); if (ww % 2 == 1) ww--
            val hh = (b.height * s).toInt()
            val k = Bitmap.createBitmap(ww, hh, Bitmap.Config.RGB_565)
            Canvas(k).drawBitmap(b, null, Rect(0, 0, ww, hh), Paint(Paint.FILTER_BITMAP_FLAG))
            val dizi = arrayOfNulls<android.media.FaceDetector.Face>(5)
            val n = android.media.FaceDetector(ww, hh, 5).findFaces(k, dizi)
            k.recycle()
            if (n <= 0) null else {
                val fl = dizi.filterNotNull()
                val enb = fl.maxOf { it.eyesDistance() }
                var r: RectF? = null
                for (f in fl) {
                    val e = f.eyesDistance()
                    if (e < enb * .45f) continue // arkadaki küçük yüzler
                    val p = PointF(); f.getMidPoint(p)
                    val kutu = RectF((p.x - e * 1.3f) / ww, (p.y - e * 2.9f) / hh, (p.x + e * 1.3f) / ww, (p.y + e * 2.1f) / hh) // üst: saç ve kalpak da dahil
                    if (r == null) r = kutu else r.union(kutu)
                }
                r
            }
        }.getOrNull()
        synchronized(yuzler) { yuzler[anahtar] = sonuc }
        return sonuc
    }

    private val planlar = HashMap<String, FloatArray>()
    private val xGeo = HashMap<String, FloatArray>()

    /** Xiaomi düzeni (telefon saati ortada), hazır fotoğraf: fotoğraf ekranı tam kaplar; takvim ve söz başın dışındaki yere konur.
     *  Dönüş: [ox, oy, dw, dh, takvimX, takvimY, takvimG, takvimY_boy, sozUst, sozAlt, sozX0, sozX1] (piksel). */
    fun xiaomiGeo(ctx: Context, w: Int, h: Int, uri: String): FloatArray? {
        val anahtar = "$uri|$w|$h"
        synchronized(xGeo) { xGeo[anahtar]?.let { return it } }
        val b = yukle(ctx, uri, w, h) ?: return null
        val f = hazirYuz(ctx, uri) ?: yuz(b, uri) ?: TAHMINI_YUZ
        var olcek = max(w / b.width.toFloat(), h / b.height.toFloat())
        // Baş telefonun saatinin altında (.31h) başlamalı. Fotoğrafta başın üstünde yeterli boşluk yoksa fotoğraf alta yaslanıp
        // küçültülür (genişliği ekranı doldurmaya devam eder); üstte kalan şerit fotoğrafın üst kenar renkleriyle doldurulur.
        val hedef = h * .31f
        if (h - (1f - f.top) * b.height * olcek < hedef - h * .02f) {
            val k = (h - hedef) / ((1f - f.top) * b.height)
            olcek = maxOf(k, w / b.width.toFloat())
        }
        // Yakın çekimde baş (saç üstünden çeneye) en çok .415h: çene söz kutusunun üstünde kalır, söz ağza binmez.
        olcek = maxOf(minOf(olcek, h * .415f / (f.height() * b.height)), w / b.width.toFloat())
        val dw = b.width * olcek; val dh = b.height * olcek
        val ox = (w * .5f - f.centerX() * dw).coerceIn(minOf(w - dw, 0f), 0f)
        var oy = hedef - f.top * dh
        // Altta boşluk kalırsa fotoğraf, çene .73h'yi geçmeyecek kadar aşağı alınır; kalan boşluğu altDoldur kapatır.
        if (oy + dh < h) oy += minOf(h - (oy + dh), h * .73f - (oy + f.bottom * dh)).coerceAtLeast(0f)
        val bas = RectF(ox + f.left * dw, oy + f.top * dh, ox + f.right * dw, oy + f.bottom * dh)
        val pay = h * .012f
        fun carpar(r: RectF) = RectF.intersects(RectF(r.left - pay, r.top - pay, r.right + pay, r.bottom + pay), bas)
        val yh = h * .15f; val yw = minOf(w * .4f, yh * .92f); val yh2 = h * .11f; val yw2 = yh2 * .92f
        val adaylar = listOf(RectF((w - yw) / 2f, h * .245f, (w + yw) / 2f, h * .245f + yh),
            RectF(w * .95f - yw2, h * .235f, w * .95f, h * .235f + yh2), RectF(w * .05f, h * .235f, w * .05f + yw2, h * .235f + yh2))
        val sozUst = (bas.bottom + h * .015f).coerceIn(h * .58f, h * .765f); val sozAlt = h * .89f
        val ust = adaylar.firstOrNull { !carpar(it) }
        val sonuc = if (ust != null) floatArrayOf(ox, oy, dw, dh, ust.left, ust.top, ust.width(), ust.height(), sozUst, sozAlt, w * .07f, w * .93f)
        else { val th = minOf(yh2, sozAlt - sozUst - h * .01f); val tw = th * .92f
            floatArrayOf(ox, oy, dw, dh, w * .05f, sozUst + (sozAlt - sozUst - th) / 2f, tw, th, sozUst, sozAlt, w * .05f + tw + w * .03f, w * .95f) }
        synchronized(xGeo) { xGeo[anahtar] = sonuc }
        return sonuc
    }
    private val TAHMINI_YUZ = RectF(.25f, .05f, .75f, .45f)
    @Volatile private var yuzTablo: Map<String, RectF>? = null
    /** Hazır Atatürk görsellerinde baş kutusu elle ölçülüp assets/ataturk/yuzler.tsv'de tutulur (yüz tanıma yandan/kalpaklı portrelerde yanılıyor). */
    fun hazirYuz(ctx: Context, uri: String): RectF? {
        if (!uri.startsWith("asset:ataturk/")) return null
        val t = yuzTablo ?: runCatching { ctx.assets.open("ataturk/yuzler.tsv").bufferedReader(Charsets.UTF_8).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { l -> val p = l.split('\t')
                if (p.size < 5) null else ("asset:ataturk/" + p[0]) to RectF(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat()) }.toMap() }
            .getOrDefault(emptyMap()).also { yuzTablo = it }
        return t[uri]
    }

    /** Saat kartının gerçek yüksekliği (saatBandi ile aynı hesap). */
    private fun kartH(w: Int, u: Float, bh: Float, stil: Int): Float =
        if (stil == Store.SAAT_YOK || stil == Store.SAAT_YAPRAK) minOf(bh * .95f, u * .6f)
        else minOf(bh * .92f, u * .62f, w * .9f / ((if (stil == Store.SAAT_ANALOG || stil == Store.SAAT_DEV) .86f else 1.25f) + 1f))

    /** Fotoğraf yerleşim planı: [kart üstü, kart altı, yüz bandı üstü, yüz bandı altı] (piksel). Kartlar sözün hemen üstüne oturur; yüz sığmazsa kartlar kendiliğinden küçülür. Üstteki ~.34h telefonun saat/tarih/hava sütununa bırakılır. */
    private fun plan(ctx: Context, w: Int, h: Int, uri: String, st: Store, stil: Int, ust: Boolean): FloatArray {
        val anahtar = "$uri|$w|$h|$stil|$ust|${st.saatBoyut}|${st.telSaat}"
        synchronized(planlar) { planlar[anahtar]?.let { return it } }
        val u = birim(w, h)
        val ustSinir = h * .34f
        // Xiaomi düzeninde (saatsiz) telefon saati ortadaysa takvim yaprağı .245-.395h'de durur: yüz/kalpak onun altından başlar.
        val sonuc: FloatArray = if (stil == Store.SAAT_YOK) (if (st.telSaat == 0) floatArrayOf(h * .70f, h * .70f, h * .41f, h * .70f) else floatArrayOf(h * .6f, h * .6f, ustSinir, h * .6f))
        else if (ust) {
            val e = listOf(0f, .5f, 1f)[st.saatBoyut.coerceIn(0, 2)]
            val bb = h * (.23f + .07f * e)
            floatArrayOf(h * .115f, bb, maxOf(ustSinir, bb + h * .01f), h * .6f)
        } else {
            val b = yukle(ctx, uri, w, h); val f = b?.let { hazirYuz(ctx, uri) ?: yuz(it, uri) ?: TAHMINI_YUZ }
            val dolgu = if (b != null) max(w / b.width.toFloat(), h / b.height.toFloat()) else 1f
            val yuzH = if (b != null && f != null) f.height() * b.height * dolgu else 0f
            val bb = h * .76f
            var r = floatArrayOf(h * .6f, bb, ustSinir, h * .585f)
            for (seviye in st.saatBoyut.coerceIn(0, 2) downTo minOf(1, st.saatBoyut.coerceIn(0, 2))) {
                val bt = bb - kartH(w, u, h * (.12f + .06f * seviye), stil) / .92f
                r = floatArrayOf(bt, bb, ustSinir, bt - h * .015f)
                if (yuzH <= (r[3] - r[2]) * .96f) break
            }
            r
        }
        synchronized(planlar) { planlar[anahtar] = sonuc }
        return sonuc
    }

    /** Tam ekran Atatürk fotoğrafı: yüz, telefon saati ile kartlar arasındaki boş banda gelir; üstte ve altta kalan boşluk fotoğrafın kenar renkleriyle dolar. */
    private fun fotoTam(ctx: Context, c: Canvas, w: Int, h: Int, uri: String, st: Store, stil: Int, ust: Boolean) {
        val b = yukle(ctx, uri, w, h) ?: run { c.drawColor(0xFF1A1410.toInt()); return }
        if (stil == Store.SAAT_YOK && st.telSaat == 0) xiaomiGeo(ctx, w, h, uri)?.let { x ->
            val fp = Paint(Paint.FILTER_BITMAP_FLAG)
            c.drawBitmap(b, null, RectF(x[0], x[1], x[0] + x[2], x[1] + x[3]), fp)
            val basUst = (hazirYuz(ctx, uri) ?: TAHMINI_YUZ).top
            if (x[1] > .5f) ustDoldur(c, b, w, x[0], x[1], x[2], (basUst * x[3] * .9f).coerceIn(h * .015f, h * .09f), basUst * .6f)
            if (x[1] + x[3] < h - .5f) altDoldur(c, b, w, h, x[0], x[1] + x[3], x[2])
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
                intArrayOf(0x55000000, 0x00000000, 0x00000000, 0x99000000.toInt(), 0xD9000000.toInt()), floatArrayOf(0f, .2f, .55f, .75f, 1f), Shader.TileMode.CLAMP) })
            return }
        val p = plan(ctx, w, h, uri, st, stil, ust)
        val hedefY = (p[2] + p[3]) / 2f
        val f = hazirYuz(ctx, uri) ?: yuz(b, uri) ?: TAHMINI_YUZ // yüz bulunamazsa portre fotoğrafında başın olağan yeri
        // Yüz banda sığmıyorsa fotoğraf küçülür, ama ekran genişliğinin altına inmez (yanlarda boşluk kalmaz); yine sığmazsa çene kartların üstünde kalır.
        var olcek = max(w / b.width.toFloat(), h / b.height.toFloat())
        val sig = (p[3] - p[2]) * .96f
        olcek = max(minOf(olcek, sig / (f.height() * b.height)), w / b.width.toFloat())
        val dw = b.width * olcek; val dh = b.height * olcek
        val ox = (w * .5f - f.centerX() * dw).coerceIn(minOf(w - dw, 0f), 0f)
        val oy = if (f.height() * dh > sig) p[3] - f.bottom * dh else hedefY - f.centerY() * dh
        c.drawBitmap(b, null, RectF(ox, oy, ox + dw, oy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        // Üstte ya da altta kalan boşluk fotoğrafın kendi kenar renkleriyle, belirgin çizgi bırakmadan dolar.
        if (oy > .5f) ustDoldur(c, b, w, ox, oy, dw, (f.top * dh * .9f).coerceIn(h * .015f, h * .09f), f.top * .6f)
        if (oy + dh < h - .5f) altDoldur(c, b, w, h, ox, oy + dh, dw)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x66000000, 0x00000000, 0x00000000, 0xA6000000.toInt(), 0xE6000000.toInt()), floatArrayOf(0f, .2f, .5f, .7f, 1f), Shader.TileMode.CLAMP) })
    }

    /** Görselin üst (ya da alt) şeridinin 6 noktalı yumuşak yatay renk geçişi. */
    private fun kenarRengi(b: Bitmap, ust: Boolean, pay: Float): Bitmap {
        val sh = (b.height * pay).toInt().coerceIn(2, b.height)
        val serit = Bitmap.createBitmap(b, 0, if (ust) 0 else b.height - sh, b.width, sh)
        val ara = Bitmap.createScaledBitmap(serit, 48, 4, true); if (serit !== b && serit !== ara) serit.recycle()
        val renk = Bitmap.createScaledBitmap(ara, 6, 1, true); if (renk !== ara) ara.recycle()
        return renk
    }

    /** Görsel aşağı kaydırılınca üstte kalan boşluk (0..oy) üst şeridin renkleriyle dolar ve [gecis] boyunca görsele kaynaşır.
     *  Geçiş ve şerit başın üstünde biter: saç/kalpak solmaz, rengi yukarı akmaz. */
    private fun ustDoldur(c: Canvas, b: Bitmap, w: Int, ox: Float, oy: Float, dw: Float, gecis: Float, serit: Float) {
        val renk = kenarRengi(b, true, minOf(.04f, serit)); val son = oy + gecis
        val kat = c.saveLayer(0f, 0f, w.toFloat(), son, null)
        c.drawBitmap(renk, null, RectF(ox, 0f, ox + dw, son), Paint(Paint.FILTER_BITMAP_FLAG))
        c.drawRect(0f, 0f, w.toFloat(), son, Paint().apply {
            shader = LinearGradient(0f, oy, 0f, son, 0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        c.restoreToCount(kat); renk.recycle()
    }

    /** Küçültülen yakın çekimin altında kalan boşluk (alt..h): alt şeridin renkleri, aşağı doğru koyulaşarak. */
    private fun altDoldur(c: Canvas, b: Bitmap, w: Int, h: Int, ox: Float, alt: Float, dw: Float) {
        val renk = kenarRengi(b, false, .03f); val bas = alt - h * .08f
        val kat = c.saveLayer(0f, bas, w.toFloat(), h.toFloat(), null)
        c.drawBitmap(renk, null, RectF(ox, bas, ox + dw, h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        c.drawColor(0x80000000.toInt())
        c.drawRect(0f, bas, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, bas, 0f, alt, 0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        c.restoreToCount(kat); renk.recycle()
    }

    /** Tam ekran fotoğrafta saat/takvim ve söz: kartlar sözün hemen üstünde, saat "Üst" seçilirse saat üstte. */
    private fun fotoTamUst(ctx: Context, uri: String, c: Canvas, w: Int, h: Int, s: Soz?, st: Store, tema: Int, stil: Int, ust: Boolean, foto: Ataturk.Foto) {
        val u = birim(w, h); val cal = Calendar.getInstance(Locale("tr"))
        val p = plan(ctx, w, h, uri, st, stil, ust); val bt = p[0]; val bb = p[1]
        val kp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88FFFFFF.toInt(); textSize = u * .024f; textAlign = Paint.Align.CENTER }
        val kunye = "Atatürk" + (if (foto.yil.isNotBlank()) ", ${foto.yil}" else "") + " · Wikimedia Commons · YZ ile renklendirildi"
        if (stil == Store.SAAT_YOK && st.telSaat == 0) xiaomiGeo(ctx, w, h, uri)?.let { x ->
            c.drawText(kunye, w / 2f, h * .965f, kp)
            if (s != null) sozBlok(c, w, u, s, st, tema, x[8] + h * .02f, x[9], x[10], x[11]); return }
        if (stil == Store.SAAT_YOK) { c.drawText(kunye, w / 2f, p[3] + h * .005f, kp); if (s != null) sozBlok(c, w, u, s, st, tema, p[3] + h * .02f, if (st.telSaat == 0) h * .89f else h * .855f); return }
        c.drawText(kunye, w / 2f, if (ust) bb + u * .04f else bt - u * .02f, kp)
        saatGrubu(c, w, h, w / 2f, (bt + bb) / 2f) { saatBandi(it, w, u, bt, bb, tema, stil, cal) }
        if (s != null) sozBlok(c, w, u, s, st, tema, if (ust) maxOf(h * .62f, bb + u * .09f) else bb + u * .05f, h * .855f)
    }

    /** Kullanıcı görseli (Galeri / Google Fotoğraflar) bir kez tam okunup uygulama klasörüne kopyalanır.
     *  Bulut fotoğrafları bazen yarım akış veriyor; yarım JPEG'in alt kısmı siyah çizildiği için kopya yalnız dosya tamsa saklanır. */
    fun yerelKopya(ctx: Context, u: String): java.io.File? {
        if (!u.startsWith("content:")) return null
        val dir = java.io.File(ctx.filesDir, "gorseller").apply { mkdirs() }
        val f = java.io.File(dir, Integer.toHexString(u.hashCode()) + "_" + u.length)
        if (f.length() > 0) return f
        val b = runCatching { ctx.contentResolver.openInputStream(Uri.parse(u))?.use { it.readBytes() } }.getOrNull() ?: return null
        if (!tamMi(b)) return null
        runCatching { val t = java.io.File(dir, f.name + ".tmp"); t.writeBytes(b); if (!t.renameTo(f)) t.delete() }
        return f.takeIf { it.length() > 0 }
    }
    /** JPEG'in sıkıştırılmış verisi bitiş işaretine (FF D9) kadar geliyorsa dosya tamdır. Segmentler tek tek geçilir;
     *  böylece sonuna video eklenmiş "hareketli fotoğraf" JPEG'leri de tam sayılır. Diğer biçimler kontrol edilmez. */
    fun tamMi(b: ByteArray): Boolean {
        if (b.size < 64) return false
        if (b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return true
        var i = 2
        while (i + 4 <= b.size) {
            if (b[i] != 0xFF.toByte()) return true
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xFF) { i++; continue }
            if (m == 0xD9) return true
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (m != 0xDA) { i += 2 + len; continue }
            var j = i + 2 + len; var sonraki = -1
            while (j + 1 < b.size) {
                if (b[j] == 0xFF.toByte()) {
                    val n = b[j + 1].toInt() and 0xFF
                    if (n == 0xD9) return true
                    if (n != 0 && n != 0xFF && n !in 0xD0..0xD7) { sonraki = j; break }
                }
                j++
            }
            if (sonraki < 0) return false
            i = sonraki
        }
        return false
    }

    /** Görseli ekran boyutuna yakın örnekleme ile açar; hazır görseller APK içindeki assets klasöründen gelir. */
    fun yukle(ctx: Context, u: String, w: Int, h: Int): Bitmap? {
        val anahtar = "$u@$w"
        onbellek.get(anahtar)?.let { return it }
        // Galeriden eklenen görsel uygulama klasörüne tam kopyalanmışsa oradan okunur; kopya alınamadıysa (yarım geldi) çizilmez, sonra yeniden denenir.
        val yerel = yerelKopya(ctx, u)
        if (u.startsWith("content:") && yerel == null) return null
        fun ac() = if (u.startsWith("asset:")) varlikAc(ctx, u.removePrefix("asset:")) else if (yerel != null) yerel.inputStream() else ctx.contentResolver.openInputStream(Uri.parse(u))
        return runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ac()?.use { BitmapFactory.decodeStream(it, null, o) }
            // Telefon kamerası dik fotoğrafı yan kaydedip yönünü JPEG'in EXIF bilgisine yazar; BitmapFactory bunu uygulamaz.
            val yon = if (yerel != null && o.outMimeType == "image/jpeg") runCatching { ac()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrNull() ?: 1 else 1
            val yan = yon in 5..8
            val gen = if (yan) o.outHeight else o.outWidth; val yuk = if (yan) o.outWidth else o.outHeight
            var ornek = 1
            while (gen / (ornek * 2) >= w && yuk / (ornek * 2) >= h) ornek *= 2
            ac()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = ornek }) }?.let { dogrult(it, yon) }
        }.getOrNull()?.also { onbellek.put(anahtar, it) }
    }

    /** EXIF yönüne göre (2-8) döndürür ve aynalar. */
    private fun dogrult(b: Bitmap, yon: Int): Bitmap {
        val m = Matrix()
        when (yon) {
            2 -> m.setScale(-1f, 1f); 3 -> m.setRotate(180f); 4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }; 8 -> m.setRotate(-90f)
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
    }

    /** Görseli ekranı dolduracak şekilde çizer; sahnede saat ve takvim varsa ikisi de görünsün diye yatayda kaydırır. Dönüş: [genişlik, yükseklik, x, y]. */
    private fun arkaPlan(ctx: Context, c: Canvas, w: Int, h: Int, g: Gorsel?, sahne: Sahneler.Yer? = null, kr: FloatArray? = null, asagi: Boolean = false): FloatArray? {
        val kaynak: Bitmap? = g?.uri?.let { u -> yukle(ctx, u, w, h) }
        if (kaynak != null) {
            var olcek = max(w / kaynak.width.toFloat(), h / kaynak.height.toFloat())
            if (kr != null && sahne == null) olcek *= kr[0].coerceIn(1f, 5f)
            // Aşağı alınan sahne ekran genişliğine sığdırılıp alta yaslanır (en fazla .2h aşağı; duvar saati ~.25h'de başlar).
            if (asagi) olcek = maxOf(w / kaynak.width.toFloat(), h * .8f / kaynak.height)
            val dw = kaynak.width * olcek; val dh = kaynak.height * olcek
            var ox = (w - dw) / 2
            if (sahne != null && dw > w) {
                val a = minOf(sahne.cx - sahne.r, if (sahne.tr > sahne.tl) sahne.tl else 1f)
                val b = maxOf(sahne.cx + sahne.r, sahne.tr)
                ox = (w / 2f - (a + b) / 2f * dw).coerceIn(w - dw, 0f)
            }
            var oy = if (asagi) h - dh else (h - dh) / 2
            // Kullanıcının seçtiği görünen alan (elle düzenleme)
            if (kr != null && sahne == null) { ox = (w / 2f - kr[1] * dw).coerceIn(w - dw, 0f); oy = (h / 2f - kr[2] * dh).coerceIn(h - dh, 0f) }
            c.drawBitmap(kaynak, null, RectF(ox, oy, ox + dw, oy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
            if (asagi && oy > .5f) ustDoldur(c, kaynak, w, ox, oy, dw, h * .035f, .03f)
            return floatArrayOf(dw, dh, ox, oy)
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
        return null
    }

    // ---------- Atatürk fotoğrafı yerleşimi ----------
    /** Fotoğraf kırpılmadan ortalanır; üstünde saat ve takvim, altında söz için boş alan kalır (saat altta seçilirse yer değişir). */
    private fun fotoKutu(ctx: Context, uri: String, w: Int, h: Int, ters: Boolean): RectF {
        val b = yukle(ctx, uri, w, h); val oran = if (b != null) b.height / b.width.toFloat() else 1.3f
        var fw = w * .86f; var fh = fw * oran
        val maxH = h * .42f; if (fh > maxH) { fh = maxH; fw = fh / oran }
        val ust = if (ters) h * .08f else h * .3f
        return RectF((w - fw) / 2, ust, (w + fw) / 2, ust + fh)
    }

    private fun fotoZemin(ctx: Context, c: Canvas, w: Int, h: Int, uri: String) {
        val b = yukle(ctx, uri, w, h) ?: run { c.drawColor(0xFF1A1410.toInt()); return }
        var kucuk = b; while (kucuk.width > 48 && kucuk.height > 48) { val n = Bitmap.createScaledBitmap(kucuk, kucuk.width / 2, kucuk.height / 2, true); if (kucuk !== b) kucuk.recycle(); kucuk = n }
        val olcek = max(w / kucuk.width.toFloat(), h / kucuk.height.toFloat()); val dw = kucuk.width * olcek; val dh = kucuk.height * olcek
        c.drawBitmap(kucuk, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        if (kucuk !== b) kucuk.recycle()
        c.drawColor(0xA6000000.toInt())
    }

    private fun fotoCerceve(ctx: Context, c: Canvas, w: Int, h: Int, uri: String, k: RectF) {
        val b = yukle(ctx, uri, w, h) ?: return
        val yr = birim(w, h) * .035f
        c.drawRoundRect(k, yr, yr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; setShadowLayer(yr * 1.5f, 0f, yr * .5f, 0xCC000000.toInt()) })
        c.save(); c.clipPath(Path().apply { addRoundRect(k, yr, yr, Path.Direction.CW) }); c.drawBitmap(b, null, k, Paint(Paint.FILTER_BITMAP_FLAG)); c.restore()
        c.drawRoundRect(k, yr, yr, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = yr * .12f; color = 0x55FFFFFF })
    }

    private fun fotoUst(c: Canvas, w: Int, h: Int, k: RectF, s: Soz?, st: Store, tema: Int, stil: Int, ters: Boolean, foto: Ataturk.Foto) {
        val u = birim(w, h); val cal = Calendar.getInstance(Locale("tr"))
        val bt = if (ters) maxOf(k.bottom + u * .3f, h * .7f) else h * .05f
        val bb = if (ters) h * .93f else k.top - u * .04f
        if (stil != Store.SAAT_YOK) saatGrubu(c, w, h, w / 2f, (bt + bb) / 2f) { saatBandi(it, w, u, bt, bb, tema, stil, cal) }
        val kp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = u * .026f; textAlign = Paint.Align.RIGHT }
        c.drawText("Atatürk" + (if (foto.yil.isNotBlank()) ", ${foto.yil}" else "") + " · Wikimedia Commons · YZ ile renklendirildi", k.right, k.bottom + u * .045f, kp)
        if (s != null) sozBlok(c, w, u, s, st, tema, k.bottom + u * .09f, if (ters) bt - u * .02f else h * .9f)
    }

    /** Düzenleyici için: doluysa adı geçen öğe ("saat" = saat/takvim, "soz" = söz) yalnızca kendi katmanına, varsayılan yerinde çizilir; merkezi ogeMerkezi'ne yazılır. */
    val ogeKatmani = ThreadLocal<Map<String, Canvas>?>()
    val ogeMerkezi = ThreadLocal<MutableMap<String, FloatArray>?>()
    private val serbestT = ThreadLocal<Map<String, FloatArray>?>()
    /** Parallax için: doluysa saat/takvim ve söz bu ayrı (aynı boyutlu) katmana, kullanıcının yerleşimiyle çizilir; arka plan ayrıca kaydırılır. */
    val ogeUst = ThreadLocal<Canvas?>()
    /** Öğeyi çizer; kullanıcı elle taşıdıysa/boyutlandırdıysa (bx, by) varsayılan merkezi kayıtlı yere ve boya taşınır. Önizleme, kilit ve parallax hep bu yoldan çizer. */
    private fun oge(ad: String, c: Canvas, bx: Float, by: Float, ciz: (Canvas) -> Unit) {
        val k = ogeKatmani.get()
        if (k != null) { val kc = k[ad]; if (kc != null) { ogeMerkezi.get()?.put(ad, floatArrayOf(bx, by)); ciz(kc); return } }
        val sb = serbestT.get()?.get(ad)
        val hc = ogeUst.get() ?: c
        if (sb == null) { ciz(hc); return }
        hc.save(); hc.translate(sb[0] * hc.width, sb[1] * hc.height); hc.scale(sb[2], sb[2]); hc.translate(-bx, -by); ciz(hc); hc.restore()
    }
    private fun saatGrubu(c: Canvas, w: Int, h: Int, bx: Float, by: Float, ciz: (Canvas) -> Unit) = oge("saat", c, bx, by, ciz)

    /** Fotoğraf yerleşiminde saat (solda) ve takvim yaprağı (sağda) bandı. */
    private fun saatBandi(c: Canvas, w: Int, u: Float, bt: Float, bb: Float, tema: Int, stil: Int, k: Calendar) {
        val bh = bb - bt; if (bh < u * .12f) return
        val my = (bt + bb) / 2
        val hh = "%02d".format(k.get(Calendar.HOUR_OF_DAY)); val mm = "%02d".format(k.get(Calendar.MINUTE))
        val gun = GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1]
        if (stil == Store.SAAT_YOK || stil == Store.SAAT_YAPRAK) { // tek, büyük takvim yaprağı (saat kapalıysa yalnızca tarih)
            val yh2 = minOf(bh * .95f, u * .6f); val yw2 = yh2 * .86f
            yaprak(c, w / 2f - yw2 / 2, my - yh2 / 2, yw2, yh2, tema, k, if (stil == Store.SAAT_YAPRAK) "$gun · $hh:$mm" else gun, true)
            return
        }
        // Saat kartı ve takvim yaprağı aynı tasarım: aynı yükseklik, aynı kâğıt, aynı başlık şeridi; ikisi birlikte ortalanır.
        val oran = when (stil) { Store.SAAT_ANALOG, Store.SAAT_DEV -> .86f; else -> 1.25f }
        val yh = minOf(bh * .92f, u * .62f, w * .9f / (oran + 1f)); val yw = yh * .86f
        val cw = yh * oran
        val ara = yh * .14f; val sol = (w - (cw + ara + yw)) / 2f; val t = my - yh / 2
        kart(c, sol, t, cw, yh, tema, "SAAT")
        val gy = t + yh * .2f; val gh = yh * .8f; val cx = sol + cw / 2; val cy = gy + gh / 2
        val koyu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E1A17.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) }
        when (stil) {
            Store.SAAT_ANALOG -> {
                val r = minOf(cw, gh) * .4f
                val cz = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E1A17.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
                for (i in 0 until 12) { cz.strokeWidth = r * (if (i % 3 == 0) .06f else .03f); c.save(); c.rotate(i * 30f, cx, cy); c.drawLine(cx, cy - r, cx, cy - r * (if (i % 3 == 0) .78f else .87f), cz); c.restore() }
                ibreler(c, cx, cy, r, k, 0xFF1E1A17.toInt())
                c.drawCircle(cx, cy, r * .03f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEMA_RENK[tema] })
            }
            Store.SAAT_DEV -> { koyu.textSize = gh * .4f; val fm = koyu.fontMetrics; val sat = -fm.ascent * .82f
                c.drawText(hh, cx, cy - sat * .08f, koyu); koyu.color = TEMA_RENK[tema]; c.drawText(mm, cx, cy + sat * .98f, koyu) }
            else -> { koyu.textSize = gh * .4f; while (koyu.measureText("$hh:$mm") > cw * .86f) koyu.textSize *= .95f
                c.drawText("$hh:$mm", cx, cy + koyu.textSize * .12f, koyu)
                koyu.color = 0xFF2A2A2A.toInt(); koyu.typeface = Typeface.SERIF; koyu.textSize = minOf(yw * .1f, yh * .09f)
                c.drawText("${k.get(Calendar.DAY_OF_MONTH)} ${AYLAR[k.get(Calendar.MONTH)]}", cx, t + yh * .86f, koyu) }
        }
        yaprak(c, sol + cw + ara, t, yw, yh, tema, k, gun, true)
    }

    /** Krem kâğıt kart + tema renginde başlık şeridi (takvim yaprağıyla aynı görünüm). */
    private fun kart(c: Canvas, l: Float, t: Float, cw: Float, ch: Float, tema: Int, baslik: String) {
        val rr = ch * .043f
        c.drawRoundRect(RectF(l, t, l + cw, t + ch), rr, rr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFBF8F1.toInt(); setShadowLayer(ch * .052f, 0f, ch * .022f, 0x88000000.toInt()) })
        c.save(); c.clipRect(l, t, l + cw, t + ch * .2f)
        c.drawRoundRect(RectF(l, t, l + cw, t + ch), rr, rr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEMA_RENK[tema] }); c.restore()
        val y = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); color = Color.WHITE; textSize = ch * .095f }
        while (y.measureText(baslik) > cw * .86f) y.textSize *= .95f
        c.drawText(baslik, l + cw / 2, t + ch * .14f, y)
    }

    /** Fotoğraf altındaki söz: alana sığana kadar yazı küçülür. */
    private fun sozBlok(c: Canvas, w: Int, u: Float, s: Soz, st: Store, tema: Int, ust: Float, alt: Float, x0: Float = w * .08f, x1: Float = w * .92f) {
        val kw = (x1 - x0).toInt(); val metin = "“${s.metin}”"
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.SERIF; setShadowLayer(u * .01f, 0f, u * .004f, 0xAA000000.toInt()) }
        val kaynak = if (st.kaynakGoster) "— ${s.kisi}" + (if (s.kaynak.isNotBlank()) ", ${s.kaynak}" else "") else ""
        val tp2 = TextPaint(tp)
        var boy = u * .05f
        var l1: StaticLayout; var l2: StaticLayout
        do {
            tp.textSize = boy; tp2.textSize = boy * .68f; tp2.alpha = 210
            l1 = StaticLayout.Builder.obtain(metin, 0, metin.length, tp, kw).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.12f).build()
            l2 = StaticLayout.Builder.obtain(kaynak, 0, kaynak.length, tp2, kw).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            val sigdi = l1.height + l2.height + u * .03f <= alt - ust
            if (!sigdi) boy *= .9f
        } while (!sigdi && boy >= u * .026f)
        val top = ust + ((alt - ust) - (l1.height + l2.height + u * .03f)).coerceAtLeast(0f) / 2
        val a1 = l1; val a2 = l2
        oge("soz", c, (x0 + x1) / 2f, top + (a1.height + a2.height + u * .03f) / 2f) { c ->
            // Açık zeminde de okunsun: sözün arkasında yarı saydam koyu, yumuşak kenarlı zemin
            var gm = 0f; for (i in 0 until a1.lineCount) gm = maxOf(gm, a1.getLineWidth(i)); for (i in 0 until a2.lineCount) gm = maxOf(gm, a2.getLineWidth(i))
            val mx = (x0 + x1) / 2f; val yb = gm / 2f + u * .035f
            c.drawRoundRect(RectF(mx - yb, top - u * .045f, mx + yb, top + a1.height + a2.height + u * .06f), u * .03f, u * .03f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x7A000000; maskFilter = BlurMaskFilter(u * .012f, BlurMaskFilter.Blur.NORMAL) })
            c.drawRect(mx - w * .04f, top - u * .025f, mx + w * .04f, top - u * .018f, Paint().apply { color = TEMA_RENK[tema] })
            c.save(); c.translate(x0, top); a1.draw(c); c.translate(0f, a1.height + u * .03f); a2.draw(c); c.restore() }
    }

    // ---------- Saat parçaları ----------
    private fun ibreler(c: Canvas, cx: Float, cy: Float, r: Float, k: Calendar, renk: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = renk; strokeCap = Paint.Cap.ROUND; setShadowLayer(r * .03f, r * .01f, r * .02f, 0x55000000) }
        val sa = (k.get(Calendar.HOUR) + k.get(Calendar.MINUTE) / 60f) * 30f; val da = k.get(Calendar.MINUTE) * 6f
        c.save(); c.rotate(sa, cx, cy); p.strokeWidth = r * .065f; c.drawLine(cx, cy + r * .1f, cx, cy - r * .5f, p); c.restore()
        c.save(); c.rotate(da, cx, cy); p.strokeWidth = r * .04f; c.drawLine(cx, cy + r * .14f, cx, cy - r * .8f, p); c.restore()
        p.clearShadowLayer(); c.drawCircle(cx, cy, r * .055f, p)
    }

    private fun analog(c: Canvas, cx: Float, cy: Float, r: Float, k: Calendar) {
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 })
        val cz = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = r * .028f; strokeCap = Paint.Cap.ROUND }
        c.drawCircle(cx, cy, r, cz)
        for (i in 0 until 12) { c.save(); c.rotate(i * 30f, cx, cy); c.drawLine(cx, cy - r * .9f, cx, cy - r * (if (i % 3 == 0) .74f else .83f), cz); c.restore() }
        ibreler(c, cx, cy, r, k, Color.WHITE)
    }

    /** Takvim yaprağı: zeminli = kendi kâğıdını çizer; zeminsiz = sahnedeki boş yaprağın üstüne yalnızca yazar. */
    private fun yaprak(c: Canvas, l: Float, t: Float, yw: Float, yh: Float, tema: Int, k: Calendar, altYazi: String, zeminli: Boolean) {
        val mx = l + yw / 2
        if (zeminli) {
            c.drawRoundRect(RectF(l, t, l + yw, t + yh), yw * .05f, yw * .05f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFBF8F1.toInt(); setShadowLayer(yw * .06f, 0f, yw * .025f, 0x88000000.toInt()) })
            c.save(); c.clipRect(l, t, l + yw, t + yh * .2f)
            c.drawRoundRect(RectF(l, t, l + yw, t + yh), yw * .05f, yw * .05f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEMA_RENK[tema] }); c.restore()
        }
        val y = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) }
        y.color = if (zeminli) Color.WHITE else TEMA_RENK[0]; y.textSize = minOf(yw * .11f, yh * .11f)
        val ayYil = "${AYLAR[k.get(Calendar.MONTH)].uppercase(Locale("tr"))} ${k.get(Calendar.YEAR)}"
        while (y.measureText(ayYil) > yw * .84f) y.textSize *= .95f
        c.drawText("${AYLAR[k.get(Calendar.MONTH)].uppercase(Locale("tr"))} ${k.get(Calendar.YEAR)}", mx, t + yh * (if (zeminli) .14f else .24f), y)
        y.color = if (zeminli) TEMA_RENK[tema] else 0xFF1E1A17.toInt(); y.textSize = minOf(yw * .5f, yh * .46f)
        c.drawText("${k.get(Calendar.DAY_OF_MONTH)}", mx, t + yh * (if (zeminli) .65f else .7f), y)
        y.color = 0xFF2A2A2A.toInt(); y.typeface = Typeface.SERIF; y.textSize = minOf(yw * .1f, yh * .09f)
        c.drawText(altYazi, mx, t + yh * (if (zeminli) .86f else .88f), y)
    }

    /** Sahnedeki boş çerçeveye saatlik değişen bir Atatürk fotoğrafı (ortalı kırpma, hafif iç gölge). */
    private fun cerceveFoto(ctx: Context, c: Canvas, y: Sahneler.Yer, r: FloatArray) {
        if (y.fr <= y.fl || y.fb <= y.ft) return
        val fl = Ataturk.liste(ctx); if (fl.isEmpty()) return
        val k = Calendar.getInstance()
        val f = fl[(k.get(Calendar.DAY_OF_YEAR) * 24 + k.get(Calendar.HOUR_OF_DAY)) % fl.size]
        val dw = r[0]; val dh = r[1]; val ox = r[2]; val oy = r[3]
        val hedef = RectF(ox + y.fl * dw, oy + y.ft * dh, ox + y.fr * dw, oy + y.fb * dh)
        val b = yukle(ctx, "asset:ataturk/" + f.dosya, hedef.width().toInt().coerceAtLeast(1), hedef.height().toInt().coerceAtLeast(1)) ?: return
        val oran = maxOf(hedef.width() / b.width, hedef.height() / b.height)
        val sw = hedef.width() / oran; val sh = hedef.height() / oran
        val yz = yuz(b, "asset:ataturk/" + f.dosya)
        val sx = if (yz != null) (yz.centerX() * b.width - sw / 2f).coerceIn(0f, maxOf(0f, b.width - sw)) else (b.width - sw) / 2f
        val sy = if (yz != null) (yz.centerY() * b.height - sh * .45f).coerceIn(0f, maxOf(0f, b.height - sh)) else ((b.height - sh) * .25f).coerceAtLeast(0f)
        c.drawBitmap(b, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), hedef, Paint(Paint.FILTER_BITMAP_FLAG))
        val g = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = hedef.width() * .03f; color = 0x55000000 }
        c.drawRect(hedef, g)
    }

    /** Sahnedeki boş saat kadranına canlı akrep/yelkovan, boş takvim yaprağına bugünün tarihi. */
    private fun sahneSaati(c: Canvas, y: Sahneler.Yer, r: FloatArray, tema: Int, ibreli: Boolean) {
        val dw = r[0]; val dh = r[1]; val ox = r[2]; val oy = r[3]
        val k = Calendar.getInstance(Locale("tr"))
        if (ibreli && y.r > 0f) ibreler(c, ox + y.cx * dw, oy + y.cy * dh, y.r * dw, k, 0xFF1F1A16.toInt())
        if (y.tr > y.tl) yaprak(c, ox + y.tl * dw, oy + y.tt * dh, (y.tr - y.tl) * dw, (y.tb - y.tt) * dh, tema, k, GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1], false)
    }

    private fun saat(c: Canvas, w: Int, h: Int, u: Float, tema: Int, saatStili: Int, konum: Int) {
        val k = Calendar.getInstance(Locale("tr"))
        val hh = "%02d".format(k.get(Calendar.HOUR_OF_DAY)); val mm = "%02d".format(k.get(Calendar.MINUTE))
        val gun = GUNLER[k.get(Calendar.DAY_OF_WEEK) - 1]
        val tarih = "${k.get(Calendar.DAY_OF_MONTH)} ${AYLAR[k.get(Calendar.MONTH)]} $gun"
        val beyaz = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = TEMA_YAZI[tema]; setShadowLayer(u * .012f, 0f, u * .003f, 0x88000000.toInt()) }
        val cx = w / 2f
        val my = h * floatArrayOf(.19f, .45f, .72f)[konum.coerceIn(0, 2)]
        when (saatStili) {
            Store.SAAT_DIJITAL -> { beyaz.textSize = u * .22f; val ust = my + u * .05f
                if (tema == 0) { val bw = u * .62f; c.drawRoundRect(RectF(cx - bw / 2, ust - u * .22f, cx + bw / 2, ust + u * .11f), u * .05f, u * .05f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (TEMA_RENK[0] and 0x00FFFFFF) or 0xE6000000.toInt() }) }
                c.drawText("$hh:$mm", cx, ust, beyaz); beyaz.textSize = u * .045f; c.drawText(tarih, cx, ust + u * .08f, beyaz) }
            Store.SAAT_DEV -> { beyaz.textSize = u * .36f; val ust = my - u * .04f
                c.drawText(hh, cx, ust, beyaz); c.drawText(mm, cx, ust + u * .3f, beyaz); beyaz.textSize = u * .045f; c.drawText(tarih, cx, ust + u * .38f, beyaz) }
            Store.SAAT_ANALOG -> { val r = u * .22f; val cy = my - u * .03f; analog(c, cx, cy, r, k)
                beyaz.textSize = u * .045f; c.drawText(tarih, cx, cy + r + u * .07f, beyaz) }
            Store.SAAT_YAPRAK -> { val yw = u * .42f; val yh = yw * 1.05f; yaprak(c, cx - yw / 2, my - yh / 2, yw, yh, tema, k, "$gun · $hh:$mm", true) }
        }
    }

    private fun soz(c: Canvas, w: Int, h: Int, u: Float, s: Soz, st: Store, tema: Int, konum: Int, sozAlt: Float = -1f) {
        val pad = u * .06f; val kw = (w - pad * 4).toInt()
        val koyuYazi = tema == 2 || tema == 4
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = if (koyuYazi) 0xFF222222.toInt() else Color.WHITE; textSize = u * .046f
            typeface = if (tema == 0) Typeface.SERIF else if (tema == 2) Typeface.MONOSPACE else Typeface.SANS_SERIF }
        val metin = "“${s.metin}”"
        val l1 = StaticLayout.Builder.obtain(metin, 0, metin.length, tp, kw).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.15f).build()
        val alt = if (st.kaynakGoster) "— ${s.kisi}" + (if (s.kaynak.isNotBlank()) ", ${s.kaynak}" else "") else ""
        val tp2 = TextPaint(tp).apply { textSize = u * .032f; alpha = 220 }
        val l2 = StaticLayout.Builder.obtain(alt, 0, alt.length, tp2, kw).build()
        val kh = l1.height + (if (alt.isEmpty()) 0 else l2.height + (u * .02f).toInt()) + pad * 1.6f
        val top = if (sozAlt > 0f) maxOf(h * .22f, sozAlt - kh) else when (konum) { 0 -> h * .07f; 1 -> h * .5f - kh / 2; else -> h * .82f - kh }
        val kutu = RectF(pad, top, w - pad, top + kh)
        val kutuRenk = when (tema) { 1 -> 0x33FFFFFF; 2 -> 0xD9F3E6CF.toInt(); 4 -> 0xE6F3F1ED.toInt(); 3 -> 0x99000000.toInt(); else -> 0x8C1E120A.toInt() }
        val kr = if (tema == 2) u * .006f else u * .033f
        oge("soz", c, kutu.centerX(), kutu.centerY()) { c ->
        c.drawRoundRect(kutu, kr, kr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kutuRenk })
        if (tema == 1) c.drawRoundRect(kutu, kr, kr, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = u * .003f; color = 0x66FFFFFF })
        if (tema == 2) { val cz = Paint().apply { color = 0x338A5A2B; strokeWidth = maxOf(1f, u * .0014f) }; var yy = top + pad * .8f + tp.textSize * 1.1f
            while (yy < top + kh - pad * .4f) { c.drawLine(pad * 1.5f, yy, w - pad * 1.5f, yy, cz); yy += tp.textSize * 1.15f } }
        if (tema == 0 || tema == 3) c.drawRect(pad, top + u * .022f, pad + u * .012f, top + kh - u * .022f, Paint().apply { color = TEMA_RENK[tema] })
        c.save(); c.translate(pad * 2, top + pad * .8f); l1.draw(c)
        if (alt.isNotEmpty()) { c.translate(0f, l1.height + u * .02f); l2.draw(c) }
        c.restore() }
    }
}

/** Sıradaki görsel ve sözü seçip duvar kâğıdı olarak uygular. */
/** Ekranın gerçek boyu (sistem çubukları dahil): duvar kâğıdı tam bu boyda çizilmezse sistem büyütüp kırpar. */
fun ekranBoyu(ctx: Context): Pair<Int, Int> {
    val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
    val (a, b) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else android.util.DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
    return minOf(a, b) to maxOf(a, b)
}

object Degistirici {
    @Synchronized fun uygula(ctx: Context, ilerlet: Boolean = true, elle: Boolean = false) {
        val st = Store(ctx)
        val gl = st.gorseller(); val sl = st.sozler()
        if (ilerlet) { st.gorselIlerle(gl); st.sonDegisim = System.currentTimeMillis() }
        st.sozSec(gl, sl, ilerlet)
        runCatching { Widgetlar.guncelle(ctx) }
        // Başka bir uygulama (ör. Huzur Vakti) ya da kullanıcı duvar kâğıdını değiştirdiyse o ekrana otomatik yazılmaz; yalnız "Şimdi uygula" ile geri alınır.
        // Ana ekran ve kilit ekranı ayrı denetlenir: ana ekranı başkası aldıysa bizim kilit resmimiz güncel kalmaya devam eder.
        val anaBizde = elle || !anaBirakildi(ctx); val kilitBizde = elle || !kilitBirakildi(ctx)
        if (!anaBizde && !kilitBizde) return
        val (w, h) = ekranBoyu(ctx)
        // Sabit resimdeki saat ilerlemez: saat çizilmez (tarih çizilir). Canlı saat parallax modunda ve ekran koruyucuda.
        // Xiaomi kilit resmi düzeninde ana ve kilit ekranına da önizlemedeki çizim basılır (eski kartlı yerleşim değil).
        val bmp = if (xiaomiCizim(ctx) && st.xiaomiDuzen) Cizici.xiaomiKilit(ctx, w, h, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex), st, false)
            else Cizici.ciz(ctx, w, h, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex), st, saatCiz = false)
        val wm = WallpaperManager.getInstance(ctx)
        val bayrak = when (st.hedef) { Store.HEDEF_ANA -> WallpaperManager.FLAG_SYSTEM; Store.HEDEF_IKISI -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK; else -> WallpaperManager.FLAG_LOCK }
        // Parallax canlı duvar kâğıdımız açıksa ana ekranı o kendisi çizer; yalnızca kilit ekranına resim basılır.
        val bizimCanli = runCatching { wm.wallpaperInfo?.packageName == ctx.packageName }.getOrDefault(false)
        // Kilit ekranının ayrı bir duvar kâğıdı yoksa parallax hem ana hem kilit ekranını çiziyor demektir: üstüne sabit resim basılmaz.
        val kilitAyri = runCatching { wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0 }.getOrDefault(true)
        var son = bayrak
        if (!anaBizde) son = son and WallpaperManager.FLAG_SYSTEM.inv()
        if (!kilitBizde) son = son and WallpaperManager.FLAG_LOCK.inv()
        // Canlı duvar kâğıdımız açıksa hem ana hem kilit ekranını o çizer (ibreler döner). Kilide sabit resim basılmaz; daha önce basılmış/telefonun koyduğu ayrı kilit resmi kaldırılır,
        // yoksa kilit ekranında ibresiz sabit resim kalır (HyperOS'ta görülen hata).
        if (bizimCanli) { son = 0
            if (kilitResimli(ctx)) { st.uygulandi = true; bmp.recycle(); if (kilitBizde && st.hedef != Store.HEDEF_ANA) kilideBas(ctx, true, elle); return }
            else if (kilitAyri && kilitBizde && !kilitParallax(ctx)) runCatching { wm.clear(WallpaperManager.FLAG_LOCK) } }
        st.uygulandi = true
        if (son != 0) {
            val kilide = (son and WallpaperManager.FLAG_LOCK) != 0
            yaz(ctx, bmp, son)
            // Kilide de aynı Xiaomi çizimi basıldı: hemen ardından bir daha basılmasın.
            if (kilide) sonIcerik = if (xiaomiCizim(ctx) && st.xiaomiDuzen) icerik(ctx, st, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex)) else ""
        }
        bmp.recycle()
    }

    private fun kp(ctx: Context) = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE)
    private const val YOK = Int.MIN_VALUE
    /** Duvar kâğıdını yazar ve kimliğini saklar. Telefon süreci tam yazarken kapatırsa "yaziyor" işareti kalır: yeni kimlik yine bizim sayılır. */
    private fun yaz(ctx: Context, bmp: Bitmap, bayrak: Int) {
        kp(ctx).edit().putLong("yaziyor", System.currentTimeMillis()).commit()
        try { WallpaperManager.getInstance(ctx).setBitmap(bmp, null, true, bayrak) }
        catch (e: Throwable) { kp(ctx).edit().putLong("yaziyor", 0L).commit(); throw e }
        sahiplen(ctx, (bayrak and WallpaperManager.FLAG_SYSTEM) != 0, (bayrak and WallpaperManager.FLAG_LOCK) != 0)
        Log.i("AtaturkKilit", "duvar kagidi yazildi, bayrak=$bayrak")
    }
    /** Bizim yazdığımız duvar kâğıdı / kilit resmi kimlikleri saklanır (yalnız yazılan ekranlar). */
    fun sahiplen(ctx: Context, sys: Boolean, lock: Boolean) {
        val e = kp(ctx).edit()
        if (sys) e.putInt("bizimSys", kimlik(ctx, WallpaperManager.FLAG_SYSTEM))
        if (lock) e.putInt("bizimLock", kimlik(ctx, WallpaperManager.FLAG_LOCK)).putLong("kilitYazim", System.currentTimeMillis())
        e.putLong("sonYazim", System.currentTimeMillis()).putLong("yaziyor", 0L).commit()
    }
    private fun kimlik(ctx: Context, bayrak: Int) = runCatching { WallpaperManager.getInstance(ctx).getWallpaperId(bayrak) }.getOrDefault(YOK)
    /** Kimlik değişikliği bizim yazmamızdan mı: yarım kalmış yazma ya da yazmanın hemen ardından telefonun yeniden verdiği kimlik. */
    private fun yeniYazdik(ctx: Context): Boolean { val p = kp(ctx); val t = System.currentTimeMillis()
        return t - p.getLong("yaziyor", 0L) in 0L..900_000L || t - p.getLong("sonYazim", 0L) in 0L..10_000L }
    /** Ana ekran artık bizim değil: başka uygulamanın canlı duvar kâğıdı ya da başkasının bastığı resim var. */
    fun anaBirakildi(ctx: Context): Boolean {
        val info = runCatching { WallpaperManager.getInstance(ctx).wallpaperInfo }.getOrNull()
        if (info != null) return info.packageName != ctx.packageName
        val b = kp(ctx).getInt("bizimSys", YOK); val simdi = kimlik(ctx, WallpaperManager.FLAG_SYSTEM)
        if (b == YOK || simdi == YOK || simdi == b) return false
        if (yeniYazdik(ctx)) { sahiplen(ctx, true, false); return false }
        return true
    }
    /** Kilit ekranındaki resim artık bizim değil. Ayrı kilit resmi yoksa kilit, ana ekranı gösterir: sahibi ana ekranın sahibidir. */
    fun kilitBirakildi(ctx: Context): Boolean {
        val b = kp(ctx).getInt("bizimLock", YOK); val simdi = kimlik(ctx, WallpaperManager.FLAG_LOCK)
        if (simdi == YOK) return false
        if (simdi < 0 || b == YOK) return anaBirakildi(ctx)
        // İki ekranda aynı resmimiz varken ana ekranı başka uygulama alırsa Android eski resmi ana ekran kimliğiyle kilide taşır: o da bizimdir.
        if (simdi == b || simdi == kp(ctx).getInt("bizimSys", YOK)) return false
        if (yeniYazdik(ctx)) { sahiplen(ctx, false, true); return false }
        return true
    }
    /** Bu ayarlar yalnız kayıt içindir: değişmeleri duvar kâğıdını yeniden çizdirmez (yoksa her yazma bir yenisini tetikler). */
    val KAYIT_ANAHTARLARI = setOf("bizimSys", "bizimLock", "sonYazim", "yaziyor", "kilitYazim", "kilitKontrol", "sonDegisim", "birakildi", "uygulandi", "ui", "parallaxBilgi", "kilitOrtu", "kilitOrtuDevir", "xiaomiIzinGosterildi")

    /** HyperOS/MIUI kilit ekranı başka uygulamaların canlı duvar kâğıdını göstermez (varsayılan resme döner); orada kilide dakikada bir yenilenen resim basılır. */
    val xiaomi: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.lowercase() in setOf("xiaomi", "redmi", "poco")
    fun kilitResimli(ctx: Context): Boolean = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE).let { it.getBoolean("kilitResmi", xiaomi) && !it.getBoolean("kilitParallax", false) }
    /** Kilit ekranında da parallax: kilide sabit resim basılmaz ve kilit duvar kâğıdına dokunulmaz (kullanıcı "Ana ve kilit ekranı" seçer). */
    // Xiaomi düzeni çizimi kilit resmi ayarına bağlı; kilitte parallax seçilince canlı duvar kâğıdı da aynı düzeni çizer.
    fun xiaomiCizim(ctx: Context): Boolean = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE).getBoolean("kilitResmi", xiaomi)
    fun kilitParallax(ctx: Context): Boolean = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE).getBoolean("kilitParallax", false)
    /** Kilit resminde görünen her şeyin özeti: gün, görsel, söz ve (canlı saat çiziliyorsa) dakika. Değişmediyse resim yeniden basılmaz. */
    private fun icerik(ctx: Context, st: Store, g: Gorsel?, s: Soz?): String {
        val saatli = (st.sahneSaati && Sahneler.bul(ctx, g?.uri) != null) || (!st.xiaomiDuzen && st.kilitSaati)
        return "${g?.id}|${s?.id}|${dilim(System.currentTimeMillis(), if (saatli) 60_000L else GUN)}"
    }
    @Volatile private var sonIcerik = ""
    /** Kilit ekranına güncel resmi basar; içerik değişmediyse (zorla değilse) dokunmaz. */
    @Synchronized fun kilideBas(ctx: Context, zorla: Boolean = false, elle: Boolean = false) {
        if (!elle && kilitBirakildi(ctx)) return
        val st = Store(ctx); val gl = st.gorseller(); val sl = st.sozler()
        st.sozSec(gl, sl, false)
        val g = gl.getOrNull(st.gIndex); val s = sl.getOrNull(st.sIndex)
        val yeni = icerik(ctx, st, g, s)
        kp(ctx).edit().putLong("kilitKontrol", System.currentTimeMillis()).apply()
        if (!zorla && yeni == sonIcerik) return
        val (w, h) = ekranBoyu(ctx)
        val bmp = if (st.xiaomiDuzen) Cizici.xiaomiKilit(ctx, w, h, g, s, st, false) else Cizici.ciz(ctx, w, h, g, s, st, saatCiz = st.kilitSaati, ibre = true, kilit = true)
        runCatching { yaz(ctx, bmp, WallpaperManager.FLAG_LOCK); sonIcerik = yeni }.onFailure { Log.w("AtaturkKilit", "kilit resmi yazilamadi", it) }
        bmp.recycle()
    }
    /** Zamana bağlı her şeyi günceller: vakti geldiyse görsel ve söz değişir; [kilit] ise kilit resmi (tarih, ibreler) tazelenir. */
    @Synchronized fun tazele(ctx: Context, kilit: Boolean = true) {
        val st = Store(ctx)
        val degisti = st.aktif && degisimZamani(st)
        if (degisti) uygula(ctx, true)
        if ((kilit || degisti) && kilitResimli(ctx) && st.hedef != Store.HEDEF_ANA) kilideBas(ctx)
    }

    fun zamanla(ctx: Context) {
        runCatching { alarmKur(ctx) }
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
    /** Değişim aralığının yeni dilimine girildiyse (ör. yeni bir saat başladıysa) true. */
    fun degisimZamani(st: Store): Boolean { val p = st.aralikDk.coerceAtLeast(1) * 60_000L; return dilim(System.currentTimeMillis(), p) != dilim(st.sonDegisim, p) }
    const val GUN = 86_400_000L
    /** Zaman dilimi yerel saate göredir: "Günlük" gece yarısı, "3 saat" 00, 03, 06... saatlerinde değişir. */
    private fun dilim(t: Long, p: Long) = Math.floorDiv(t + java.util.TimeZone.getDefault().getOffset(t), p)
    private fun sonrakiDilim(p: Long): Long { val t = System.currentTimeMillis(); return (dilim(t, p) + 1) * p - java.util.TimeZone.getDefault().getOffset(t) }
    fun sonrakiDegisim(st: Store) = sonrakiDilim(st.aralikDk.coerceAtLeast(1) * 60_000L)
    const val DEGIS = "com.bizozdenkiz.kilit.DEGIS"
    /** Bir sonraki değişim anına alarm kurar: telefon uykudayken de uyanıp görseli ve sözü değiştirir (servis kapatılsa bile). */
    fun alarmKur(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
        val pi = android.app.PendingIntent.getBroadcast(ctx, 7, Intent(ctx, Acilis::class.java).setAction(DEGIS), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val st = Store(ctx)
        // Otomatik değişim kapalı olsa da kilit resmindeki tarih gece yarısı yenilenir.
        if (!st.aktif && !kilitResimli(ctx)) { am.cancel(pi); return }
        val an = minOf(sonrakiDilim(GUN), if (st.aktif) sonrakiDegisim(st) else Long.MAX_VALUE)
        // Tam zamanlı alarm: esnek alarmı telefon 10 dakika ve daha fazla geciktirebiliyor, kilitte dünün tarihi kalıyordu. Ayrıca kapatılan servisi arka plandan yeniden başlatabilir.
        val tam = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching { if (tam) am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, an + 1_000L, pi) else am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, an + 1_000L, pi) }
    }
}

class DegisimIsi(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    // Saat servisi çalışıyorsa değişimi o yapar; iş yalnızca yedek (servis kapalıysa ya da telefon servisi kapattıysa).
    override fun doWork(): Result = runCatching {
        Degistirici.tazele(applicationContext)
        runCatching { Degistirici.alarmKur(applicationContext) }
        SaatServisi.guncelle(applicationContext)
    }.fold({ Result.success() }, { Result.retry() })
}

/** Xiaomi/HyperOS kilit resmini canlı tutan ön plan servisi. Telefon canlı duvar kâğıdını kilitte göstermediği ve arka planı kapattığı için
 *  saat/tarih kilit resmine basılıdır: ekran açılınca/kapanınca, gün değişince ve kilit ekranı açıkken her dakika yeniden basılır.
 *  Otomatik değişim açıksa görsel ve söz de burada (saat başı) değişir; WorkManager yedek olarak kalır. */
class SaatServisi : Service() {
    private val is_ = Executors.newSingleThreadExecutor()
    private val alici = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { isle(i?.action) }
    }
    private fun isle(a: String?) {
        val ctx = this
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val kilitli = km?.isKeyguardLocked == true; val acik = pm?.isInteractive == true
        if (a == Intent.ACTION_SCREEN_OFF) KilitParallax.goster(ctx)
        // Son değişim zamanı kalıcı (ayarlarda): telefon servisi kapatıp yeniden başlatsa da saat başı değişim kaçmaz.
        // Dakika başı yalnız kilit ekranı açıkken tazelenir; ekran açılınca/kapanınca, gün ya da saat değişince her zaman.
        val kilit = a != Intent.ACTION_TIME_TICK || (kilitli && acik)
        runCatching { is_.execute { runCatching { Degistirici.tazele(ctx, kilit) }.onFailure { Log.w("AtaturkKilit", "tazeleme", it) } } }
        if (a == Intent.ACTION_TIME_CHANGED || a == Intent.ACTION_TIMEZONE_CHANGED) runCatching { Degistirici.alarmKur(ctx) }
    }
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm?.createNotificationChannel(NotificationChannel(KANAL, "Kilit ekranı saati", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        onPlan()
        val f = IntentFilter().apply { listOf(Intent.ACTION_TIME_TICK, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED).forEach { addAction(it) } }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(alici, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(alici, f)
        runCatching { Degistirici.alarmKur(this) }
    }
    private fun onPlan() {
        val ac = android.app.PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, KANAL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Atatürk Kilit")
            .setContentText("Kilit ekranındaki saat, takvim ve söz güncel tutuluyor").setContentIntent(ac).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { onPlan(); isle(null); return START_STICKY }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { runCatching { unregisterReceiver(alici) }; is_.shutdown(); super.onDestroy() }
    companion object {
        private const val KANAL = "saat"
        fun gerekli(ctx: Context): Boolean { val st = Store(ctx); return KilitParallax.etkin(ctx) || st.saatServisi && (st.aktif || Degistirici.kilitResimli(ctx)) }
        /** Ayarlara göre servisi başlatır ya da durdurur. Arka plandan başlatma yasaksa sessizce geçer. */
        fun guncelle(ctx: Context) {
            val i = Intent(ctx, SaatServisi::class.java)
            runCatching { if (gerekli(ctx)) { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) } else ctx.stopService(i) }
        }
    }
}

/** Telefon açılınca otomatik değişim yeniden zamanlanır ve saat servisi başlar. */
class Acilis : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == KilitParallax.ALINDI) { KilitParallax.devret(c); return }
        if (i.action == Degistirici.DEGIS || i.action == Intent.ACTION_TIME_CHANGED || i.action == Intent.ACTION_TIMEZONE_CHANGED) {
            val pr = goAsync()
            Thread {
                runCatching { Degistirici.tazele(c) }
                runCatching { Degistirici.alarmKur(c) }; runCatching { SaatServisi.guncelle(c) }; pr.finish()
            }.start()
            return
        }
        runCatching { Degistirici.zamanla(c) }; SaatServisi.guncelle(c)
    }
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
            if (sonSaat != -1) { st.gorselIlerle(gl); st.sozSec(gl, sl, true) } else st.sozSec(gl, sl, false)
            sonSaat = saat
        }
        val g = gl.getOrNull(st.gIndex)
        // Ekran koruyucuda telefonun saati yoktur: saat "Kapalı" seçiliyse dijital saat çizilir (kayıtlı ayara dokunulmaz).
        val saat_ = if (st.saatStili == Store.SAAT_YOK && (g == null || st.yerlesim(g.id)[2] < 0)) Store.SAAT_DIJITAL else -1
        val w = iv.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val hh = iv.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        iv.setImageBitmap(Cizici.ciz(this, w, hh, g, sl.getOrNull(st.sIndex), st, saatOver = saat_))
    }
}

/** Parallax canlı duvar kâğıdı: telefon eğildikçe arka plan hafifçe kayar, saat ve söz katmanı ters yönde daha az kayar (derinlik etkisi). */
/**
 * Derinlik (3B parallax): fotoğraftaki kişi cihaz üzerinde (ML Kit, internet gerekmez) arka plandan ayrılır.
 * Ön katman = kişi, arka katman = kişinin yeri komşu renklerle doldurulmuş fotoğraf. Telefon eğildikçe ikisi farklı hızda kayar.
 * Kişi bulunamazsa (manzara vb.) yalnızca arka plan kayar.
 */
object Derinlik {
    class On(val bmp: Bitmap, val x: Int, val y: Int)
    private class Maske(val sw: Int, val sh: Int, val yumusak: FloatArray, val delik: FloatArray, val dolgu: IntArray)
    private val onbellek = object : android.util.LruCache<String, Any>(4) {}
    private val bos = Any()
    private val ayirici by lazy { Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()) }

    /** Görüntünün kaba parmak izi: aynı görsel ve yerleşim için ayırma tekrar yapılmaz (dakikalık yenilemede pil harcamaz). */
    private fun iz(b: Bitmap): String {
        val k = Bitmap.createScaledBitmap(b, 12, 24, true); val p = IntArray(12 * 24); k.getPixels(p, 0, 12, 0, 0, 12, 24); if (k !== b) k.recycle()
        var hsh = 17L; p.forEach { hsh = hsh * 31 + ((it shr 4) and 0x0F0F0F) }; return "${b.width}x${b.height}:$hsh"
    }

    /** Arka plan bitmap'ini (gerekirse) kişinin yeri doldurulmuş hâle getirir ve kişiyi ayrı ön katman olarak döndürür. */
    fun ayir(a: Bitmap): Pair<Bitmap, On?> {
        val anahtar = iz(a)
        val m = (onbellek.get(anahtar) ?: (runCatching { maske(a) }.getOrNull() ?: bos).also { onbellek.put(anahtar, it) }) as? Maske ?: return a to null
        val w = a.width; val h = a.height
        // Ön katman: kişinin kutusu (kenar yumuşak)
        var x0 = m.sw; var y0 = m.sh; var x1 = -1; var y1 = -1
        for (y in 0 until m.sh) for (x in 0 until m.sw) if (m.yumusak[y * m.sw + x] > .04f) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        if (x1 < 0) return a to null
        val sx = w / m.sw.toFloat(); val sy = h / m.sh.toFloat()
        val l = ((x0 - 1) * sx).toInt().coerceIn(0, w - 1); val t = ((y0 - 1) * sy).toInt().coerceIn(0, h - 1)
        val r = ((x1 + 2) * sx).toInt().coerceIn(l + 1, w); val b = ((y1 + 2) * sy).toInt().coerceIn(t + 1, h)
        val maskeB = Bitmap.createBitmap(m.sw, m.sh, Bitmap.Config.ARGB_8888)
        maskeB.setPixels(IntArray(m.sw * m.sh) { (((m.yumusak[it] * 255f).toInt().coerceIn(0, 255)) shl 24) or 0xFFFFFF }, 0, m.sw, 0, 0, m.sw, m.sh)
        val on = Bitmap.createBitmap(r - l, b - t, Bitmap.Config.ARGB_8888)
        val oc = Canvas(on); val fp = Paint(Paint.FILTER_BITMAP_FLAG)
        oc.drawBitmap(a, -l.toFloat(), -t.toFloat(), null)
        oc.drawBitmap(maskeB, null, RectF(-l.toFloat(), -t.toFloat(), (w - l).toFloat(), (h - t).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        maskeB.recycle()
        // Arka katman: kişinin yeri (biraz genişletilmiş) çevresindeki renklerle doldurulur; kişi kayınca arkada iz kalmaz.
        val arka = if (a.isMutable) a else a.copy(Bitmap.Config.ARGB_8888, true).also { a.recycle() }
        val dolguB = Bitmap.createBitmap(m.sw, m.sh, Bitmap.Config.ARGB_8888)
        dolguB.setPixels(IntArray(m.sw * m.sh) { (((m.delik[it] * 255f).toInt().coerceIn(0, 255)) shl 24) or (m.dolgu[it] and 0xFFFFFF) }, 0, m.sw, 0, 0, m.sw, m.sh)
        Canvas(arka).drawBitmap(dolguB, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), fp)
        dolguB.recycle()
        return arka to On(on, l, t)
    }

    private fun maske(a: Bitmap): Maske? {
        val sh = 512; val sw = maxOf(8, (sh * a.width / a.height.toFloat()).toInt())
        val k = Bitmap.createScaledBitmap(a, sw, sh, true)
        val sonuc = Tasks.await(ayirici.process(InputImage.fromBitmap(k, 0)), 15, TimeUnit.SECONDS)
        val mw = sonuc.width; val mh = sonuc.height
        val buf = sonuc.buffer.apply { rewind() }.asFloatBuffer()
        val ham = FloatArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) { val mx = (x * mw / sw).coerceIn(0, mw - 1); val my = (y * mh / sh).coerceIn(0, mh - 1); ham[y * sw + x] = buf.get(my * mw + mx) }
        val alan = ham.count { it > .5f } / ham.size.toFloat()
        if (alan < .02f || alan > .85f) { k.recycle(); return null }
        // Emin olunmayan yerler (şapka, saç) de kişiye katılır, iç boşluklar kapatılır.
        val kisi = icDoldur(genislet(genislet(FloatArray(ham.size) { if (ham[it] > .25f) 1f else 0f }, sw, sh, 4), sw, sh, 4, true), sw, sh)
        // Ön katman, arkada doldurulan yeri her zaman tam örter: telefon düz dururken resim aslıyla aynıdır, şapka/omuz silinmez.
        val delik = bulanik(genislet(kisi, sw, sh, 3), sw, sh, 1)
        val yumusak = bulanik(genislet(kisi, sw, sh, 7), sw, sh, 1)
        val px = IntArray(sw * sh); k.getPixels(px, 0, sw, 0, 0, sw, sh); k.recycle()
        return Maske(sw, sh, yumusak, delik, dolgu(px, delik, sw, sh))
    }

    /** r kadar genişletir ([dar] ise daraltır). */
    private fun genislet(v: FloatArray, w: Int, h: Int, r: Int, dar: Boolean = false): FloatArray {
        val a = FloatArray(v.size); val b = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) { var m = v[y * w + x]; for (d in -r..r) { val xx = x + d; if (xx in 0 until w) { val q = v[y * w + xx]; if (if (dar) q < m else q > m) m = q } }; a[y * w + x] = m }
        for (y in 0 until h) for (x in 0 until w) { var m = a[y * w + x]; for (d in -r..r) { val yy = y + d; if (yy in 0 until h) { val q = a[yy * w + x]; if (if (dar) q < m else q > m) m = q } }; b[y * w + x] = m }
        return b
    }
    /** Kenara ulaşmayan boşlukları kapatır. */
    private fun icDoldur(v: FloatArray, w: Int, h: Int): FloatArray {
        val dis = BooleanArray(v.size); val yigin = IntArray(v.size); var n = 0
        fun ekle(i: Int) { if (!dis[i] && v[i] < .5f) { dis[i] = true; yigin[n++] = i } }
        for (x in 0 until w) { ekle(x); ekle((h - 1) * w + x) }; for (y in 0 until h) { ekle(y * w); ekle(y * w + w - 1) }
        while (n > 0) { val i = yigin[--n]; val x = i % w; if (x > 0) ekle(i - 1); if (x < w - 1) ekle(i + 1); if (i >= w) ekle(i - w); if (i + w < v.size) ekle(i + w) }
        return FloatArray(v.size) { if (dis[it]) 0f else 1f }
    }

    private fun bulanik(v: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var a = v
        repeat(2) { val b = FloatArray(a.size)
            for (y in 0 until h) for (x in 0 until w) { var s = 0f; var n = 0
                for (dy in -r..r) { val yy = y + dy; if (yy < 0 || yy >= h) continue; for (dx in -r..r) { val xx = x + dx; if (xx < 0 || xx >= w) continue; s += a[yy * w + xx]; n++ } }
                b[y * w + x] = s / n }
            a = b }
        return a
    }

    /** Push-pull doldurma: bilinen pikseller (delik dışı) piramit boyunca ortalanıp deliğe yayılır; yumuşak ve dikişsiz. */
    private fun dolgu(px: IntArray, delik: FloatArray, w0: Int, h0: Int): IntArray {
        class Kat(val w: Int, val h: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray, val a: FloatArray)
        val n0 = w0 * h0
        val k0 = Kat(w0, h0, FloatArray(n0), FloatArray(n0), FloatArray(n0), FloatArray(n0))
        for (i in 0 until n0) { val wt = 1f - delik[i]; val p = px[i]; k0.a[i] = wt; k0.r[i] = ((p shr 16) and 255) * wt; k0.g[i] = ((p shr 8) and 255) * wt; k0.b[i] = (p and 255) * wt }
        val katlar = arrayListOf(k0)
        while (katlar.last().w > 2 || katlar.last().h > 2) {
            val u = katlar.last(); val w = (u.w + 1) / 2; val h = (u.h + 1) / 2; val n = w * h
            val k = Kat(w, h, FloatArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
            for (y in 0 until h) for (x in 0 until w) { var c = 0
                for (dy in 0..1) for (dx in 0..1) { val xx = x * 2 + dx; val yy = y * 2 + dy; if (xx >= u.w || yy >= u.h) continue; val j = yy * u.w + xx
                    k.r[y * w + x] += u.r[j]; k.g[y * w + x] += u.g[j]; k.b[y * w + x] += u.b[j]; k.a[y * w + x] += u.a[j]; c++ }
                val i = y * w + x; k.r[i] /= c; k.g[i] /= c; k.b[i] /= c; k.a[i] /= c }
            katlar.add(k)
        }
        // En kaba kat: normalize
        katlar.last().let { k -> for (i in k.a.indices) { val a = k.a[i]; if (a > 1e-4f) { k.r[i] /= a; k.g[i] /= a; k.b[i] /= a } else { k.r[i] = 40f; k.g[i] = 40f; k.b[i] = 40f }; k.a[i] = 1f } }
        for (li in katlar.size - 2 downTo 0) {
            val f = katlar[li]; val c = katlar[li + 1]
            for (y in 0 until f.h) for (x in 0 until f.w) {
                // Kaba kattan çift doğrusal örnekleme
                val cx = ((x + .5f) / 2f - .5f).coerceIn(0f, c.w - 1f); val cy = ((y + .5f) / 2f - .5f).coerceIn(0f, c.h - 1f)
                val ix = cx.toInt(); val iy = cy.toInt(); val fx = cx - ix; val fy = cy - iy; val ix2 = minOf(ix + 1, c.w - 1); val iy2 = minOf(iy + 1, c.h - 1)
                fun ort(v: FloatArray) = (v[iy * c.w + ix] * (1 - fx) + v[iy * c.w + ix2] * fx) * (1 - fy) + (v[iy2 * c.w + ix] * (1 - fx) + v[iy2 * c.w + ix2] * fx) * fy
                val i = y * f.w + x; val kalan = 1f - f.a[i].coerceIn(0f, 1f)
                f.r[i] += kalan * ort(c.r); f.g[i] += kalan * ort(c.g); f.b[i] += kalan * ort(c.b); f.a[i] = 1f
            }
        }
        return IntArray(n0) { 0xFF shl 24 or (k0.r[it].toInt().coerceIn(0, 255) shl 16) or (k0.g[it].toInt().coerceIn(0, 255) shl 8) or k0.b[it].toInt().coerceIn(0, 255) }
    }
}

/** Telefon eğimi → kayma miktarı (-1..1). Sensör gürültüsü süzülür, sınırda sert durma yerine yumuşak doygunluk (tanh) kullanılır,
 *  görüntü her karede zamana bağlı yumuşatmayla hedefe yaklaşır: sensör olay hızından ve kare atlamalarından bağımsız, sıçramasız hareket. */
class Egim {
    private var gx = Float.NaN; private var gy = 0f
    private var bx = 0f; private var by = 0f
    private var hx = 0f; private var hy = 0f
    private var sonBesle = 0L; private var sonAdim = 0L
    var x = 0f; private set
    var y = 0f; private set
    fun besle(ex: Float, ey: Float) {
        val t = System.nanoTime()
        if (gx.isNaN()) { gx = ex; gy = ey; bx = ex; by = ey; sonBesle = t; return }
        val dt = ((t - sonBesle) / 1e9f).coerceIn(0f, .25f); sonBesle = t
        // Ham sensör alçak geçiren süzgeçten geçer (titreme gider), referans duruş birkaç saniyede yavaşça yeni tutuşa uyar.
        val a = 1f - kotlin.math.exp(-dt / .07f); gx += (ex - gx) * a; gy += (ey - gy) * a
        val b = 1f - kotlin.math.exp(-dt / 8f); bx += (gx - bx) * b; by += (gy - by) * b
        hx = kotlin.math.tanh((gx - bx) / 1.4f); hy = kotlin.math.tanh((gy - by) / 1.4f)
    }
    /** Bir görüntü karesi ilerletir; hareket sürüyorsa true. */
    fun adim(): Boolean {
        val t = System.nanoTime()
        val dt = if (sonAdim == 0L) .016f else ((t - sonAdim) / 1e9f).coerceIn(0f, .1f); sonAdim = t
        val k = 1f - kotlin.math.exp(-dt / .15f)
        x += (hx - x) * k; y += (hy - y) * k
        return abs(hx - x) > .0008f || abs(hy - y) > .0008f
    }
    /** Görünmezken bekleyen zaman farkı atlanır (geri dönüşte sıçrama olmaz). */
    fun durakla() { sonAdim = 0L }
    fun sifirla() { x = 0f; y = 0f; hx = 0f; hy = 0f; gx = Float.NaN; sonAdim = 0L }
}
/** Eğim sensörü: telefonda yerçekimi sensörü (el titremesinden arınmış), yoksa ivmeölçer. Emülatör testi ivmeölçeri zorlayabilir. */
fun egimSensoru(ctx: Context, sm: SensorManager?): Sensor? {
    val ivme = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE).getBoolean("ivmeSensoru", false)
    return (if (ivme) null else sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
}
/** Arka plan büyütmesi (kayma payı): Az / Orta / Çok. Ön katman (kişi) arka planın bu oranı kadar kayar. */
fun parallaxPay(st: Store) = if (st.parallaxAcik) floatArrayOf(1.08f, 1.12f, 1.16f)[st.parallaxGuc.coerceIn(1, 3) - 1] else 1f
const val ON_KAYMA = .4f

class ParallaxDuvar : WallpaperService() {
    override fun onCreateEngine(): Engine = Motor()

    inner class Motor : Engine(), SensorEventListener {
        private val h = Handler(Looper.getMainLooper())
        private val is_ = Executors.newSingleThreadExecutor()
        private var sm: SensorManager? = null
        @Volatile private var arkaB: Bitmap? = null; private var ustB: Bitmap? = null; private var onK: Derinlik.On? = null
        private val egim = Egim()
        @Volatile private var hareket = true
        private var w = 0; private var hg = 0
        /** Kareye bağlı çizim (Choreographer): ekran tazeleme hızında, yalnızca hareket sürerken çalışır. */
        private var gorunur = false; private var kareBekliyor = false
        private val kare = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(n: Long) { kareBekliyor = false; val devam = egim.adim(); ciz(); if (devam && gorunur) kareIste() }
        }
        private fun kareIste() { if (!kareBekliyor) { kareBekliyor = true; android.view.Choreographer.getInstance().postFrameCallback(kare) } }
        private fun kareDurdur() { android.view.Choreographer.getInstance().removeFrameCallback(kare); kareBekliyor = false; egim.durakla() }
        private val gecikmeli = Runnable { hazirla() }
        private fun yakinda() { h.removeCallbacks(gecikmeli); h.postDelayed(gecikmeli, 300) }
        /** Ayar değişince (saat stili, görsel, yerleşim) hemen yeniden çizilir. */
        private val kilitYenile = Runnable { kilitBas(true) }
        private fun kilitBas(zorla: Boolean = false) { runCatching { is_.execute { runCatching { Degistirici.kilideBas(this@ParallaxDuvar, zorla) } } } }
        private fun kilitModuAcik() = !isPreview && Degistirici.kilitResimli(this@ParallaxDuvar)
        private val ayarDinle = SharedPreferences.OnSharedPreferenceChangeListener { _, ad -> if (ad in Degistirici.KAYIT_ANAHTARLARI) return@OnSharedPreferenceChangeListener
            yakinda(); if (kilitModuAcik()) { h.removeCallbacks(kilitYenile); h.postDelayed(kilitYenile, 1500) } }
        /** Kilit açılınca/ekran açılınca: kilit ekranında saat gizli, ana ekranda görünür. */
        private var kilitModu = false
        private val alici = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                kilitModu = when (i?.action) {
                    Intent.ACTION_SCREEN_OFF -> true
                    Intent.ACTION_USER_PRESENT -> false
                    else -> (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
                }
                // Ekran kapanırken kilit görünümü hemen hazırlanır; açılışta telefon saatiyle çakışmaz.
                if (i?.action == Intent.ACTION_SCREEN_OFF) { h.removeCallbacks(gecikmeli); hazirla() } else yakinda()
                // Xiaomi: kilit ekranı resmi ekran kapanınca/açılınca ve kilit açıkken her dakika başında güncel saatle yeniden basılır.
                if (kilitModuAcik()) {
                    h.removeCallbacks(kilitDakika)
                    if (i?.action != Intent.ACTION_USER_PRESENT) { kilitBas(); if (i?.action == Intent.ACTION_SCREEN_ON) h.postDelayed(kilitDakika, 60_000L - System.currentTimeMillis() % 60_000L + 300) }
                }
            }
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            getSharedPreferences("kilit", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(ayarDinle)
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
            runCatching { if (Build.VERSION.SDK_INT >= 33) registerReceiver(alici, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(alici, f) }
            // Kilit ekranında ayrı bir sabit resim varsa kaldırılır: kilit ekranını da bu canlı duvar kâğıdı (dönen ibreler) çizer.
            if (kilitModuAcik()) kilitBas()
            else if (!isPreview && !Degistirici.kilitParallax(this@ParallaxDuvar) && !Degistirici.kilitBirakildi(this@ParallaxDuvar)) runCatching { val wm = WallpaperManager.getInstance(this@ParallaxDuvar); if (wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0) wm.clear(WallpaperManager.FLAG_LOCK) }
        }
        private val dakika = object : Runnable { override fun run() { hazirla(); h.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L) } }
        /** Kilit ekranı açıkken (Xiaomi kilit resmi) saat her dakika başında yenilenir. */
        private val kilitDakika = object : Runnable { override fun run() {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (km?.isKeyguardLocked == true && pm?.isInteractive == true) { kilitBas(); h.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 300) }
        } }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height); w = width; hg = height; hazirla()
        }
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) { super.onSurfaceRedrawNeeded(holder); if (arkaB == null) hazirla() else ciz() }
        override fun onVisibilityChanged(visible: Boolean) {
            gorunur = visible
            if (visible) {
                sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                hareket = Store(this@ParallaxDuvar).parallaxAcik
                val s = if (hareket) egimSensoru(this@ParallaxDuvar, sm) else null
                if (s != null) sm?.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
                h.removeCallbacks(dakika); h.post(dakika)
            } else { sm?.unregisterListener(this); h.removeCallbacks(dakika); kareDurdur() }
        }
        override fun onDestroy() {
            kareDurdur(); sm?.unregisterListener(this); h.removeCallbacks(dakika); h.removeCallbacks(gecikmeli); h.removeCallbacks(kilitDakika); h.removeCallbacks(kilitYenile); is_.shutdown()
            getSharedPreferences("kilit", Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(ayarDinle)
            runCatching { unregisterReceiver(alici) }
            super.onDestroy()
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            if (!hareket) { sm?.unregisterListener(this); return }
            egim.besle(e.values[0], e.values[1])
            if (gorunur) kareIste()
        }
        private fun hazirla() {
            if (w == 0 || hg == 0) return
            val ww = w; val hh = hg
            is_.execute {
                runCatching {
                    val ctx = this@ParallaxDuvar; val st = Store(ctx); val gl = st.gorseller(); val sl = st.sozler()
                    if (st.gIndex !in gl.indices) st.gIndex = st.sec(gl, { it.acik }, st.gorselRastgele, -1)
                    if (st.sIndex !in sl.indices) st.sIndex = st.sec(sl, { it.acik }, st.sozRastgele, -1)
                    val g = gl.getOrNull(st.gIndex); val s = sl.getOrNull(st.sIndex)
                    hareket = st.parallaxAcik
                    // Xiaomi düzeni: ana ekran da önizleme ve kilit ekranıyla birebir aynı çizilir (aynı xiaomiKilit kodu).
                    val xd = Degistirici.xiaomiCizim(ctx) && st.xiaomiDuzen
                    val k = parallaxPay(st)
                    val kilitli = kilitModu || (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
                    val saatli = !kilitli || st.kilitSaati
                    val a: Bitmap; val u: Bitmap
                    if (xd) {
                        // Önizlemeyle aynı çizim; takvim ve söz üst katmanda sabit kalır, fotoğraf telefon eğildikçe kayar.
                        u = Bitmap.createBitmap(ww, hh, Bitmap.Config.ARGB_8888)
                        Cizici.ogeUst.set(Canvas(u))
                        val tam = try { Cizici.xiaomiKilit(ctx, ww, hh, g, s, st, false) } finally { Cizici.ogeUst.set(null) }
                        a = if (k > 1f) Bitmap.createScaledBitmap(tam, (ww * k).toInt(), (hh * k).toInt(), true).also { if (it !== tam) tam.recycle() } else tam
                    } else {
                        a = Cizici.ciz(ctx, (ww * k).toInt(), (hh * k).toInt(), g, s, st, saatCiz = saatli, katman = 1, ibre = true, kilit = kilitli)
                        u = Cizici.ciz(ctx, ww, hh, g, s, st, saatCiz = saatli, katman = 2, kilit = kilitli)
                    }
                    // Derinlik: kişi ayrı katmana alınır (hareket kapalıysa gerek yok)
                    // Önce derinliksiz resim hemen gösterilir (ekran açılınca/kilitte siyah kalmasın), kişi ayrımı sonra eklenir.
                    val derin = hareket && st.derinlik
                    // Yalnız ekranda henüz resim yokken; dakikalık yenilemede kişi katmanı bir an kaybolup sıçramasın.
                    if (derin && arkaB == null) koy(a, u, null)
                    // ayir bitmap'i yerinde değiştirdiği için ekrandaki resmin kopyası işlenir.
                    val (a2, on) = if (derin) Derinlik.ayir(a.copy(Bitmap.Config.ARGB_8888, true)) else a to null
                    koy(a2, u, on)
                }
            }
        }
        private fun koy(a2: Bitmap, u: Bitmap, on: Derinlik.On?) {
            h.post { if (!hareket) egim.sifirla(); val eskiA = arkaB; val eskiU = ustB; val eskiO = onK
                arkaB = a2; ustB = u; onK = on; ciz()
                if (eskiA !== a2) eskiA?.recycle(); if (eskiU !== u) eskiU?.recycle(); if (eskiO?.bmp !== on?.bmp) eskiO?.bmp?.recycle() }
        }
        private fun ciz() {
            val a = arkaB ?: return; val u = ustB ?: return
            val holder = surfaceHolder
            val c = runCatching { holder.lockHardwareCanvas() }.getOrNull() ?: runCatching { holder.lockCanvas() }.getOrNull() ?: return
            try {
                c.drawColor(Color.BLACK)
                val mx = (a.width - w) / 2f; val my = (a.height - hg) / 2f
                val dx = egim.x * mx; val dy = -egim.y * my
                val fp = Paint(Paint.FILTER_BITMAP_FLAG)
                c.drawBitmap(a, -mx + dx, -my + dy, fp)
                onK?.let { o -> c.drawBitmap(o.bmp, -mx + o.x + dx * ON_KAYMA, -my + o.y + dy * ON_KAYMA, fp) }
                c.drawBitmap(u, -dx * .25f, -dy * .25f, fp)
            } finally { holder.unlockCanvasAndPost(c) }
        }
    }
}

/** Uygulama içi arayüz teması (kilit ekranı temalarından ayrı). */
data class UiTema(val ad: String, val zemin: IntArray, val kart: Int, val cerceve: Int, val yazi: Int, val soluk: Int,
    val vurgu: Int, val vurgu2: Int, val vurguYazi: Int, val menu: Int, val menuSec: Int, val menuSecYazi: Int,
    val yaricap: Int, val acik: Boolean, val parilti: Boolean, val ikonRenk: IntArray, val serif: Boolean = false)

object UiTemalar {
    private fun c(s: Long) = s.toInt()
    val liste = listOf(
        UiTema("Neon Cam", intArrayOf(c(0xFF4B2BD6), c(0xFF1B1550), c(0xFF0D0B24)), c(0x1FFFFFFF), c(0x33FFFFFF), c(0xFFFFFFFF), c(0xFFB9B5E6),
            c(0xFF6D5DFC), c(0xFFB44CF0), c(0xFFFFFFFF), c(0xEE14103A), c(0xFF7C5CFF), c(0xFFFFFFFF), 22, false, true,
            intArrayOf(c(0xFF3B82F6), c(0xFF8B5CF6), c(0xFFEC4899), c(0xFF2A2560))),
        UiTema("Gece Premium", intArrayOf(c(0xFF1A1A1D), c(0xFF0E0E10), c(0xFF0B0B0C)), c(0xFF1B1B1E), c(0x18FFFFFF), c(0xFFF5F5F5), c(0xFF8E8E93),
            c(0xFFEA4A1F), c(0xFFF59E0B), c(0xFFFFFFFF), c(0xF01C1C1F), c(0xFFF5F5F5), c(0xFF111111), 20, false, false,
            intArrayOf(c(0xFF2A2A2E), c(0xFF2A2A2E), c(0xFF2A2A2E), c(0xFFF97316))),
        UiTema("Koyu Ayar", intArrayOf(c(0xFF000000), c(0xFF000000), c(0xFF000000)), c(0xFF1C1C1E), c(0x14FFFFFF), c(0xFFFFFFFF), c(0xFF8E8E93),
            c(0xFF5B3DF5), c(0xFF7B61FF), c(0xFFFFFFFF), c(0xF21C1C1E), c(0xFF3A3A3C), c(0xFFFFFFFF), 16, false, false,
            intArrayOf(c(0xFF2C2C2E), c(0xFF2C2C2E), c(0xFF2C2C2E), c(0xFF5B3DF5))),
        UiTema("Açık Cam", intArrayOf(c(0xFFEEF0FF), c(0xFFF7F2FF), c(0xFFE9F0FF)), c(0xD9FFFFFF), c(0xFFFFFFFF), c(0xFF1D1B3A), c(0xFF6B6A8A),
            c(0xFF6366F1), c(0xFF8B5CF6), c(0xFFFFFFFF), c(0xEBFFFFFF), c(0xFFE4E6FF), c(0xFF4F46E5), 22, true, false,
            intArrayOf(c(0xFF6366F1), c(0xFF8B5CF6), c(0xFFEC4899), c(0xFFF59E0B))),
        UiTema("Cumhuriyet", intArrayOf(c(0xFF1D2B52), c(0xFF0B1426), c(0xFF070D1A)), c(0x17FFFFFF), c(0x4DD4AF37), c(0xFFF8F4EA), c(0xFFA9B1C6),
            c(0xFFE30A17), c(0xFFA50E22), c(0xFFFFFFFF), c(0xEE0D1830), c(0xFFE30A17), c(0xFFFFFFFF), 18, false, true,
            intArrayOf(c(0xFFE30A17), c(0xFF1D2B52), c(0xFF1D2B52), c(0xFFD4AF37)), serif = true)
    )
}

class MainActivity : AppCompatActivity() {
    private lateinit var st: Store
    private lateinit var t: UiTema
    private lateinit var sayfaKutu: LinearLayout
    private lateinit var kaydir: ScrollView
    private lateinit var menuView: View
    private var sayfa = 0
    private var onizleme: ImageView? = null
    private var onizlemeUst: ImageView? = null
    private var onizlemeOn: ImageView? = null
    private var sm: SensorManager? = null
    private val egim = Egim()
    /** Ana sayfadaki önizlemede parallax: telefon eğildikçe arka plan kayar, saat/söz katmanı ters yönde az kayar. */
    private val dinleyici = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val iv = onizleme ?: return; val u = onizlemeUst ?: return
            egim.besle(e.values[0], e.values[1]); egim.adim()
            val mx = iv.width * (iv.scaleX - 1f) / 2f; val my = iv.height * (iv.scaleY - 1f) / 2f
            iv.translationX = egim.x * mx; iv.translationY = -egim.y * my
            onizlemeOn?.let { o -> o.translationX = iv.translationX * ON_KAYMA; o.translationY = iv.translationY * ON_KAYMA }
            u.translationX = -iv.translationX * .25f; u.translationY = -iv.translationY * .25f
        }
    }
    override fun onResume() {
        super.onResume(); KilitParallax.donus(this)
        sm = getSystemService(SENSOR_SERVICE) as? SensorManager
        if (st.parallaxAcik) egimSensoru(this, sm)?.let { sm?.registerListener(dinleyici, it, SensorManager.SENSOR_DELAY_GAME) }
        if (::sayfaKutu.isInitialized) {
            // Uygulama arka plandan dönünce önizleme, tarih ve "sıradaki değişim" güncel gösterilir; kilit resmi de tazelenir.
            if (dondu && sayfa == 0) yenile()
            dondu = false; dakikaKur()
            arka.execute { if (st.uygulandi) runCatching { Degistirici.tazele(applicationContext) }; runCatching { Degistirici.alarmKur(applicationContext) } }
            SaatServisi.guncelle(this)
        }
        // Saat isteniyor ama canlı duvar kâğıdımız kurulu değilse kilit ekranında saat görünmez: her açılışta bir kez hatırlat.
        val canli = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        if (!canliSoruldu && !canli && !Degistirici.kilitResimli(this) && !(Degistirici.xiaomiCizim(this) && st.xiaomiDuzen) && st.saatStili != Store.SAAT_YOK && !intent.hasExtra("tamEkranTema") && !intent.hasExtra("secGorsel") && !intent.hasExtra("sayfa") && !intent.hasExtra("uiTema") && !intent.hasExtra("kilitSaati")) {
            canliSoruldu = true
            AlertDialog.Builder(this).setTitle("Kilit ekranında saat görünmüyor")
                .setMessage("Saat ve takvim kartları ile dönen ibreler yalnızca canlı duvar kâğıdında çizilir. Şu an telefonda sabit resim var.\n\nKurulum ekranında \"Ana ekran ve kilit ekranı\" seçin.")
                .setPositiveButton("Canlı saati kur") { _, _ -> parallaxKur() }.setNegativeButton("Sonra", null).show()
        }
    }
    private var canliSoruldu = false
    private var dondu = false
    /** Ana sayfa açık kaldıkça önizlemedeki saat ve tarih her dakika başı yenilenir. */
    private val dakikaH = Handler(Looper.getMainLooper())
    private val dakikaBasi = object : Runnable { override fun run() { if (sayfa == 0) onizle(); dakikaKur() } }
    private fun dakikaKur() { dakikaH.removeCallbacks(dakikaBasi); dakikaH.postDelayed(dakikaBasi, 60_300L - System.currentTimeMillis() % 60_000L) }
    private var parallaxSoruldu = false
    override fun onPause() { dondu = true; dakikaH.removeCallbacks(dakikaBasi); sm?.unregisterListener(dinleyici); super.onPause() }
    private var temaKutu: LinearLayout? = null
    private var sozKategori = "Tümü"
    private val arka = Executors.newSingleThreadExecutor()
    private val dp get() = resources.displayMetrics.density

    private val SIKLIK = listOf(15, 30, 60, 180, 1440)
    private val SIKLIK_AD = listOf("15 dakika", "30 dakika", "Saat başı", "3 saat", "Günlük")
    private val HEDEF_AD = listOf("Kilit ekranı", "Ana ekran", "İkisi birden")
    private val SAAT_AD = listOf("Kapalı", "Dijital", "Analog", "Takvim yaprağı", "Dev rakam")

    private val gorselSec = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val l = st.gorseller(); val onceki = st.gIndex
        uris.forEach { u ->
            runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            l.add(Gorsel("u${System.nanoTime()}", u.lastPathSegment?.substringAfterLast('/')?.take(24) ?: "Görselim", u.toString(), -1))
        }
        st.kaydetGorseller(l); st.gIndex = l.size - 1
        // Seçilen görseller hemen uygulama klasörüne kopyalanır (kilit ekranı ve duvar kâğıdı yarım görsel çizmesin).
        val kopyala = uris.map { it.toString() }
        arka.execute {
            val eksik = kopyala.filter { runCatching { Cizici.yerelKopya(this, it) }.getOrNull() == null }
            runOnUiThread {
                // Okunamayan dosya listede boş kart olarak kalmaz, kilide boş zemin gelmez.
                if (eksik.isNotEmpty()) { val x = st.gorseller(); x.removeAll { it.uri in eksik }; st.kaydetGorseller(x); st.gIndex = if (eksik.size < kopyala.size) x.size - 1 else onceki }
                yenile(); Toast.makeText(this, if (eksik.isEmpty()) "${kopyala.size} görsel eklendi" else "${eksik.size} görsel okunamadı. Buluttaysa önce telefona indirip yeniden ekleyin", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this)
        if (Degistirici.xiaomi && Degistirici.kilitParallax(this)) getSharedPreferences("kilit", MODE_PRIVATE).edit().putBoolean("kilitParallax", false).putBoolean("kilitOrtu", true).commit()
        if (intent.hasExtra("kilitOrtu")) KilitParallax.ayarla(this, intent.getBooleanExtra("kilitOrtu", false)) // test
        if (intent.hasExtra("uiTema")) st.uiTema = intent.getIntExtra("uiTema", 0)
        if (intent.hasExtra("sayfa")) sayfa = intent.getIntExtra("sayfa", 0)
        // Test/kısayol ekstraları (emülatör testleri bunları kullanır)
        // Test: APK içindeki bir görseli uygulama klasörüne kopyalayıp "kullanıcının eklediği görsel" gibi ekler (galeriden seçmenin yerine).
        intent.getStringExtra("ekleTest")?.let { ad -> runCatching {
            val f = java.io.File(filesDir, "test_" + ad.substringAfterLast('/')); varlikAc(this, ad).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val l = st.gorseller(); val u = Uri.fromFile(f).toString(); if (l.none { it.uri == u }) l.add(Gorsel("u${System.nanoTime()}", "Benim fotoğrafım", u, -1)); st.kaydetGorseller(l); st.gIndex = l.indexOfFirst { it.uri == u } } }
        if (intent.hasExtra("secGorsel")) st.gIndex = intent.getIntExtra("secGorsel", 0)
        // Test: Görseller sayfası çoklu seçim modunda, verilen sıradaki görseller işaretli
        intent.getStringExtra("isaretle")?.let { v -> val l = st.gorseller(); secimModu = true; v.split(',').mapNotNull { it.toIntOrNull() }.forEach { i -> l.getOrNull(i)?.let { isaretli.add(it.id) } } }
        if (intent.getBooleanExtra("degistir", false)) Thread { runCatching { Degistirici.uygula(applicationContext, false) } }.start() // test: saatlik değişim
        if (intent.hasExtra("saatStili")) st.saatStili = intent.getIntExtra("saatStili", Store.SAAT_DIJITAL)
        if (intent.hasExtra("kilitSaati")) st.kilitSaati = intent.getBooleanExtra("kilitSaati", false)
        if (intent.hasExtra("xiaomiDuzen")) st.xiaomiDuzen = intent.getBooleanExtra("xiaomiDuzen", false)
        if (intent.hasExtra("saatServisi")) st.saatServisi = intent.getBooleanExtra("saatServisi", false)
        // Test: seçili görselin saatini elle yerleştirir ("x" gibi geçersiz değer sıfırlar)
        intent.getStringExtra("serbestSoz")?.let { v -> st.gorseller().getOrNull(st.gIndex)?.let { gg -> st.kaydetSerbestSoz(gg.id, v.split(',').mapNotNull { x -> x.toFloatOrNull() }.takeIf { it.size == 3 }?.toFloatArray()) } }
        intent.getStringExtra("serbest")?.let { v -> st.gorseller().getOrNull(st.gIndex)?.let { gg -> st.kaydetSerbest(gg.id, v.split(',').mapNotNull { x -> x.toFloatOrNull() }.takeIf { it.size == 3 }?.toFloatArray()) } }
        // Test: canlı duvar kâğıdını sabit renkle değiştirir; kilit resmini yalnızca saat servisi günceller.
        if (intent.getBooleanExtra("statikDuvar", false)) runCatching { val bb = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF203040.toInt()) }; WallpaperManager.getInstance(this).setBitmap(bb, null, true, WallpaperManager.FLAG_SYSTEM) }
        if (intent.hasExtra("kilitResmi")) getSharedPreferences("kilit", MODE_PRIVATE).edit().putBoolean("kilitResmi", intent.getBooleanExtra("kilitResmi", false)).commit()
        if (intent.hasExtra("telSaat")) st.telSaat = intent.getIntExtra("telSaat", 0)
        if (intent.hasExtra("ivmeSensoru")) getSharedPreferences("kilit", MODE_PRIVATE).edit().putBoolean("ivmeSensoru", intent.getBooleanExtra("ivmeSensoru", false)).commit() // test: emülatörde eğim ivmeölçerden
        if (intent.hasExtra("pGuc")) getSharedPreferences("kilit", MODE_PRIVATE).edit().putInt("pGuc", intent.getIntExtra("pGuc", 2)).commit() // test: hareket miktarı
        if (intent.hasExtra("kilitParallax")) getSharedPreferences("kilit", MODE_PRIVATE).edit().putBoolean("kilitParallax", intent.getBooleanExtra("kilitParallax", false)).commit()
        if (intent.getBooleanExtra("eskiDegisim", false)) st.sonDegisim = 1L // test: son değişim çok eski (servis yeniden başlamış gibi)
        if (intent.hasExtra("saatBoyut")) st.saatBoyut = intent.getIntExtra("saatBoyut", 2)
        if (intent.getBooleanExtra("uygula", false)) { st.hedef = Store.HEDEF_IKISI
            Thread { runCatching { Degistirici.uygula(this, false, elle = true) }; runOnUiThread { finish() } }.start(); return }
        if (intent.hasExtra("tamEkranTema")) { tamEkran(intent.getIntExtra("tamEkranTema", 0)); return }
        if (intent.getBooleanExtra("widgetTest", false)) { widgetTest(); return }
        runCatching { Degistirici.zamanla(this) }; SaatServisi.guncelle(this)
        kur()
        if (intent.getBooleanExtra("duzenle", false)) st.gorseller().getOrNull(st.gIndex)?.let { gg -> window.decorView.post { duzenleyici(gg) } }
    }

    /** Bütün ekranı seçili arayüz temasıyla yeniden kurar. */
    private fun kur() {
        t = UiTemalar.liste[st.uiTema.coerceIn(0, UiTemalar.liste.size - 1)]
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = true // 3 tuşlu gezinmede tuşların arkası yarı saydam zemin
        WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = t.acik; isAppearanceLightNavigationBars = t.acik }
        val gl = st.gorseller(); val sl = st.sozler()
        if (st.gIndex !in gl.indices) st.gIndex = st.sec(gl, { it.acik }, false, -1)
        if (st.sIndex !in sl.indices) st.sIndex = st.sec(sl, { it.acik }, false, -1)
        val kok = FrameLayout(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TL_BR, t.zemin) }
        sayfaKutu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(40), px(18), px(130)) }
        kaydir = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(sayfaKutu) }
        kok.addView(kaydir, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        menuView = menuOlustur()
        // Sayfa değişince kök görünüm yeniden kurulur; sistem çubuğu boşlukları hemen (son bilinen değerle) uygulanır, sonra yeniden istenir.
        ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(WindowInsetsCompat.Type.systemBars())?.let { sonUst = it.top; sonAlt = it.bottom }
        sayfaKutu.setPadding(px(18), sonUst + px(14), px(18), sonAlt + px(130))
        kok.addView(menuView, FrameLayout.LayoutParams(MATCH_PARENT, px(66), Gravity.BOTTOM).apply { setMargins(px(16), 0, px(16), sonAlt + px(14)) })
        ViewCompat.setOnApplyWindowInsetsListener(kok) { _, ins ->
            val s = ins.getInsets(WindowInsetsCompat.Type.systemBars()); sonUst = s.top; sonAlt = s.bottom
            sayfaKutu.setPadding(px(18), s.top + px(14), px(18), s.bottom + px(130))
            (menuView.layoutParams as FrameLayout.LayoutParams).bottomMargin = s.bottom + px(14); menuView.requestLayout()
            // Alttan tuşlu (3 tuşlu gezinme) telefonlarda çoklu seçim çubuğu da tuşların üstünde kalsın
            secimCubugu?.let { cb -> (cb.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin = s.bottom + px(14); cb.requestLayout() }
            ins }
        setContentView(kok)
        ViewCompat.requestApplyInsets(kok)
        sayfaCiz()
    }
    private var sonUst = 0; private var sonAlt = 0

    private fun yenile() { val y = kaydir.scrollY; sayfaKutu.removeAllViews(); sayfaCiz(); kaydir.post { kaydir.scrollTo(0, y) } }

    private fun sayfaCiz() {
        onizleme = null; onizlemeUst = null; onizlemeOn = null; temaKutu = null
        when (sayfa) { 1 -> gorselSayfa(); 2 -> sozSayfa(); 3 -> ayarSayfa(); else -> anaSayfa() }
    }

    // ---------- Alt menü ----------
    private fun menuOlustur(): View {
        val m = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(6), px(6), px(6), px(6))
            background = sekil(t.menu, 40, t.cerceve); elevation = px(12).toFloat() }
        listOf("🏠" to "Ana", "🖼️" to "Görseller", "💬" to "Sözler", "⚙️" to "Ayarlar").forEachIndexed { i, (ik, ad) ->
            val sec = i == sayfa
            val o = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                if (sec) { background = if (t.parilti) gradyan(t.vurgu, t.vurgu2, 40) else sekil(t.menuSec, 40); if (t.parilti) parilt(this) }
                setOnClickListener { if (sayfa != i) { sayfa = i; secimModu = false; isaretli.clear(); kur() } } }
            o.addView(yazi(ik, 16f).apply { gravity = Gravity.CENTER; alpha = if (sec) 1f else .6f })
            o.addView(yazi(ad, 10.5f, if (sec) t.menuSecYazi else t.soluk, sec).apply { gravity = Gravity.CENTER })
            m.addView(o, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = px(2); marginEnd = px(2) })
        }
        return m
    }

    // ---------- Ana ----------
    private fun anaSayfa() {
        baslik("Atatürk Kilit"); altBaslik("Kilit ekranınız şu an böyle görünüyor · dokunun: tam ekran · basılı tutun: saati ve sözü elle taşıyın")
        // Telefon oranında çerçeve: görsel kırpılmadan, kilit ekranında göründüğü gibi
        val dm = resources.displayMetrics
        val (ew, eh) = ekranBoyu(this)
        val oh = minOf((px(230) * eh / ew.toFloat()).toInt(), maxOf(px(280), resources.displayMetrics.heightPixels - px(480))); val ow = (oh * ew / eh.toFloat()).toInt()
        val cerceve = FrameLayout(this).apply { background = sekil(Color.BLACK, 30, t.cerceve); setPadding(px(6), px(6), px(6), px(6))
            setOnClickListener { startActivity(Intent(this@MainActivity, MainActivity::class.java).putExtra("tamEkranTema", st.tema).putExtra("onizleme", true)) }
            setOnLongClickListener { st.gorseller().getOrNull(st.gIndex)?.let { duzenleyici(it) }; true } }
        val ic = FrameLayout(this); yuvarlat(ic, 24)
        val arkaIv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        val ustIv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        val onIv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        ic.addView(arkaIv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); ic.addView(onIv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); ic.addView(ustIv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        cerceve.addView(ic, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (t.parilti) parilt(cerceve)
        onizleme = arkaIv; onizlemeUst = ustIv; onizlemeOn = onIv
        sayfaKutu.addView(cerceve, LinearLayout.LayoutParams(ow, oh).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(14) })
        yatay(hap("Sonraki", false) { sonraki() }, hap("Şimdi uygula", true) { uygula() })
        yatay(hap("🧭 Yerleşim", false) { st.gorseller().getOrNull(st.gIndex)?.let { yerlesimDialog(it) } }, hap("✨ Parallax", false) { parallaxKur() })
        parallaxKarti()
        bolum("Hızlı işlemler")
        val h = LinearLayout(this)
        listOf("🖼️" to "Görsel ekle", "✍️" to "Söz ekle", "🌙" to "Ekran koruyucu", "🔀" to "Karıştır").forEachIndexed { i, (ik, ad) ->
            val k = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { hizli(i) } }
            val daire = yazi(ik, 22f).apply { gravity = Gravity.CENTER; background = sekil(t.ikonRenk[i], (t.yaricap * 0.8f).toInt(), t.cerceve); if (t.parilti && i < 3) parilt(this) }
            k.addView(daire, LinearLayout.LayoutParams(px(58), px(58)))
            k.addView(yazi(ad, 11.5f, t.soluk).apply { gravity = Gravity.CENTER; setPadding(0, px(7), 0, 0) })
            h.addView(k, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        ekle(h, 2)
        val bilgi = kart().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), px(15), px(16), px(15))
            setOnClickListener { sayfa = 3; kur() } }
        bilgi.addView(yazi("Otomatik değişim", 14.5f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bilgi.addView(yazi(if (st.aktif) sonrakiZaman() else "Kapalı  ›", 14.5f, t.vurgu, true))
        ekle(bilgi, 18)
        val g = st.gorseller(); val s = st.sozler()
        val ozet = kart().apply { setPadding(px(16), px(14), px(16), px(14)) }
        ozet.addView(yazi("Dönüşte", 12.5f, t.soluk))
        ozet.addView(yazi("${g.count { it.acik }} görsel  ·  ${s.count { it.acik }} söz", 17f, t.yazi, true).apply { setPadding(0, px(4), 0, 0) })
        ekle(ozet, 10)
        onizle()
    }

    private fun onizle() {
        val iv = onizleme ?: return; val ust = onizlemeUst
        val g = st.gorseller(); val s = st.sozler()
        val dm = resources.displayMetrics
        val (ew, eh) = ekranBoyu(this); val bw = 540; val bh = (540f * eh / ew).toInt()
        arka.execute {
            st.sozSec(g, s, false)
            val gg = g.getOrNull(st.gIndex); val ss = s.getOrNull(st.sIndex)
            val xd = Degistirici.xiaomiCizim(this) && st.xiaomiDuzen
            if (ust == null) { val bmp = if (xd) Cizici.xiaomiKilit(this, bw, bh, gg, ss, st, true) else Cizici.ciz(this, bw, bh, gg, ss, st); runOnUiThread { iv.setImageBitmap(bmp) }; return@execute }
            // Önizleme de canlı duvar kâğıdı gibi katmanlı: arka plan (büyütülmüş), kişi (derinlik), saat/takvim/söz (sabit üst katman).
            val k = parallaxPay(st)
            val a: Bitmap; val u: Bitmap
            if (xd) {
                u = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                Cizici.ogeUst.set(Canvas(u))
                val tam = try { Cizici.xiaomiKilit(this, bw, bh, gg, ss, st, true) } finally { Cizici.ogeUst.set(null) }
                a = if (k > 1f) Bitmap.createScaledBitmap(tam, (bw * k).toInt(), (bh * k).toInt(), true).also { if (it !== tam) tam.recycle() } else tam
            } else {
                a = Cizici.ciz(this, (bw * k).toInt(), (bh * k).toInt(), gg, ss, st, katman = 1)
                u = Cizici.ciz(this, bw, bh, gg, ss, st, katman = 2)
            }
            val (a2, on) = if (st.parallaxAcik && st.derinlik) Derinlik.ayir(a) else a to null
            // Ön katman önizlemede arka planla aynı boyutta saydam bitmap'e konur (aynı ölçekle kayar).
            val onTam = on?.let { o -> Bitmap.createBitmap(a2.width, a2.height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(o.bmp, o.x.toFloat(), o.y.toFloat(), null); o.bmp.recycle() } }
            runOnUiThread { iv.setImageBitmap(a2); ust.setImageBitmap(u); iv.scaleX = k; iv.scaleY = k
                onizlemeOn?.let { o -> o.setImageBitmap(onTam); o.scaleX = k; o.scaleY = k } }
        }
    }

    private fun sonrakiZaman(): String {
        val k = Calendar.getInstance().apply { timeInMillis = Degistirici.sonrakiDegisim(st) }
        return "%02d:%02d  ›".format(k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
    }
    private fun sonraki() = arka.execute {
        val gl = st.gorseller(); st.gorselIlerle(gl)
        st.sozSec(gl, st.sozler(), true)
        runOnUiThread { if (sayfa == 0) onizle() }
    }
    /** Pil optimizasyonundan muafiyet ister; telefon reddederse uygulama ayarlarını açar. */
    private fun pilAyari() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) { Toast.makeText(this, "Pil kısıtlaması zaten kaldırılmış", Toast.LENGTH_SHORT).show(); return }
        runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
            .onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
    }
    /** Xiaomi'nin otomatik başlatma ekranı; yoksa uygulama ayarları. */
    private fun otoBaslat() {
        runCatching { startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))) }
            .onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
    }
    private fun uygula() = arka.execute {
        if (st.hedef != Store.HEDEF_ANA) KilitParallax.sahiplen(this)
        val ok = runCatching { Degistirici.uygula(this, false, elle = true) }.isSuccess
        val g = st.gorseller().getOrNull(st.gIndex)
        val sahneMi = st.sahneSaati && Sahneler.bul(this, g?.uri) != null
        val canli = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        val saatIstendi = sahneMi || st.saatStili != Store.SAAT_YOK
        // Xiaomi düzeninde saat telefonun kendi saatidir: "saat için canlı duvar kâğıdı" uyarısı gereksiz (kullanıcı her uygulamada çıktığından şikâyet etti).
        val xiaomiSaat = Degistirici.xiaomiCizim(this) && st.xiaomiDuzen
        runOnUiThread {
            if (ok && !canli && st.parallaxAcik && (st.hedef != Store.HEDEF_KILIT || !parallaxSoruldu)) {
                // Parallax açık ama canlı duvar kâğıdı kurulu değil (başka uygulama ya da sabit resim almış): uyarı yerine doğrudan kurulum ekranı açılır. Yoksa ana ekranda sabit resim kalır, parallax durur.
                parallaxSoruldu = true
                Toast.makeText(this, "Resim uygulandı. Ana ekranda parallax için açılan ekranı onaylayın", Toast.LENGTH_LONG).show()
                runCatching { startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, ParallaxDuvar::class.java))) }
            } else if (ok && saatIstendi && !canli && !xiaomiSaat && !Degistirici.kilitResimli(this) && !parallaxSoruldu) { parallaxSoruldu = true
                AlertDialog.Builder(this).setTitle("Saat için canlı duvar kâğıdı gerekli")
                .setMessage("Resim uygulandı, ancak sabit resim dakikada bir yenilenemediği için üzerine saat ve ibre çizilmez.\n\nKilit ekranında ve ana ekranda çalışan saat (dijital, analog, sahne ibreleri) için canlı duvar kâğıdını kurun.")
                .setPositiveButton("Canlı saati kur") { _, _ -> parallaxKur() }.setNegativeButton("Sonra", null).show() }
            else Toast.makeText(this, if (ok) "Duvar kâğıdı uygulandı" else "Uygulanamadı", Toast.LENGTH_SHORT).show()
        }
    }
    private fun hizli(i: Int) { when (i) { 0 -> gorselSec.launch(arrayOf("image/*")); 1 -> sozEkle(); 2 -> runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }; else -> sonraki() } }

    // ---------- Görseller ----------
    /** Çoklu seçim modu: dokunulan görseller işaretlenir; alttaki çubukla toplu sil / aç / kapat. */
    private var secimModu = false
    private val isaretli = LinkedHashSet<String>()
    private var secimCubugu: View? = null
    private var secimSayac: TextView? = null
    private val kareGuncelle = HashMap<String, () -> Unit>()

    private fun benimMi(g: Gorsel) = g.uri != null && !g.uri.startsWith("asset:")
    private fun topluAyarla(f: (Gorsel) -> Boolean, mesaj: String? = null) {
        val x = st.gorseller(); x.forEach { it.acik = f(it) }; st.kaydetGorseller(x); ilkSecili(x); yenile(); yeniden()
        if (mesaj != null) Toast.makeText(this, mesaj, Toast.LENGTH_SHORT).show()
    }

    private fun gorselSayfa() {
        val l = st.gorseller()
        kareGuncelle.clear()
        isaretli.retainAll(l.map { it.id }.toSet())
        baslik("Görseller"); altBaslik("${l.size} görsel · ${l.count { it.acik }} seçili · dokun: seç/kaldır · basılı tut: seçenekler")
        yatay(hap("Şimdi uygula", true) { uygula() }, hap("+ Görsel ekle", false) { gorselSec.launch(arrayOf("image/*")) })
        // Hızlı seçim düğmeleri: hepsi, hiçbiri, çoklu seç (toplu silme)
        yatay(hap("✅ Hepsini seç", false) { topluAyarla({ true }) }, hap("⬜ Hiçbirini seçme", false) { topluAyarla({ false }, "Hiçbir görsel seçili değil: duvar kâğıdı değişmez") })
        yatay(hap(if (secimModu) "✖ Çoklu seçimi kapat" else "☑️ Çoklu seç / toplu sil", secimModu) { secimModuAyarla(!secimModu) })
        val g = kart()
        satir(g, "🇹🇷", "Yalnızca Atatürk görselleri", deger("")) { topluAyarla({ it.uri?.startsWith("asset:ataturk/") == true }) }
        satir(g, "🕰️", "Yalnızca saatli/takvimli sahneler", deger("")) { topluAyarla({ Sahneler.bul(this, it.uri) != null }) }
        satir(g, "📷", "Yalnızca benim eklediğim görseller", deger("")) {
            if (st.gorseller().none { benimMi(it) }) Toast.makeText(this, "Henüz eklediğiniz görsel yok: önce + Görsel ekle", Toast.LENGTH_LONG).show()
            else topluAyarla({ benimMi(it) }) }
        satir(g, "🔀", "Rastgele sıra", anahtar(st.gorselRastgele) { st.gorselRastgele = it })
        satir(g, "🔄", "Otomatik değiştir (görsel ve söz)", anahtar(st.aktif) { st.aktif = it; Degistirici.zamanla(this); SaatServisi.guncelle(this) })
        satir(g, "💬", "Atatürk görsellerinde yalnız Atatürk sözleri", anahtar(st.ataturkSozu) { st.ataturkSozu = it; yeniden() }, true)
        ekle(g, 12)
        bolum("${l.size} görsel")
        val izgara = GridLayout(this).apply { columnCount = 3 }
        val en = (resources.displayMetrics.widthPixels - px(36) - px(18)) / 3
        fun lp() = GridLayout.LayoutParams().apply { width = en; height = en * 16 / 9; setMargins(px(3), px(3), px(3), px(3)) }
        l.forEachIndexed { i, g -> izgara.addView(gorselKare(g, i, en), lp()) }
        val ekleK = yazi("＋", 30f, t.vurgu).apply { gravity = Gravity.CENTER
            background = sekil(t.kart, t.yaricap - 6).apply { setStroke(px(2), t.vurgu, px(7).toFloat(), px(5).toFloat()) }
            setOnClickListener { gorselSec.launch(arrayOf("image/*")) } }
        izgara.addView(ekleK, lp())
        ekle(izgara, 14)
        secimCubuguGoster()
    }

    private fun secimModuAyarla(ac: Boolean) {
        secimModu = ac; if (!ac) isaretli.clear(); yenile()
    }

    /** Çoklu seçimde alt menünün yerine geçen işlem çubuğu. */
    private fun secimCubuguGoster() {
        val kok = menuView.parent as? FrameLayout ?: return
        secimCubugu?.let { kok.removeView(it) }; secimCubugu = null
        if (!secimModu || sayfa != 1) { menuView.visibility = View.VISIBLE; return }
        menuView.visibility = View.INVISIBLE
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(10), px(8), px(10), px(8)); background = sekil(t.menu, 26, t.cerceve); elevation = px(12).toFloat() }
        val sayac = yazi("", 13f, t.yazi, true).apply { gravity = Gravity.CENTER }
        secimSayac = sayac; c.addView(sayac)
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun d(yaz: String, f: () -> Unit) = yazi(yaz, 12.5f, t.yazi, true).apply { gravity = Gravity.CENTER; setPadding(px(4), px(9), px(4), px(9)); background = sekil(t.kart, 18, t.cerceve); setOnClickListener { f() } }
        val hepsi = d("Tümü") { val l = st.gorseller(); if (isaretli.size == l.size) isaretli.clear() else { isaretli.clear(); isaretli.addAll(l.map { it.id }) }; kareGuncelle.values.forEach { it() }; sayacYaz() }
        val ac = d("Seç") { isaretliAyarla(true) }
        val kapa = d("Kaldır") { isaretliAyarla(false) }
        val sil = d("🗑 Sil") { isaretliSil() }.apply { setTextColor(0xFFE53935.toInt()) }
        val bitti = d("Bitti") { secimModuAyarla(false) }
        listOf(hepsi, ac, kapa, sil, bitti).forEachIndexed { i, v -> r.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(5) }) }
        c.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6) })
        val mlp = menuView.layoutParams as FrameLayout.LayoutParams
        kok.addView(c, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(mlp.leftMargin, 0, mlp.rightMargin, mlp.bottomMargin) })
        secimCubugu = c; sayacYaz()
    }
    private fun sayacYaz() { secimSayac?.text = if (isaretli.isEmpty()) "Görsellere dokunarak işaretleyin" else "${isaretli.size} görsel işaretli" }
    private fun isaretliAyarla(acik: Boolean) {
        if (isaretli.isEmpty()) { Toast.makeText(this, "Önce görsellere dokunup işaretleyin", Toast.LENGTH_SHORT).show(); return }
        val x = st.gorseller(); x.forEach { if (it.id in isaretli) it.acik = acik }; st.kaydetGorseller(x); ilkSecili(x)
        Toast.makeText(this, "${isaretli.size} görsel " + if (acik) "seçildi" else "seçimden kaldırıldı", Toast.LENGTH_SHORT).show()
        isaretli.clear(); secimModu = false; yenile(); yeniden()
    }
    private fun isaretliSil() {
        if (isaretli.isEmpty()) { Toast.makeText(this, "Önce silinecek görsellere dokunun", Toast.LENGTH_SHORT).show(); return }
        val n = isaretli.size; val hazir = st.gorseller().count { it.id in isaretli && !benimMi(it) }
        AlertDialog.Builder(this).setTitle("$n görsel silinsin mi?")
            .setMessage(if (hazir > 0) "$hazir tanesi uygulamayla gelen hazır görsel; silinince listeye geri gelmez." else "Telefonunuzdaki asıl fotoğraflar silinmez, yalnızca bu listeden çıkar.")
            .setPositiveButton("Sil") { _, _ -> topluSil(isaretli.toSet()); isaretli.clear(); secimModu = false; yenile(); yeniden() }
            .setNegativeButton("Vazgeç", null).show()
    }
    /** Görselleri listeden ve görsele özel ayarlarıyla birlikte siler; eklenen fotoğrafın okuma izni bırakılır. */
    private fun topluSil(ids: Set<String>) {
        val x = st.gorseller(); val secili = x.getOrNull(st.gIndex)?.id
        x.filter { it.id in ids }.forEach { g ->
            if (benimMi(g)) runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(g.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            st.kaydetSerbest(g.id, null); st.kaydetSerbestSoz(g.id, null); st.kaydetKirp(g.id, null)
        }
        x.removeAll { it.id in ids }; st.kaydetGorseller(x)
        st.gIndex = x.indexOfFirst { it.id == secili }.takeIf { it >= 0 } ?: x.indexOfFirst { it.acik }.takeIf { it >= 0 } ?: if (x.isEmpty()) -1 else 0
    }

    private fun gorselKare(g: Gorsel, i: Int, en: Int): View {
        val f = FrameLayout(this)
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = sekil(t.kart, t.yaricap - 6) }
        yuvarlat(iv, t.yaricap - 6)
        f.addView(iv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val rozet = yazi("✓", 12f, t.vurguYazi, true).apply { gravity = Gravity.CENTER; background = gradyan(t.vurgu, t.vurgu2, 20) }
        f.addView(rozet, FrameLayout.LayoutParams(px(22), px(22), Gravity.TOP or Gravity.END).apply { setMargins(0, px(6), px(6), 0) })
        // Çoklu seçim işareti (sol üst) ve işaretli çerçevesi
        val isaret = yazi("", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        f.addView(isaret, FrameLayout.LayoutParams(px(26), px(26), Gravity.TOP or Gravity.START).apply { setMargins(px(6), px(6), 0, 0) })
        val cerceve = View(this)
        f.addView(cerceve, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        fun durum(acik: Boolean) { iv.alpha = if (acik || secimModu) 1f else .4f; rozet.visibility = if (acik) View.VISIBLE else View.GONE }
        fun isaretCiz() {
            val var_ = g.id in isaretli
            isaret.visibility = if (secimModu) View.VISIBLE else View.GONE
            isaret.text = if (var_) "✓" else ""
            isaret.background = if (var_) sekil(0xFF1E88E5.toInt(), 13, Color.WHITE) else sekil(0x66000000, 13, Color.WHITE)
            cerceve.background = if (secimModu && var_) sekil(0x331E88E5, t.yaricap - 6).apply { setStroke(px(3), 0xFF1E88E5.toInt()) } else null
        }
        kareGuncelle[g.id] = { isaretCiz() }
        durum(g.acik); isaretCiz()
        arka.execute { val b = Cizici.arkaPlanKucuk(this, g, en / 2, en * 8 / 9); runOnUiThread { iv.setImageBitmap(b) } }
        f.setOnClickListener {
            if (secimModu) { if (!isaretli.remove(g.id)) isaretli.add(g.id); isaretCiz(); sayacYaz(); return@setOnClickListener }
            val x = st.gorseller(); val j = x.indexOfFirst { it.id == g.id }; if (j < 0) return@setOnClickListener
            x[j].acik = !x[j].acik; st.kaydetGorseller(x); durum(x[j].acik) }
        f.setOnLongClickListener {
            if (secimModu) { if (!isaretli.remove(g.id)) isaretli.add(g.id); isaretCiz(); sayacYaz(); return@setOnLongClickListener true }
            val benim = benimMi(g)
            val ops = arrayOf("☑️ Çoklu seç (toplu sil)", "Şimdi uygula", "Kilit önizlemesinde göster", "Saat ve söz yerleşimi", if (benim) "✋ Elle düzenle (saat yeri, fotoğrafın görünen alanı)" else "✋ Elle düzenle (saati taşı, büyüt/küçült)", if (benim) "Sil" else "Sil (hazır görsel)")
            AlertDialog.Builder(this).setTitle(g.ad).setItems(ops) { _, w ->
                when (w) {
                    0 -> { isaretli.clear(); isaretli.add(g.id); secimModuAyarla(true) }
                    1 -> { st.gIndex = i; uygula() }
                    2 -> { st.gIndex = i; sayfa = 0; kur() }
                    3 -> yerlesimDialog(g)
                    4 -> duzenleyici(g)
                    else -> AlertDialog.Builder(this).setTitle("Görsel silinsin mi?").setMessage(g.ad + if (benim) "" else "\n\nHazır görseller silinince listeye geri gelmez.").setPositiveButton("Sil") { _, _ -> topluSil(setOf(g.id)); yenile(); yeniden() }.setNegativeButton("Vazgeç", null).show()
                } }.show(); true }
        return f
    }

    // ---------- Sözler ----------
    private fun sozSayfa() {
        val l = st.sozler()
        fun kat(s: Soz) = s.kategori.ifBlank { "Benim" }
        val kategoriler = listOf("Tümü") + l.map { kat(it) }.distinct()
        if (sozKategori !in kategoriler) sozKategori = "Tümü"
        val gorunen = l.indices.filter { sozKategori == "Tümü" || kat(l[it]) == sozKategori }
        baslik("Sözler"); altBaslik("${l.size} söz · ${l.count { it.acik }} seçili · ${l.count { it.durum == "v" }} doğrulanmış kaynaklı · basılı tut: sil")
        val cipler = LinearLayout(this)
        kategoriler.forEach { k ->
            val sec = k == sozKategori
            val c = yazi(k, 13f, if (sec) t.vurguYazi else t.soluk, sec).apply { setPadding(px(14), px(8), px(14), px(8))
                background = if (sec) gradyan(t.vurgu, t.vurgu2, 40) else sekil(t.kart, 40, t.cerceve)
                setOnClickListener { sozKategori = k; yenile() } }
            cipler.addView(c, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(8) })
        }
        ekle(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(cipler) }, 14)
        val hepsiAcik = gorunen.all { l[it].acik }
        yatay(hap("Şimdi uygula", true) { uygula() }, hap("+ Söz ekle", false) { sozEkle() }, hap(if (hepsiAcik) "Bunları kaldır" else "Bunları seç", false) {
            val x = st.sozler(); gorunen.forEach { x[it].acik = !hepsiAcik }; st.kaydetSozler(x); yenile() })
        val g = kart()
        satir(g, "🇹🇷", "Atatürk fotoğraflarında yalnız Atatürk sözleri", anahtar(st.ataturkSozu) { st.ataturkSozu = it; yeniden() })
        satir(g, "🔄", "Otomatik değiştir (görsel ve söz)", anahtar(st.aktif) { st.aktif = it; Degistirici.zamanla(this); SaatServisi.guncelle(this) })
        satir(g, "⏱️", "Değişim sıklığı", deger(SIKLIK_AD[SIKLIK.indexOf(st.aralikDk).let { if (it < 0) 2 else it }])) {
            secDialog("Değişim sıklığı", SIKLIK_AD, SIKLIK.indexOf(st.aralikDk)) { st.aralikDk = SIKLIK[it]; Degistirici.zamanla(this); yenile() } }
        satir(g, "✅", "Yalnızca doğrulanmış sözler", anahtar(st.yalnizDogrulanmis) { st.yalnizDogrulanmis = it; yeniden() })
        satir(g, "📖", "Kaynak satırını göster", anahtar(st.kaynakGoster) { st.kaynakGoster = it; yeniden() }, true)
        ekle(g, 14)
        bolum("${gorunen.size} söz")
        gorunen.forEach { i -> ekle(sozKart(l[i], i), 8) }
    }

    private fun sozKart(s: Soz, i: Int): View {
        val k = kart().apply { orientation = LinearLayout.HORIZONTAL; setPadding(px(14), px(13), px(14), px(13)) }
        val kutu = yazi("", 12f, t.vurguYazi, true).apply { gravity = Gravity.CENTER }
        fun durum(a: Boolean) { kutu.text = if (a) "✓" else ""; kutu.background = if (a) gradyan(t.vurgu, t.vurgu2, 7) else sekil(Color.TRANSPARENT, 7, t.soluk) }
        durum(s.acik)
        k.addView(kutu, LinearLayout.LayoutParams(px(22), px(22)).apply { topMargin = px(2) })
        val m = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        m.addView(yazi("“${s.metin}”", 14.5f))
        m.addView(yazi(s.kisi + if (s.kaynak.isNotBlank()) " · ${s.kaynak}" else "", 12f, t.soluk).apply { setPadding(0, px(5), 0, 0) })
        val (rz, rr, ry) = when (s.durum) { "v" -> Triple("Doğrulandı", 0x332ECC71, 0xFF3DDC84.toInt()); "k" -> Triple("Kontrol edilmedi", 0x33F1C40F, 0xFFE6B800.toInt()); else -> Triple("Benim eklediğim", (t.vurgu and 0x00FFFFFF) or 0x33000000, t.vurgu) }
        m.addView(yazi(rz, 10.5f, ry, true).apply { setPadding(px(8), px(3), px(8), px(3)); background = sekil(rr, 6) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(7) })
        k.addView(m, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(12) })
        k.setOnClickListener { val x = st.sozler(); x[i].acik = !x[i].acik; st.kaydetSozler(x); durum(x[i].acik) }
        k.setOnLongClickListener {
            val ops = arrayOf("Şimdi uygula", "Kilit önizlemesinde göster", "Sil")
            AlertDialog.Builder(this).setItems(ops) { _, w ->
                if (w == 0) { st.sIndex = i; uygula() }
                else if (w == 1) { st.sIndex = i; sayfa = 0; kur() }
                else AlertDialog.Builder(this).setTitle("Söz silinsin mi?").setMessage("“" + s.metin.take(120) + "”").setPositiveButton("Sil") { _, _ -> val x = st.sozler(); x.removeAt(i); st.kaydetSozler(x); st.sIndex = -1; yenile() }.setNegativeButton("Vazgeç", null).show() }.show(); true }
        return k
    }

    private fun sozEkle() {
        val f = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(8), px(20), 0) }
        val m = EditText(this).apply { hint = "Söz metni"; minLines = 2 }
        val k = EditText(this).apply { hint = "Kimin sözü" }
        val y = EditText(this).apply { hint = "Kaynak ve yıl (isteğe bağlı)" }
        listOf(m, k, y).forEach { f.addView(it) }
        AlertDialog.Builder(this).setTitle("Söz ekle").setView(f).setNegativeButton("Vazgeç", null)
            .setPositiveButton("Ekle") { _, _ -> if (m.text.isBlank()) { Toast.makeText(this, "Söz metni boş olduğu için eklenmedi", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val l = st.sozler(); l.add(0, Soz("u${System.nanoTime()}", m.text.toString().trim(), k.text.toString().trim().ifEmpty { "Bilinmiyor" }, y.text.toString().trim(), "u"))
                st.kaydetSozler(l); st.sIndex = 0
                // Süzgeçler yeni sözü şu anki görselde göstermiyorsa nedeni söylenir.
                st.sozSec(st.gorseller(), l, false)
                Toast.makeText(this, when { st.sIndex == 0 -> "Söz eklendi"
                    st.yalnizDogrulanmis -> "Söz eklendi. Görünmesi için \"Yalnızca doğrulanmış sözler\"i kapatın"
                    else -> "Söz eklendi. Atatürk fotoğraflarında değil, diğer görsellerde çıkar" }, Toast.LENGTH_LONG).show()
                yenile() }.show()
    }

    // ---------- Ayarlar ----------
    private fun ayarSayfa() {
        baslik("Ayarlar")
        bolum("Uygulama teması")
        val tk = kart().apply { orientation = LinearLayout.HORIZONTAL; setPadding(px(8), px(12), px(8), px(10)) }
        UiTemalar.liste.forEachIndexed { i, u ->
            val sec = i == st.uiTema
            val k = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { st.uiTema = i; kur() } }
            val on = FrameLayout(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TL_BR, u.zemin).apply {
                cornerRadius = px(12).toFloat(); if (sec) setStroke(px(2), t.vurgu) else setStroke(maxOf(1, px(1)), t.cerceve) } }
            on.addView(View(this).apply { background = sekil(u.kart, 4, u.cerceve) }, FrameLayout.LayoutParams(MATCH_PARENT, px(16), Gravity.TOP).apply { setMargins(px(7), px(10), px(7), 0) })
            on.addView(View(this).apply { background = sekil(u.kart, 4, u.cerceve) }, FrameLayout.LayoutParams(MATCH_PARENT, px(10), Gravity.TOP).apply { setMargins(px(7), px(31), px(18), 0) })
            on.addView(View(this).apply { background = gradyan(u.vurgu, u.vurgu2, 8) }, FrameLayout.LayoutParams(MATCH_PARENT, px(11), Gravity.BOTTOM).apply { setMargins(px(9), 0, px(9), px(10)) })
            if (sec) on.addView(yazi("✓", 10f, t.vurguYazi, true).apply { gravity = Gravity.CENTER; background = gradyan(t.vurgu, t.vurgu2, 10) },
                FrameLayout.LayoutParams(px(18), px(18), Gravity.TOP or Gravity.START).apply { setMargins(px(4), px(4), 0, 0) })
            k.addView(on, LinearLayout.LayoutParams(MATCH_PARENT, px(84)))
            k.addView(yazi(u.ad, 11f, if (sec) t.yazi else t.soluk, sec).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, 0) })
            tk.addView(k, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(3); marginEnd = px(3) })
        }
        ekle(tk, 0)
        bolum("Değişim")
        val g1 = kart()
        satir(g1, "🔄", "Otomatik değiştir", anahtar(st.aktif) { st.aktif = it; Degistirici.zamanla(this); SaatServisi.guncelle(this) })
        satir(g1, "⏱️", "Sıklık", deger(SIKLIK_AD[SIKLIK.indexOf(st.aralikDk).let { if (it < 0) 2 else it }])) {
            secDialog("Değişim sıklığı", SIKLIK_AD, SIKLIK.indexOf(st.aralikDk)) { st.aralikDk = SIKLIK[it]; Degistirici.zamanla(this); yenile() } }
        satir(g1, "📱", "Nereye uygulansın", deger(HEDEF_AD[st.hedef.coerceIn(0, 2)]), true) {
            secDialog("Nereye uygulansın", HEDEF_AD, st.hedef) { st.hedef = it; yenile() } }
        ekle(g1, 0)
        bolum("Kilit ekranı görünümü")
        val lk = LinearLayout(this); temaKutu = lk
        ekle(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(lk) }, 0)
        kilitTemalari()
        val g2 = kart()
        satir(g2, "🕰️", "Saat stili", deger(SAAT_AD[st.saatStili.coerceIn(0, 4)])) { secDialog("Saat stili", SAAT_AD, st.saatStili) { st.saatStili = it; yenile(); yeniden() } }
        val boyAd = listOf("Küçük", "Orta", "Büyük")
        satir(g2, "🔠", "Saat/takvim boyutu", deger(boyAd[st.saatBoyut.coerceIn(0, 2)])) { secDialog("Saat/takvim boyutu", boyAd, st.saatBoyut) { st.saatBoyut = it; yenile(); yeniden() } }
        satir(g2, "🔒", "Kilit ekranında uygulama saati", anahtar(st.kilitSaati) { st.kilitSaati = it; yeniden() })
        satir(g2, "📱", "Kilit ekranına resim bas (Xiaomi / HyperOS)", anahtar(Degistirici.kilitResimli(this)) { v ->
            // Kilide resim basmak ile kilitte parallax birbirinin yerine geçer: biri açılınca diğeri kapanır.
            getSharedPreferences("kilit", MODE_PRIVATE).edit().putBoolean("kilitResmi", v).apply { if (v) putBoolean("kilitParallax", false) }.apply()
            SaatServisi.guncelle(this); uygula(); kaydir.post { yenile() } })
        satir(g2, "🩺", "Kilit ekranı durumu", deger(kilitDurumu())) { kilitDurumDialog() }
        satir(g2, "🕘", "Xiaomi düzeni: saat telefonda, takvim yanında", anahtar(st.xiaomiDuzen) { st.xiaomiDuzen = it; yeniden(); uygula() })
        val telAd = listOf("Ortada büyük", "Sol üstte küçük", "Sol üstte dikey (saat, tarih, hava)")
        satir(g2, "📍", "Telefon saatinin yeri (kilit ekranı)", deger(telAd[st.telSaat.coerceIn(0, 2)])) {
            secDialog("Telefonunuzun kilit ekranı saati nerede?", telAd, st.telSaat.coerceIn(0, 2)) { st.telSaat = it; yeniden(); uygula(); yenile() } }
        satir(g2, "⏰", "Saat ve takvim donmasın (bildirimde servis)", anahtar(st.saatServisi) { st.saatServisi = it; SaatServisi.guncelle(this) })
        satir(g2, "🔋", "Pil kısıtlamasını kaldır (donmayı önler)", deger("")) { pilAyari() }
        satir(g2, "🚀", "Otomatik başlatmaya izin ver (Xiaomi)", deger("")) { otoBaslat() }
        satir(g2, "🖼️", "Atatürk fotoğrafları tam ekran", anahtar(st.fotoTamEkran) { st.fotoTamEkran = it; yeniden() })
        satir(g2, "✅", "Yalnızca doğrulanmış sözler", anahtar(st.yalnizDogrulanmis) { st.yalnizDogrulanmis = it; yeniden() })
        satir(g2, "📖", "Kaynak satırını göster", anahtar(st.kaynakGoster) { st.kaynakGoster = it; yeniden() }, true)
        ekle(g2, 12)
        ekle(yazi("Kilit ekranında telefonun kendi saati her zaman görünür. Uygulamanın saati onunla üst üste binmesin diye kilit ekranında kapalıdır; isterseniz açabilirsiniz. Sabit duvar kâğıdına saat çizilmez, çünkü resimdeki saat ilerlemez (tarih çizilir). Dakika dakika ilerleyen saat parallax canlı duvar kâğıdında ve ekran koruyucuda görünür.", 12f, t.soluk).apply { setPadding(px(4), 0, px(4), 0) }, 8)
        bolum("Parallax (hareketli derinlik)")
        val gp = kart()
        satir(gp, "✨", "Parallax duvar kâğıdını kur", deger("")) { parallaxKur() }
        satir(gp, "🔓", "Kilit ekranında da parallax", anahtar(KilitParallax.etkin(this)) { v ->
            if (v) { if (!st.parallaxAcik) st.parallaxAcik = true; KilitParallax.kur(this) } else KilitParallax.ayarla(this, false)
            kaydir.post { yenile() } })
        if (KilitParallax.acik(this)) satir(gp, "🩺", "Kilit parallax durumu", deger(KilitParallax.durum(this))) { KilitParallax.kur(this); kaydir.post { yenile() } }
        satir(gp, "🌀", "Parallax hareketi (eğince kayma)", anahtar(st.parallaxAcik) { st.parallaxAcik = it; sm?.unregisterListener(dinleyici); onizleme?.apply { translationX = 0f; translationY = 0f }; onizlemeUst?.apply { translationX = 0f; translationY = 0f }; yeniden() })
        satir(gp, "🧍", "3B derinlik (kişi önde, arka plan ayrı kayar)", anahtar(st.derinlik) { st.derinlik = it; yeniden() })
        satir(gp, "📐", "Hareket miktarı", deger(listOf("Az", "Orta", "Çok")[st.parallaxGuc.coerceIn(1, 3) - 1]), true) {
            secDialog("Hareket miktarı", listOf("Az", "Orta", "Çok"), st.parallaxGuc - 1) { st.parallaxGuc = it + 1; yenile() } }
        ekle(gp, 0)
        val canliMi = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        ekle(yazi((if (canliMi) "Durum: parallax duvar kâğıdı KURULU." else "Durum: parallax duvar kâğıdı kurulu DEĞİL. Hareket için yukarıdan kurun.") +
            " Hareket ana ekranda ve uygulamadaki önizlemede görünür. Eklediğiniz fotoğraflarda kişi otomatik ayrılır (internet gerekmez). " +
"Kilit ekranında hareket için \u201CKilit ekranında da parallax\u201D anahtarını açın: ekran açılınca hareketli kilit görünür, yukarı kaydırınca telefonun kendi kilidi açılır.", 12f, t.soluk).apply { setPadding(px(4), 0, px(4), 0) }, 8)
        bolum("Diğer")
        val g3 = kart()
        satir(g3, "🌙", "Ekran koruyucu (şarjdayken)", deger("")) { runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) } }
        satir(g3, "ℹ️", "Sürüm", deger("1.0").apply { text = "v1.0 (derleme ${runCatching { packageManager.getPackageInfo(packageName, 0).versionCode - 100 }.getOrDefault(0)})" }, true)
        ekle(g3, 0)
    }

    /** Kilit resminin en son ne zaman denetlendiği; başka uygulama aldıysa bunu söyler. */
    private fun kilitDurumu(): String {
        if (!Degistirici.kilitResimli(this)) return if (Degistirici.kilitParallax(this)) "Parallax" else "Telefon çiziyor"
        if (Degistirici.kilitBirakildi(this)) return "Başka uygulamada"
        val an = getSharedPreferences("kilit", MODE_PRIVATE).getLong("kilitKontrol", 0L)
        return if (an == 0L) "Henüz basılmadı" else "Güncel · " + java.text.SimpleDateFormat("HH:mm", Locale("tr")).format(java.util.Date(an))
    }
    private fun kilitDurumDialog() {
        val p = getSharedPreferences("kilit", MODE_PRIVATE)
        fun an(ad: String) = p.getLong(ad, 0L).let { if (it == 0L) "yok" else java.text.SimpleDateFormat("d MMMM HH:mm", Locale("tr")).format(java.util.Date(it)) }
        val pil = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        AlertDialog.Builder(this).setTitle("Kilit ekranı durumu").setMessage("Durum: ${kilitDurumu()}\nSon denetim: ${an("kilitKontrol")}\nSon basılan resim: ${an("kilitYazim")}\n" +
            "Saat servisi: ${if (SaatServisi.gerekli(this)) "açık" else "kapalı"}\nPil kısıtlaması: ${if (pil) "kaldırılmış" else "VAR (telefon güncellemeyi durdurabilir)"}\n\n" +
            "Ekran her açıldığında tarih, görsel ve söz denetlenir; değişen varsa kilit resmi yenilenir.")
            .setPositiveButton("Şimdi yenile") { _, _ -> uygula() }.setNegativeButton("Kapat", null)
            .apply { if (!pil) setNeutralButton("Pil ayarı") { _, _ -> pilAyari() } }.show()
    }

    private fun kilitTemalari() {
        val tk = temaKutu ?: return
        tk.removeAllViews()
        val g = st.gorseller().getOrNull(st.gIndex); val s = st.sozler().getOrNull(st.sIndex)
        Cizici.TEMA_ADLARI.forEachIndexed { i, ad ->
            val sec = i == st.tema
            val k = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(px(5), px(5), px(5), px(5))
                background = sekil(t.kart, 16, t.cerceve).apply { if (sec) setStroke(px(2), t.vurgu) }
                setOnClickListener { st.tema = i; st.saatStili = Cizici.TEMA_SAAT[i]; yenile(); yeniden() } }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            yuvarlat(iv, 12)
            k.addView(iv, LinearLayout.LayoutParams(px(104), px(225)))
            k.addView(yazi(ad, 11.5f, if (sec) t.yazi else t.soluk, sec).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(2)) }, LinearLayout.LayoutParams(px(104), WRAP_CONTENT))
            tk.addView(k, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(10); bottomMargin = px(12) })
            arka.execute { val b = Cizici.ciz(this, 312, 676, g, s, st, temaOver = i, saatOver = Cizici.TEMA_SAAT[i]); runOnUiThread { iv.setImageBitmap(b) } }
        }
    }

    /** Ayar değişince duvar kâğıdı daha önce uygulandıysa hemen yeniden uygulanır (parallax kendi kendini yeniler). */
    private fun yeniden() {
        arka.execute { if (st.uygulandi) runCatching { Degistirici.uygula(this, false) } }
        if (sayfa == 0) onizle()
    }
    /** Seçim değişince şu anki görsel seçili değilse ilk seçili görsele geçilir. */
    private fun ilkSecili(x: List<Gorsel>) { if (x.getOrNull(st.gIndex)?.acik != true) x.indexOfFirst { it.acik }.let { if (it >= 0) st.gIndex = it } }

    /** Görsele özel saat/söz konumu ve saat stili; "Otomatik" görselin boş alanını kendisi bulur. */
    /** Elle düzenleme: saati/takvimi ve sözü parmakla sürükle, iki parmakla büyüt/küçült; eklenen fotoğrafta görünecek alanı kaydırıp yakınlaştır. */
    private fun duzenleyici(g: Gorsel) {
        val benim = g.uri != null && !g.uri.startsWith("asset:")
        val (ew, eh) = ekranBoyu(this); val bw = 540; val bh = (540f * eh / ew).toInt()
        val d = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val kok = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val alan = FrameLayout(this)
        val arkaIv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        val fotoIv = ImageView(this).apply { scaleType = ImageView.ScaleType.MATRIX; visibility = View.GONE }
        val adlar = listOf("saat", "soz")
        val ivler = adlar.associateWith { ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; visibility = View.GONE } }
        alan.addView(arkaIv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); alan.addView(fotoIv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        adlar.forEach { alan.addView(ivler[it], FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        val dm = resources.displayMetrics
        val ri = ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(WindowInsetsCompat.Type.systemBars())
        val vh0 = (dm.heightPixels - px(150) - (ri?.top ?: 0) - (ri?.bottom ?: 0)).coerceAtLeast(px(300)); val vw = (vh0 * bw / bh.toFloat()).toInt().coerceAtMost(dm.widthPixels); val vh = (vw * bh / bw.toFloat()).toInt()
        kok.addView(alan, FrameLayout.LayoutParams(vw, vh, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = px(40) })
        val ipucu = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER }
        kok.addView(ipucu, FrameLayout.LayoutParams(MATCH_PARENT, px(34), Gravity.TOP).apply { topMargin = px(4) })
        val alt = LinearLayout(this).apply { setPadding(px(10), px(8), px(10), px(16)) }
        kok.addView(alt, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        ViewCompat.setOnApplyWindowInsetsListener(kok) { _, ins -> // alttan tuşlu telefonlarda Kaydet/Vazgeç tuşların altında kalmasın
            val s = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            alt.setPadding(px(10), px(8), px(10), px(16) + s.bottom)
            (ipucu.layoutParams as FrameLayout.LayoutParams).topMargin = px(4) + s.top; (alan.layoutParams as FrameLayout.LayoutParams).topMargin = px(40) + s.top
            kok.requestLayout(); ins }
        val oran = vw / bw.toFloat()
        var mod = 0; var secili = "saat"
        val merkez = HashMap<String, FloatArray>()
        val konum = HashMap<String, FloatArray>()
        val kayitli = mapOf("saat" to st.serbest(g.id), "soz" to st.serbestSoz(g.id))
        val kr = st.kirp(g.id)?.copyOf() ?: floatArrayOf(1f, .5f, .5f)
        var kaynak: Bitmap? = null
        // Seçili öğe kesik çizgili çerçeveyle gösterilir; dokunulan nokta hangi öğenin (takvim/saat ya da söz) içindeyse o seçilir.
        val kutu = HashMap<String, RectF>()
        val cizgi = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = px(2).toFloat(); color = Color.WHITE
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(px(7).toFloat(), px(5).toFloat()), 0f); setShadowLayer(px(2).toFloat(), 0f, 0f, Color.BLACK) }
        val secRect = RectF()
        val cerceveV = object : View(this) { override fun onDraw(cv: Canvas) { if (mod == 0 && !secRect.isEmpty) cv.drawRoundRect(secRect, px(6).toFloat(), px(6).toFloat(), cizgi) } }
        cerceveV.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        alan.addView(cerceveV, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        fun ekranKutu(a: String): RectF? { val k = kutu[a] ?: return null; val m = merkez[a] ?: return null; val p = konum[a] ?: return null
            val cx = p[0] * bw; val cy = p[1] * bh; val s = p[2]
            return RectF((cx + (k.left - m[0]) * s) * oran, (cy + (k.top - m[1]) * s) * oran, (cx + (k.right - m[0]) * s) * oran, (cy + (k.bottom - m[1]) * s) * oran) }
        fun cerceveGuncelle() { secRect.set(ekranKutu(secili)?.apply { inset(-px(5).toFloat(), -px(5).toFloat()) } ?: RectF()); cerceveV.invalidate() }
        fun goster(ad: String) { val iv = ivler[ad] ?: return; val m = merkez[ad] ?: return; val p = konum[ad] ?: return
            iv.pivotX = m[0] * oran; iv.pivotY = m[1] * oran
            iv.translationX = (p[0] * bw - m[0]) * oran; iv.translationY = (p[1] * bh - m[1]) * oran; iv.scaleX = p[2]; iv.scaleY = p[2]; if (ad == secili) cerceveGuncelle() }
        fun fotoGoster() { val b = kaynak ?: return
            val taban = max(vw / b.width.toFloat(), vh / b.height.toFloat()) * kr[0]; val dw = b.width * taban; val dh = b.height * taban
            val ox = (vw / 2f - kr[1] * dw).coerceIn(vw - dw, 0f); val oy = (vh / 2f - kr[2] * dh).coerceIn(vh - dh, 0f)
            kr[1] = (vw / 2f - ox) / dw; kr[2] = (vh / 2f - oy) / dh
            fotoIv.imageMatrix = android.graphics.Matrix().apply { setScale(taban, taban); postTranslate(ox, oy) }; fotoIv.invalidate() }
        fun modAyarla(m: Int) { mod = m
            fotoIv.visibility = if (m == 1) View.VISIBLE else View.GONE
            adlar.forEach { a -> ivler[a]?.alpha = if (m == 0) 1f else .45f }
            ipucu.text = if (m == 1) "Fotoğrafı parmakla kaydır, iki parmakla yakınlaştır" else if (merkez.isEmpty()) "Bu görünümde taşınacak öğe yok"
                else "Takvime/saate ya da söze dokunun (çerçevelenir) ve sürükleyin · iki parmakla boyutlandırın"
            cerceveV.invalidate() }
        arka.execute {
            val ss = st.sozler().getOrNull(st.sIndex)
            fun dene(saatli: Boolean): Triple<Bitmap?, Map<String, Bitmap>, Map<String, FloatArray>> {
                val bl = adlar.associateWith { Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888) }
                val mm = HashMap<String, FloatArray>()
                Cizici.ogeKatmani.set(bl.mapValues { Canvas(it.value) }); Cizici.ogeMerkezi.set(mm)
                val b = runCatching { if (Degistirici.xiaomiCizim(this) && st.xiaomiDuzen) Cizici.xiaomiKilit(this, bw, bh, g, ss, st, true)
                    else Cizici.ciz(this, bw, bh, g, ss, st, saatCiz = saatli, ibre = true, kilit = true) }.getOrNull()
                Cizici.ogeKatmani.set(null); Cizici.ogeMerkezi.set(null)
                return Triple(b, bl, mm)
            }
            fun doluKutu(b: Bitmap): RectF? { val w = b.width; val h = b.height; val pp = IntArray(w * h); b.getPixels(pp, 0, w, 0, 0, w, h)
                var l = w; var t = h; var rr = -1; var bb = -1
                for (y in 0 until h step 2) { val o = y * w; for (x in 0 until w step 2) if ((pp[o + x] ushr 24) > 24) { if (x < l) l = x; if (x > rr) rr = x; if (y < t) t = y; if (y > bb) bb = y } }
                return if (rr < 0) null else RectF(l.toFloat(), t.toFloat(), (rr + 2).toFloat(), (bb + 2).toFloat()) }
            var r = dene(st.kilitSaati); if ("saat" !in r.third) r = dene(true)
            val kutular = r.second.mapValues { (_, b) -> doluKutu(b) }
            if (benim) kaynak = Cizici.yukle(this, g.uri!!, bw, bh)
            runOnUiThread {
                arkaIv.setImageBitmap(r.first)
                kutular.forEach { (a, k) -> if (k != null) kutu[a] = k }
                if ("soz" in r.third && "saat" !in r.third) secili = "soz"
                r.third.forEach { (a, m) -> merkez[a] = m; konum[a] = kayitli[a]?.copyOf() ?: floatArrayOf(m[0] / bw, m[1] / bh, 1f)
                    ivler[a]?.apply { setImageBitmap(r.second[a]); visibility = View.VISIBLE }; goster(a) }
                kaynak?.let { fotoIv.setImageBitmap(it) }
                fotoGoster(); modAyarla(mod)
            }
        }
        val olcekDet = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(det: android.view.ScaleGestureDetector): Boolean {
                if (mod == 0) konum[secili]?.let { p -> p[2] = (p[2] * det.scaleFactor).coerceIn(.35f, 2.5f); goster(secili) }
                else { kr[0] = (kr[0] * det.scaleFactor).coerceIn(1f, 5f); fotoGoster() }
                return true } })
        var sonX = 0f; var sonY = 0f; var tek = false
        alan.setOnTouchListener { _, e ->
            olcekDet.onTouchEvent(e)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { sonX = e.x; sonY = e.y; tek = true
                    // Parmağa en yakın öğe seçilir (takvim/saat ya da söz)
                    if (mod == 0) {
                        val icinde = konum.keys.mapNotNull { a -> ekranKutu(a)?.let { k -> if (RectF(k).apply { inset(-px(14).toFloat(), -px(14).toFloat()) }.contains(e.x, e.y)) a to k.width() * k.height() else null } }.minByOrNull { it.second }?.first
                        secili = icinde ?: konum.minByOrNull { (_, p) -> val dx = p[0] * vw - e.x; val dy = p[1] * vh - e.y; dx * dx + dy * dy }?.key ?: secili
                        cerceveGuncelle() } }
                android.view.MotionEvent.ACTION_POINTER_DOWN -> tek = false
                android.view.MotionEvent.ACTION_MOVE -> if (tek && e.pointerCount == 1 && !olcekDet.isInProgress) {
                    val dx = e.x - sonX; val dy = e.y - sonY; sonX = e.x; sonY = e.y
                    if (mod == 0) konum[secili]?.let { p -> p[0] = (p[0] + dx / vw).coerceIn(.05f, .95f); p[1] = (p[1] + dy / vh).coerceIn(.04f, .96f); goster(secili) }
                    else kaynak?.let { b -> val taban = max(vw / b.width.toFloat(), vh / b.height.toFloat()) * kr[0]; kr[1] -= dx / (b.width * taban); kr[2] -= dy / (b.height * taban); fotoGoster() }
                }
            }
            true }
        fun dug(yaz: String, f: () -> Unit) = TextView(this).apply { text = yaz; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            setPadding(px(4), px(12), px(4), px(12)); background = sekil(0x33FFFFFF, 30); setOnClickListener { f() } }
        val dl = mutableListOf(dug("Saat ve söz") { modAyarla(0) })
        if (benim) dl += dug("Fotoğraf") { modAyarla(1) }
        dl += dug("Sıfırla") { if (mod == 0) { merkez.forEach { (a, m) -> konum[a] = floatArrayOf(m[0] / bw, m[1] / bh, 1f); goster(a) } } else { kr[0] = 1f; kr[1] = .5f; kr[2] = .5f; fotoGoster() } }
        dl += dug("Tümüne") {
            // Saat/takvim ve sözün bu yeri seçilen görsel grubuna uygulanır (yalnız Atatürk fotoğrafları, yalnız sahneler, ...).
            kapsamSec("Bu konum hangi görsellere uygulansın?") { l ->
                l.forEach { x -> konum["saat"]?.let { st.kaydetSerbest(x.id, it) }; konum["soz"]?.let { st.kaydetSerbestSoz(x.id, it) } }
                d.dismiss(); yeniden(); Toast.makeText(this, "${l.size} görsele uygulandı", Toast.LENGTH_SHORT).show() } }
        dl += dug("Vazgeç") { d.dismiss() }
        dl += dug("Kaydet") {
            fun ayni(a: String): Boolean { val m = merkez[a] ?: return true; val p = konum[a] ?: return true
                return abs(p[0] - m[0] / bw) < .003f && abs(p[1] - m[1] / bh) < .003f && abs(p[2] - 1f) < .01f }
            if (merkez.containsKey("saat")) st.kaydetSerbest(g.id, if (ayni("saat")) null else konum["saat"])
            if (merkez.containsKey("soz")) st.kaydetSerbestSoz(g.id, if (ayni("soz")) null else konum["soz"])
            if (benim && kaynak != null) st.kaydetKirp(g.id, if (kr[0] <= 1.001f && abs(kr[1] - .5f) < .003f && abs(kr[2] - .5f) < .003f) null else kr)
            d.dismiss(); yeniden(); Toast.makeText(this, "Kaydedildi", Toast.LENGTH_SHORT).show() }
        dl.forEachIndexed { i, b -> alt.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(6) }) }
        d.setContentView(kok)
        d.window?.let { wn -> wn.setLayout(MATCH_PARENT, MATCH_PARENT); wn.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
            if (Build.VERSION.SDK_INT >= 28) wn.attributes = wn.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES } }
        d.show(); modAyarla(0)
    }

    private fun yerlesimDialog(g: Gorsel) {
        val y = st.yerlesim(g.id)
        val ops = arrayOf("✋ Elle düzenle (sürükle, büyüt/küçült)", "Saat konumu: ${Cizici.KONUM_AD[y[0].coerceIn(0, 3)]}", "Söz konumu: ${Cizici.KONUM_AD[y[1].coerceIn(0, 3)]}",
            "Saat stili: ${if (y[2] < 0) "Genel ayar" else SAAT_AD[y[2].coerceIn(0, 4)]}", "Otomatiğe döndür", "📋 Bu ayarları başka görsellere uygula")
        AlertDialog.Builder(this).setTitle(g.ad).setItems(ops) { _, w ->
            when (w - 1) {
                -1 -> duzenleyici(g)
                0 -> secDialog("Saat konumu", Cizici.KONUM_AD, y[0]) { y[0] = it; st.kaydetYerlesim(g.id, y); yeniden(); yerlesimDialog(g) }
                1 -> secDialog("Söz konumu", Cizici.KONUM_AD, y[1]) { y[1] = it; st.kaydetYerlesim(g.id, y); yeniden(); yerlesimDialog(g) }
                2 -> secDialog("Saat stili", listOf("Genel ayar") + SAAT_AD, y[2] + 1) { y[2] = it - 1; st.kaydetYerlesim(g.id, y); yeniden(); yerlesimDialog(g) }
                3 -> { st.kaydetYerlesim(g.id, intArrayOf(0, 0, -1)); st.kaydetSerbest(g.id, null); st.kaydetSerbestSoz(g.id, null); st.kaydetKirp(g.id, null); yeniden(); yerlesimDialog(g) }
                else -> kapsamSec("Saat stili, saat/söz konumu ve elle yer hangi görsellere uygulansın?") { l ->
                    val sb = st.serbest(g.id); val ss = st.serbestSoz(g.id)
                    l.forEach { x -> st.kaydetYerlesim(x.id, y.copyOf()); st.kaydetSerbest(x.id, sb); st.kaydetSerbestSoz(x.id, ss) }
                    yeniden(); Toast.makeText(this, "${l.size} görsele uygulandı", Toast.LENGTH_SHORT).show() }
            } }
            .setPositiveButton("Önizle") { _, _ -> st.gIndex = st.gorseller().indexOfFirst { it.id == g.id }; sayfa = 0; kur() }
            .setNegativeButton("Kapat", null).show()
    }

    /** Test: üç widget'ın gerçek RemoteViews görünümünü ana ekrandaki boyutlarına yakın gösterir. */
    // applicationContext ile şişirilir: Activity bağlamı ImageView'i AppCompatImageView'e çevirir, RemoteViews onu kabul etmez (ana ekranda bu sorun yok).
    private fun widgetTest() {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF5A6B7D.toInt()); setPadding(px(16), px(60), px(16), px(16)) }
        setContentView(ScrollView(this).apply { addView(kok) })
        arka.execute {
            val l = listOf(SozWidget.gorunum(this) to 120, SaatWidget.gorunum(this) to 150, FotoWidget.gorunum(this, 720, 400) to 200)
            runOnUiThread { l.forEach { (rv, yd) -> runCatching { kok.addView(rv.apply(applicationContext, kok), LinearLayout.LayoutParams(MATCH_PARENT, px(yd)).apply { bottomMargin = px(16) }) }
                .onFailure { kok.addView(TextView(this).apply { text = "HATA: $it"; setTextColor(Color.RED) }) } } }
        }
    }

    /** Bir ayarın hangi görsel grubuna uygulanacağını sorar. */
    private fun kapsamSec(baslik: String, f: (List<Gorsel>) -> Unit) {
        val hepsi = st.gorseller()
        val gruplar = listOf(
            "🇹🇷 Yalnız Atatürk fotoğrafları" to hepsi.filter { it.uri?.startsWith("asset:ataturk/") == true },
            "🕰️ Yalnız saatli/takvimli sahneler" to hepsi.filter { Sahneler.bul(this, it.uri) != null },
            "📷 Yalnız benim eklediklerim" to hepsi.filter { benimMi(it) },
            "🖼️ Tüm görseller" to hepsi).filter { it.second.isNotEmpty() }
        AlertDialog.Builder(this).setTitle(baslik).setItems(gruplar.map { "${it.first} (${it.second.size})" }.toTypedArray()) { _, w -> f(gruplar[w].second) }
            .setNegativeButton("Vazgeç", null).show()
    }

    /** Parallax'ın ana ekranda ve kilit ekranında kurulu olup olmadığı; dokununca eksik olan kurulur. */
    private fun parallaxKarti() {
        val canli = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        val k = kart()
        satir(k, "🏠", "Ana ekranda parallax", deger(if (canli) "Açık" else "Kur")) { if (canli) Toast.makeText(this, "Ana ekranda parallax açık", Toast.LENGTH_SHORT).show() else parallaxKur() }
        satir(k, "🔒", "Kilit ekranında parallax", deger(KilitParallax.durum(this)), true) { if (!st.parallaxAcik) st.parallaxAcik = true; KilitParallax.kur(this); kaydir.post { yenile() } }
        ekle(k, 12)
    }
    private fun parallaxKur() {
        val canli = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        if (canli) { Toast.makeText(this, "Parallax zaten açık", Toast.LENGTH_SHORT).show(); return }
        val pr = getSharedPreferences("kilit", MODE_PRIVATE)
        val ac = { val i = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, ParallaxDuvar::class.java))
            runCatching { startActivity(i) }.onFailure { runCatching { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } } }
        // Bilgi penceresi yalnızca ilk seferde; sonra doğrudan kurulum ekranı açılır.
        if (pr.getBoolean("parallaxBilgi", false)) { ac(); return }
        pr.edit().putBoolean("parallaxBilgi", true).apply()
        AlertDialog.Builder(this).setTitle("Parallax canlı duvar kâğıdı")
            .setMessage("Telefonu eğdikçe arka plan hafifçe kayar; saat, tarih ve söz önde kalır.\n\nPil: hareket sensörü yalnızca ekran açıkken çalışır, ekran kapanınca durur. Yine de normal duvar kâğıdına göre biraz daha fazla pil kullanır.\n\nAçılan ekranda “Duvar kâğıdı olarak ayarla” deyin. Bazı telefonlar canlı duvar kâğıdını yalnızca ana ekrana uygulayabilir; kilit ekranı o durumda saatlik resimle devam eder.")
            .setNegativeButton("Vazgeç", null)
            .setPositiveButton("Devam") { _, _ ->
                val i = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, ParallaxDuvar::class.java))
                runCatching { startActivity(i) }.onFailure { runCatching { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } }
            }.show()
    }

    private fun secDialog(baslik: String, ops: List<String>, secili: Int, f: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(baslik).setSingleChoiceItems(ops.toTypedArray(), secili) { d, w -> d.dismiss(); f(w) }.show()
    }

    /** Test ve önizleme için: bir kilit ekranı temasını tam ekran gösterir. */
    private fun tamEkran(tema: Int) {
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.BLACK); setOnClickListener { finish() } }
        setContentView(iv)
        WindowCompat.getInsetsController(window, window.decorView).apply { hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        val dm = resources.displayMetrics
        val gl = st.gorseller(); val sl = st.sozler()
        val gi = intent.getIntExtra("gorsel", st.gIndex).let { if (it in gl.indices) it else 0 }
        val si = intent.getIntExtra("soz", st.sIndex).let { if (it in sl.indices) it else 0 }
        val tm = tema.coerceIn(0, Cizici.TEMA_ADLARI.size - 1)
        // Önizlemeye dokunulunca açılan tam ekran, önizleme ve kilit ekranıyla aynı çizimi kullanır.
        val onz = intent.getBooleanExtra("onizleme", false)
        arka.execute { val b = if (onz && Degistirici.xiaomiCizim(this) && st.xiaomiDuzen) { val (ew, eh) = ekranBoyu(this); Cizici.xiaomiKilit(this, ew, eh, gl.getOrNull(gi), sl.getOrNull(si), st, true) }
            else if (onz) Cizici.ciz(this, dm.widthPixels, dm.heightPixels, gl.getOrNull(gi), sl.getOrNull(si), st)
            else Cizici.ciz(this, dm.widthPixels, dm.heightPixels, gl.getOrNull(gi), sl.getOrNull(si), st, temaOver = tm, saatOver = intent.getIntExtra("saat", -1))
            runOnUiThread { iv.setImageBitmap(b) } }
    }

    // ---------- Tasarım yardımcıları ----------
    private fun px(v: Int) = (v * dp).toInt()
    private fun sekil(renk: Int, rDp: Int, cerceve: Int = 0) = GradientDrawable().apply { setColor(renk); cornerRadius = px(rDp).toFloat(); if (cerceve != 0) setStroke(maxOf(1, px(1)), cerceve) }
    private fun gradyan(a: Int, b: Int, rDp: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply { cornerRadius = px(rDp).toFloat() }
    private fun parilt(v: View) { if (Build.VERSION.SDK_INT >= 28) { v.outlineSpotShadowColor = t.vurgu; v.outlineAmbientShadowColor = t.vurgu }; v.elevation = px(10).toFloat() }
    private fun yuvarlat(v: View, rDp: Int) { val r = px(rDp).toFloat()
        v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(w: View, o: Outline) { o.setRoundRect(0, 0, w.width, w.height, r) } }
        v.clipToOutline = true }
    private fun yazi(s: CharSequence, sp: Float, renk: Int = t.yazi, kalin: Boolean = false) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(renk)
        typeface = Typeface.create(if (t.serif) Typeface.SERIF else Typeface.SANS_SERIF, if (kalin) Typeface.BOLD else Typeface.NORMAL) }
    private fun ekle(v: View, ustDp: Int = 0, h: Int = WRAP_CONTENT) = sayfaKutu.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, h).apply { topMargin = px(ustDp) })
    private fun baslik(s: String) = ekle(yazi(s, 30f, t.yazi, true), 6)
    private fun altBaslik(s: String) = ekle(yazi(s, 13f, t.soluk), 4)
    private fun bolum(s: String) = ekle(yazi(s, 16f, t.yazi, true).apply { setPadding(px(2), 0, 0, px(8)) }, 22)
    private fun kart() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = sekil(t.kart, t.yaricap, t.cerceve) }
    private fun yatay(vararg v: View) { val r = LinearLayout(this); v.forEachIndexed { i, x -> r.addView(x, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(10) }) }; ekle(r, 12) }
    private fun hap(s: String, ana: Boolean, f: () -> Unit) = yazi(s, 14.5f, if (ana) t.vurguYazi else t.yazi, true).apply {
        gravity = Gravity.CENTER; setPadding(px(10), px(14), px(10), px(14))
        background = if (ana) gradyan(t.vurgu, t.vurgu2, 40) else sekil(t.kart, 40, t.cerceve)
        if (ana && t.parilti) parilt(this)
        setOnClickListener { f() } }
    private fun deger(s: String) = yazi(if (s.isEmpty()) "›" else "$s  ›", 13.5f, t.soluk)
    private fun anahtar(ilk: Boolean, f: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        isChecked = ilk
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(t.vurgu, (t.soluk and 0x00FFFFFF) or 0x55000000))
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        trackDecorationTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        setOnCheckedChangeListener { _, c -> f(c) } }
    private fun satir(grup: LinearLayout, ikon: String, ad: String, sag: View?, son: Boolean = false, tik: (() -> Unit)? = null) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(14), px(12), px(14), px(12)); minimumHeight = px(54)
            if (tik != null) setOnClickListener { tik() } }
        r.addView(yazi(ikon, 16f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(px(30), WRAP_CONTENT))
        r.addView(yazi(ad, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(10) })
        if (sag != null) r.addView(sag)
        grup.addView(r)
        if (!son) grup.addView(View(this).apply { setBackgroundColor(t.cerceve) }, LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, px(1) / 2)).apply { marginStart = px(54) })
    }
}

// ---------- Ana ekran widget'ları ----------
/** Üç widget: günün sözü, canlı saat + takvim yaprağı, fotoğraf + söz. Duvar kâğıdı değişince (ve en geç 30 dakikada bir) yenilenir. */
object Widgetlar {
    fun guncelle(ctx: Context) {
        val m = android.appwidget.AppWidgetManager.getInstance(ctx)
        fun ids(k: Class<*>) = runCatching { m.getAppWidgetIds(ComponentName(ctx, k)) }.getOrDefault(IntArray(0))
        ids(SozWidget::class.java).forEach { runCatching { SozWidget.ciz(ctx, m, it) } }
        ids(SaatWidget::class.java).forEach { runCatching { SaatWidget.ciz(ctx, m, it) } }
        ids(FotoWidget::class.java).forEach { runCatching { FotoWidget.ciz(ctx, m, it) } }
    }
    fun ac(ctx: Context): android.app.PendingIntent = android.app.PendingIntent.getActivity(ctx, 11, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
    /** Duvar kâğıdındaki görsel ve söz (widget aynı sözü gösterir). */
    fun simdiki(ctx: Context): Pair<Gorsel?, Soz?> { val st = Store(ctx); val gl = st.gorseller(); val sl = st.sozler(); return gl.getOrNull(st.gIndex) to sl.getOrNull(st.sIndex) }
}

class SozWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(c: Context, m: android.appwidget.AppWidgetManager, ids: IntArray) { ids.forEach { runCatching { ciz(c, m, it) } } }
    companion object {
        fun ciz(c: Context, m: android.appwidget.AppWidgetManager, id: Int) = m.updateAppWidget(id, gorunum(c))
        fun gorunum(c: Context): android.widget.RemoteViews {
            val s = Widgetlar.simdiki(c).second
            val v = android.widget.RemoteViews(c.packageName, R.layout.widget_soz)
            v.setTextViewText(R.id.soz, s?.let { "“${it.metin}”" } ?: "Söz seçilmedi")
            v.setTextViewText(R.id.kisi, s?.let { "— ${it.kisi}" } ?: "")
            v.setOnClickPendingIntent(R.id.kok, Widgetlar.ac(c))
            return v
        }
    }
}

class SaatWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(c: Context, m: android.appwidget.AppWidgetManager, ids: IntArray) { ids.forEach { runCatching { ciz(c, m, it) } } }
    companion object {
        fun ciz(c: Context, m: android.appwidget.AppWidgetManager, id: Int) = m.updateAppWidget(id, gorunum(c))
        fun gorunum(c: Context): android.widget.RemoteViews {
            // Saat ve tarih TextClock ile kendiliğinden ilerler; burada yalnız söz satırı ve dokunma ayarlanır.
            val s = Widgetlar.simdiki(c).second
            val v = android.widget.RemoteViews(c.packageName, R.layout.widget_saat)
            v.setTextViewText(R.id.soz, s?.let { "“${it.metin}” — ${it.kisi}" } ?: "")
            v.setOnClickPendingIntent(R.id.kok, Widgetlar.ac(c))
            return v
        }
    }
}

class FotoWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(c: Context, m: android.appwidget.AppWidgetManager, ids: IntArray) { ids.forEach { ciz(c, m, it) } }
    override fun onAppWidgetOptionsChanged(c: Context, m: android.appwidget.AppWidgetManager, id: Int, o: Bundle?) { ciz(c, m, id) }
    companion object {
        private val is_ = Executors.newSingleThreadExecutor()
        fun ciz(c: Context, m: android.appwidget.AppWidgetManager, id: Int) {
            val o = runCatching { m.getAppWidgetOptions(id) }.getOrNull()
            val wd = (o?.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) ?: 0).takeIf { it > 0 } ?: 320
            val hd = (o?.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0).takeIf { it > 0 } ?: 180
            // Widget resmi bağlayıcı (binder) sınırına sığsın diye 720 px genişlik ve RGB_565 (yaklaşık 0,9 MB'a kadar).
            val w = 720; val h = (w * hd / wd.toFloat()).toInt().coerceIn(240, 620)
            val app = c.applicationContext
            is_.execute { runCatching { m.updateAppWidget(id, gorunum(app, w, h)) } }
        }
        fun gorunum(c: Context, w: Int, h: Int): android.widget.RemoteViews {
            val (g, s) = Widgetlar.simdiki(c)
            val v = android.widget.RemoteViews(c.packageName, R.layout.widget_foto)
            v.setImageViewBitmap(R.id.foto, resim(c, g, s, w, h))
            v.setOnClickPendingIntent(R.id.kok, Widgetlar.ac(c))
            return v
        }
        /** Fotoğraf yüz ortalanarak kırpılır, alta koyu geçiş ve söz yazılır (köşeleri yerleşim yuvarlar). */
        fun resim(c: Context, g: Gorsel?, s: Soz?, w: Int, h: Int): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565); val cv = Canvas(b)
            cv.drawColor(0xFF1D2B52.toInt())
            val k = g?.uri?.let { Cizici.yukle(c, it, w, h) }
            if (k != null) {
                val olcek = max(w / k.width.toFloat(), h / k.height.toFloat())
                val dw = k.width * olcek; val dh = k.height * olcek
                val f = g?.uri?.let { Cizici.hazirYuz(c, it) } ?: RectF(.3f, .1f, .7f, .45f)
                val ox = (w / 2f - f.centerX() * dw).coerceIn(w - dw, 0f)
                val oy = (h * .38f - f.centerY() * dh).coerceIn(h - dh, 0f)
                cv.drawBitmap(k, null, RectF(ox, oy, ox + dw, oy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, h * .35f, 0f, h.toFloat(), 0, 0xDD000000.toInt(), Shader.TileMode.CLAMP) })
            if (s != null) {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = w * .042f; typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL); setShadowLayer(6f, 0f, 2f, 0xAA000000.toInt()) }
                val genis = (w * .88f).toInt()
                val sl = StaticLayout.Builder.obtain("“${s.metin}”", 0, s.metin.length + 2, tp, genis).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                val kp = TextPaint(tp).apply { textSize = w * .028f; color = 0xDDFFFFFF.toInt() }
                val kisi = StaticLayout.Builder.obtain("— ${s.kisi}", 0, s.kisi.length + 2, kp, genis).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(1).build()
                val alt = h - h * .07f - kisi.height
                cv.save(); cv.translate((w - genis) / 2f, alt - sl.height - w * .012f); sl.draw(cv); cv.restore()
                cv.save(); cv.translate((w - genis) / 2f, alt); kisi.draw(cv); cv.restore()
            }
            return b
        }
    }
}
