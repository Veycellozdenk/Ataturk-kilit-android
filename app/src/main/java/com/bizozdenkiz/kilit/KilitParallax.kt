package com.bizozdenkiz.kilit

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/** Kilit ekranında parallax. Xiaomi/HyperOS kilit ekranı başka uygulamaların canlı duvar kâğıdını göstermediği için, ekran kapanınca
 *  kilidin üstüne kendi hareketli ekranımız açılır. Telefonun güvenli kilidine dokunulmaz: yukarı kaydırınca telefonun kendi kilidi istenir. */
object KilitParallax {
    private const val ETIKET = "KilitParallax"
    const val ALINDI = "com.bizozdenkiz.kilit.KILIT_PARALLAX_ALINDI"
    private val PAKETLER = listOf("com.bizozdenkiz.kilit", "com.bizozdenkiz.dinikilit")
    private fun p(ctx: Context) = ctx.getSharedPreferences("kilit", Context.MODE_PRIVATE)

    fun acik(ctx: Context) = p(ctx).getBoolean("kilitOrtu", false)
    /** Kilit ekranını en son diğer uygulamamız aldıysa bu uygulama bekler ("en son ne eklediysem o kalsın"). */
    fun devirde(ctx: Context) = p(ctx).getBoolean("kilitOrtuDevir", false)
    fun etkin(ctx: Context) = acik(ctx) && !devirde(ctx)

    fun ustteCizebilir(ctx: Context) = Settings.canDrawOverlays(ctx)
    /** Xiaomi'nin ek izinleri: 10020 kilit ekranında göster, 10021 arka planda pencere aç. Okunamıyorsa null. */
    fun xiaomiIzin(ctx: Context): Boolean? {
        val a = op(ctx, 10020); val b = op(ctx, 10021)
        return if (a == false || b == false) false else if (a == null || b == null) null else true
    }
    /** Xiaomi'ye özel izin (10008 otomatik başlatma): verildi / verilmedi / okunamadı. */
    private fun op(ctx: Context, no: Int): Boolean? = if (!Degistirici.xiaomi) true else runCatching {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        m.invoke(ctx.getSystemService(Context.APP_OPS_SERVICE), no, Process.myUid(), ctx.packageName) as Int == AppOpsManager.MODE_ALLOWED
    }.getOrNull()
    /** Son denemede telefon ekranı açtırmadıysa: "arka" (hiç açılmadı) ya da "kilit" (açıldı ama kilidin üstünde görünmedi). */
    private fun engel(ctx: Context) = p(ctx).getString("kilitEngel", null)
    fun durum(ctx: Context): String = when {
        !acik(ctx) -> "Kapalı"
        devirde(ctx) -> "Diğer uygulamada"
        !ustteCizebilir(ctx) || xiaomiIzin(ctx) == false -> "İzin eksik"
        engel(ctx) != null -> "Telefon engelliyor"
        p(ctx).getLong("kilitSonAcilis", 0L) == 0L -> "Denenmedi"
        else -> "Çalışıyor"
    }
    /** Bu kayıtların değişmesi resmi yeniden çizdirmez. */
    val KAYIT = setOf("kilitEngel", "kilitSonAcilis", "kilitUyari", "kilitSoruldu", "kilitEngelTest", "xiaomiIzinGosterildi", "kilitYuz")

    fun ayarla(ctx: Context, v: Boolean) {
        p(ctx).edit().putBoolean("kilitOrtu", v).putBoolean("kilitOrtuDevir", false).commit()
        if (v) digeriniDurdur(ctx)
        SaatServisi.guncelle(ctx)
    }
    /** "Şimdi uygula": kilit ekranı bu uygulamaya geçer, diğer uygulamamızın hareketli kilidi durur. */
    fun sahiplen(ctx: Context) { if (devirde(ctx)) { p(ctx).edit().putBoolean("kilitOrtuDevir", false).commit(); SaatServisi.guncelle(ctx) }; digeriniDurdur(ctx) }
    private fun digeriniDurdur(ctx: Context) = PAKETLER.filter { it != ctx.packageName }.forEach { pk -> runCatching {
        ctx.sendBroadcast(Intent(ALINDI).setClassName(pk, "com.bizozdenkiz.kilit.Acilis").addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)) } }
    fun devret(ctx: Context) { if (acik(ctx)) { p(ctx).edit().putBoolean("kilitOrtuDevir", true).commit(); SaatServisi.guncelle(ctx) } }

    // ---------- Gösterme ve denetim ----------
    private val h = Handler(Looper.getMainLooper())
    /** Yaşayan kilit ekranımız ve bu kilitlemede gerçekten göründü mü. */
    @Volatile var ekran: KilitEkrani? = null
    private var gorundu = false; private var denendi = false
    private const val KANAL = "kilitparallax"; private const val AC_NO = 71; private const val UYARI_NO = 72

    private fun km(ctx: Context) = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    /** Önce yüz tanıma: ekranımız telefonun kilidini örterken yüz tanıma başlamaz. Şifreli telefonda bu yüzden önce telefonun kendi kilidi
     *  görünür (yüz tanınırsa telefon hemen açılır), hareketli ekran [YUZ_MS] sonra gelir. Kapatılırsa hareketli ekran hemen açılır. */
    fun yuzOnce(ctx: Context) = p(ctx).getBoolean("kilitYuz", true)
    fun yuzOnce(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("kilitYuz", v).apply() }
    private const val YUZ_MS = 1200L
    /** Saat servisinden gelen ekran olayları. */
    fun olay(ctx: Context, a: String?) { when (a) {
        Intent.ACTION_SCREEN_OFF -> { h.removeCallbacksAndMessages(null); gorundu = false; denendi = hazir(ctx)
            if (denendi) { KilitKare.hazirla(ctx)
                if (yuzOnce(ctx) && km(ctx).isDeviceSecure) ekran?.finish() else if (test(ctx) == 0) baslat(ctx) } }
        Intent.ACTION_SCREEN_ON -> if (denendi) { h.removeCallbacksAndMessages(null)
            // Telefon ekran kapalıyken açtırmadıysa önce yeniden, olmazsa tam ekran bildirimiyle denenir; o da olmazsa nedeni kullanıcıya söylenir.
            val ek = if (yuzOnce(ctx) && km(ctx).isDeviceSecure) YUZ_MS else 350L
            if (ek == YUZ_MS) KilitKare.hazirla(ctx)
            h.postDelayed({ kareyiBekle(ctx, 0) }, ek)
            h.postDelayed({ if (bekliyor(ctx) && test(ctx) < 2) bildirimleAc(ctx) }, ek + 1400)
            h.postDelayed({ iptal(ctx); if (bekliyor(ctx)) { engellendi(ctx); sabitiYenile(ctx) } }, ek + 3800) }
        Intent.ACTION_USER_PRESENT -> { h.removeCallbacksAndMessages(null); iptal(ctx); denendi = false }
    } }
    /** Resim hazır olmadan ekran açılmaz (en çok 1 sn beklenir): boş ya da eski kare görünmez. */
    private fun kareyiBekle(ctx: Context, n: Int) {
        if (!bekliyor(ctx) || test(ctx) != 0) return
        if (KilitKare.guncel() || n >= 10) baslat(ctx) else h.postDelayed({ kareyiBekle(ctx, n + 1) }, 100)
    }
    /** Hareketli ekran önde ya da birazdan açılacak: bu sırada duvar kâğıdı yazmak ekranı takıltır ve gerekmez. */
    fun oncelikli(a: String?) = ekran?.onde == true && a != Intent.ACTION_SCREEN_OFF || a == Intent.ACTION_SCREEN_ON && denendi
    /** Telefonun kendi kilidi görünecekse altındaki sabit resmin vakti yenilenir. */
    fun sabitiYenile(ctx: Context) { val c = ctx.applicationContext
        if (Degistirici.kilitResimli(c) && Store(c).hedef != Store.HEDEF_ANA) Thread { runCatching { Degistirici.kilideBas(c) } }.start() }
    private fun test(ctx: Context) = p(ctx).getInt("kilitEngelTest", 0)
    private fun hazir(ctx: Context): Boolean {
        if (!etkin(ctx) || !ustteCizebilir(ctx)) return false
        // Telefon görüşmesinde ekran kulakta kapanır: araya girilmez.
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        return am == null || am.mode == android.media.AudioManager.MODE_NORMAL
    }
    private fun bekliyor(ctx: Context): Boolean {
        if (ekran?.onde == true) goruldu(ctx)
        return !gorundu && hazir(ctx) && (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive &&
            (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    }
    /** Kilit ekranımız ekran açıkken öne geldi. */
    fun goruldu(ctx: Context) {
        if (gorundu) return
        gorundu = true; iptal(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java); nm?.cancel(UYARI_NO)
        p(ctx).edit().remove("kilitEngel").putLong("kilitSonAcilis", System.currentTimeMillis()).apply()
    }
    private fun niyet(ctx: Context) = Intent(ctx, KilitEkrani::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    private fun baslat(ctx: Context) { runCatching { ctx.startActivity(niyet(ctx)) }.onFailure { Log.w(ETIKET, "acilamadi", it) } }
    private fun kanal(ctx: Context): NotificationManager? {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(KANAL, "Kilit ekranında parallax", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); setShowBadge(false) })
        return nm
    }
    private fun bildirimleAc(ctx: Context) { runCatching {
        val pi = PendingIntent.getActivity(ctx, AC_NO, niyet(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        kanal(ctx)?.notify(AC_NO, Notification.Builder(ctx, KANAL).setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("Hareketli kilit ekranı")
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(pi).setFullScreenIntent(pi, true).setAutoCancel(true).build())
    }.onFailure { Log.w(ETIKET, "bildirimle acilamadi", it) } }
    private fun iptal(ctx: Context) { ctx.getSystemService(NotificationManager::class.java)?.cancel(AC_NO) }
    private fun engellendi(ctx: Context) {
        val pr = p(ctx); val simdi = System.currentTimeMillis(); val tur = if (ekran == null) "arka" else "kilit"
        Log.w(ETIKET, "engellendi: $tur")
        val bildir = simdi - pr.getLong("kilitUyari", 0L) > 12 * 3600_000L
        pr.edit().putString("kilitEngel", tur).apply { if (bildir) putLong("kilitUyari", simdi) }.apply()
        if (bildir) runCatching {
            val pi = PendingIntent.getActivity(ctx, UYARI_NO, Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra("kilitDurum", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val m = "Telefon, hareketli kilit ekranının açılmasını engelledi. Eksik izni açmak için dokunun."
            kanal(ctx)?.notify(UYARI_NO, Notification.Builder(ctx, KANAL).setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("Kilit ekranında parallax çalışmadı")
                .setContentText(m).setStyle(Notification.BigTextStyle().bigText(m)).setContentIntent(pi).setAutoCancel(true).build())
        }
    }

    // ---------- Kurulum ----------
    private var bekleyen = 0; private var soruldu = 0L; private val atla = HashSet<Int>()
    private fun isaret(v: Boolean?) = when (v) { true -> "✓"; false -> "✗"; else -> "•" }
    private fun pilSerbest(ctx: Context) = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    /** Sıradaki eksik adım: 1 üstte gösterme, 2 Xiaomi izinleri, 3 otomatik başlatma, 4 pil; 0 hepsi tamam. */
    private fun eksik(ctx: Context): Int = when {
        !ustteCizebilir(ctx) -> 1
        Degistirici.xiaomi && 2 !in atla && (xiaomiIzin(ctx) == false || engel(ctx) != null || xiaomiIzin(ctx) == null && !p(ctx).getBoolean("xiaomiIzinGosterildi", false)) -> 2
        Degistirici.xiaomi && 3 !in atla && op(ctx, 10008) == false -> 3
        Degistirici.xiaomi && 4 !in atla && !pilSerbest(ctx) -> 4
        else -> 0
    }
    /** Eksik izinleri sırayla ister; hepsi tamamsa nasıl deneneceğini söyler. */
    fun kur(a: Activity) { atla.clear(); if (!etkin(a)) ayarla(a, true); adim(a) }
    private fun adim(a: Activity) { val n = eksik(a); when (n) {
        1 -> pencere(a, "Kilitte parallax: üstte gösterme izni", "Bu izin olmadan kilit ekranında parallax çalışmaz.\n\nAçılan ekranda bu uygulamayı bulup \"Diğer uygulamaların üzerinde göster\" iznini açın, sonra geri dönün.", n) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}"))) }
        2 -> pencere(a, "Kilitte parallax: Xiaomi izinleri", (if (engel(a) != null) "Son denemede telefon hareketli kilit ekranını açtırmadı.\n\n" else "") +
            "Açılan ekranda şu iki iznin de \"İzin ver\" olması gerekir:\n\n${isaret(op(a, 10020))} Kilit ekranında görüntüle\n${isaret(op(a, 10021))} Arka planda çalışırken yeni pencereler açın\n\n(✓ açık, ✗ kapalı, • okunamadı)\nSonra geri dönün.", n) {
            p(a).edit().putBoolean("xiaomiIzinGosterildi", true).apply()
            a.startActivity(Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", a.packageName)) }
        3 -> pencere(a, "Kilitte parallax: otomatik başlatma", "Kapalıyken Xiaomi uygulamayı arka planda durdurur ve kilit ekranı sabit kalır.\n\nAçılan listede bu uygulamanın anahtarını açın, sonra geri dönün.", n) {
            a.startActivity(Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")) }
        4 -> pencere(a, "Kilitte parallax: pil kısıtlaması", "Pil kısıtlaması varken telefon uygulamayı arka planda durdurabilir. Açılan pencerede izin verin.", n) {
            a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))) }
        else -> { bekleyen = 0; SaatServisi.guncelle(a)
            AlertDialog.Builder(a).setTitle("Kilit ekranında parallax açık").setMessage("Ekranı kapatıp açın: fotoğraf telefonu eğdikçe kayar.\n\n• Telefon şifreliyse önce telefonun kendi kilidi görünür ve yüz tanıma çalışır; hareketli ekran yaklaşık bir saniye sonra gelir.\n• Yukarı kaydırın: telefonun kendi kilidi (parmak izi, yüz ya da şifre) açılır.\n• Aşağı kaydırın: bildirimlerin olduğu normal kilit ekranı görünür.\n\nTelefon yine de engellerse uygulama bunu bildirimle söyler.")
                .setPositiveButton("Tamam", null).show() }
    } }
    /** Uygulama açılınca: kilitte parallax açık ama çalışamıyorsa eksik adım, Xiaomi'de hiç kurulmadıysa bir kez öneri gösterilir. */
    fun sor(a: Activity) {
        val elle = a.intent.getBooleanExtra("kilitDurum", false)
        if (elle) { a.intent.removeExtra("kilitDurum"); soruldu = System.currentTimeMillis(); kur(a); return }
        if (System.currentTimeMillis() - soruldu < 6 * 3600_000L || bekleyen != 0 || a.intent.action != Intent.ACTION_MAIN || devirde(a)) return
        soruldu = System.currentTimeMillis()
        val st = Store(a)
        if (acik(a)) { atla.clear(); if (eksik(a) in 1..2) adim(a) }
        else if (Degistirici.xiaomi && st.parallaxAcik && st.hedef != Store.HEDEF_ANA && !p(a).contains("kilitOrtu") && !p(a).getBoolean("kilitSoruldu", false)) {
            p(a).edit().putBoolean("kilitSoruldu", true).apply()
            AlertDialog.Builder(a).setTitle("Kilit ekranında parallax kapalı").setMessage("Parallax şu an yalnız önizlemede ve ana ekranda çalışır. Xiaomi kilit ekranı hareketli duvar kâğıdını göstermediği için kilitte ayrıca açılması gerekir.\n\nŞimdi açılsın mı?")
                .setPositiveButton("Aç") { _, _ -> kur(a) }.setNegativeButton("Sonra", null).show()
        }
    }
    private fun uygulamaAyari(a: Activity) = runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) }
    private fun pencere(a: Activity, b: String, m: String, n: Int, f: () -> Unit) {
        AlertDialog.Builder(a).setTitle(b).setMessage(m).setPositiveButton("Aç") { _, _ -> bekleyen = n; runCatching(f).onFailure { uygulamaAyari(a) } }
            .setNegativeButton("Sonra") { _, _ -> if (n > 2) { atla += n; adim(a) } }.show() }
    /** İzin ekranından dönünce sıradaki adım gösterilir. */
    fun donus(a: Activity) { val b = bekleyen; if (b == 0) return; bekleyen = 0
        if (b == 1 && !ustteCizebilir(a) || b == 2 && xiaomiIzin(a) == false) return
        if (b == 2) p(a).edit().remove("kilitEngel").remove("kilitUyari").apply()
        atla += b; adim(a) }
}

/** Kilidin üstünde açılan hareketli ekran. */
class KilitEkrani : Activity() {
    private lateinit var v: KilitGorunum
    private var istek = 0L
    /** Ekranımız şu an önde mi (ekran kapalıyken de önde kalabilir). */
    @Volatile var onde = false; private set
    private val km get() = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    private val alici = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { when (i?.action) {
            Intent.ACTION_USER_PRESENT -> finish()
            Intent.ACTION_SCREEN_ON -> if (!km.isKeyguardLocked) finish() else v.hazirla()
            Intent.ACTION_TIME_TICK -> v.hazirla()
        } }
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); KilitParallax.ekran = this
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true) else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        @Suppress("DEPRECATION") window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        v = KilitGorunum(this, { ac() }, { KilitParallax.sabitiYenile(this); finish() }); if (b != null) v.girisYok() // tema rengi değişince Android ekranı yeniden kurar: geçiş tekrarlanmaz
       ; setContentView(v)
        val f = IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_TIME_TICK) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(alici, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(alici, f)
    }
    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); istek = 0L; v.sifirla(); v.hazirla() }
    override fun onResume() { super.onResume()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        // Ekran açık ve telefon kilitli değilse (kilit açıldı ya da hiç kilitlenmedi) bu ekrana gerek yok.
        if (pm.isInteractive && !km.isKeyguardLocked) { finish(); return }
        onde = true; if (pm.isInteractive) KilitParallax.goruldu(this)
        v.sifirla(); v.basla() }
    override fun onPause() { onde = false; v.dur(); super.onPause() }
    override fun onDestroy() { if (KilitParallax.ekran === this) KilitParallax.ekran = null; runCatching { unregisterReceiver(alici) }; if (::v.isInitialized) v.kapat(); super.onDestroy() }
    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }
    /** Telefonun kendi kilidi istenir; başarılı olunca ekran kapanır. */
    private fun ac() {
        if (!km.isKeyguardLocked) { finish(); return }
        // Telefon vazgeçildiğini her zaman bildirmiyor: kısa süre sonra yeniden kaydırınca yine denenir.
        val simdi = android.os.SystemClock.uptimeMillis(); if (simdi - istek < 700) return
        istek = simdi
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { finish() }
            override fun onDismissCancelled() { istek = 0L; v.sifirla() }
            override fun onDismissError() { finish() }
        })
    }
}

/** Kilit ekranının hazır karesi. Ekran açılmadan, işlemci uyumadan hazırlanır; fotoğraf değişmedikçe yeniden kullanılır, dakikada yalnız vakit/söz katmanı yenilenir. */
object KilitKare {
    class Kare(val a: Bitmap, val u: Bitmap, val o: Derinlik.On?, val ts: Int, val iz: Long, val dk: Long, val taslak: Boolean)
    private val is_ = Executors.newSingleThreadExecutor()
    private val h = Handler(Looper.getMainLooper())
    @Volatile private var zayif = java.lang.ref.SoftReference<Kare>(null)
    @Volatile private var bekleyen = false
    /** Açık olan ekran; yeni kare hazır olunca haber verilir. */
    @Volatile var dinleyen: ((Kare) -> Unit)? = null
    fun son(): Kare? = zayif.get()
    private fun simdi() = System.currentTimeMillis() / 60_000L
    fun guncel() = !bekleyen && son()?.let { !it.taslak && it.dk == simdi() } == true
    private fun koy(k: Kare) { zayif = java.lang.ref.SoftReference(k); h.post { dinleyen?.invoke(k) } }
    /** Resmin parmak izi: fotoğraf aynıysa eldeki büyük bitmap kalır (her dakika yeniden yüklenip takılmaz). */
    private fun iz(b: Bitmap, ek: String): Long {
        val k = Bitmap.createScaledBitmap(b, 36, 80, true); val p = IntArray(36 * 80); k.getPixels(p, 0, 36, 0, 0, 36, 80); if (k !== b) k.recycle()
        var x = ek.hashCode().toLong(); p.forEach { x = x * 31 + it }; return x
    }

    fun hazirla(c: Context) {
        val ctx = c.applicationContext
        if (bekleyen) return
        bekleyen = true
        // Ekran kapanınca işlemci uyursa çizim yarıda kalır ve ekran açılınca donuk/boş kare görünürdü.
        val kilit = runCatching { (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "huzur:kilitKare").apply { setReferenceCounted(false); acquire(12_000L) } }.getOrNull()
        is_.execute {
            bekleyen = false
            try { val t = System.currentTimeMillis()
                if (son() == null) runCatching { ciz(ctx, 3) }
                try { ciz(ctx, 1) } catch (e: Throwable) { Log.w("KilitParallax", "tam boy cizilemedi", e); System.gc(); ciz(ctx, 2) }
                Log.i("KilitParallax", "kare hazir: ${System.currentTimeMillis() - t} ms")
            } catch (e: Throwable) { Log.w("KilitParallax", "cizilemedi", e) } finally { runCatching { kilit?.release() } }
        }
    }
    /** [bol]: 1 tam boy; 3 = hiç kare yokken hemen görünen küçük taslak. */
    private fun ciz(ctx: Context, bol: Int) {
        val st = Store(ctx); val gl = st.gorseller(); val sl = st.sozler(); val g = gl.getOrNull(st.gIndex)
        val (ew, eh) = ekranBoyu(ctx); val w = ew / bol; val h = eh / bol; val k = parallaxPay(st); val dk = simdi(); val ts = st.telSaat
        val u = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Cizici.ogeUst.set(Canvas(u))
        val tam = try { Cizici.xiaomiKilit(ctx, w, h, g, sl.getOrNull(st.sIndex), st, false) } finally { Cizici.ogeUst.set(null) }
        u.prepareToDraw()
        val derin = derinlikVar(st, g); val x = iz(tam, "${g?.id}|$w|$k|$derin"); val e = son()
        if (e != null && e.iz == x) { tam.recycle(); koy(Kare(e.a, u, e.o, ts, x, dk, bol == 3)); return }
        val a = if (k > 1f) Bitmap.createScaledBitmap(tam, (w * k).toInt(), (h * k).toInt(), true) else tam
        if (a !== tam) tam.recycle()
        a.prepareToDraw()
        // Kişi ayrımı ilk seferde uzun sürebilir: resim önce onsuz gösterilir, derinlik sonra yumuşakça gelir.
        koy(Kare(a, u, null, ts, x, dk, bol == 3))
        if (derin && bol != 3) Derinlik.ayir(a)?.let { koy(Kare(a, u, it, ts, x, dk, false)) }
    }
}

/** Fotoğraf (arka), kişi (derinlik) ve takvim/söz katmanlarını eğime göre çizer; saat telefonunki gibi üstte durur. */
class KilitGorunum(private val ctx: Activity, private val yukari: () -> Unit, private val asagi: () -> Unit) : View(ctx), SensorEventListener {
    private var kare: KilitKare.Kare? = KilitKare.son()
    private val egim = Egim()
    private var sm: SensorManager? = null
    private var kapali = false
    private var y0 = 0f; private var kay = 0f; private var hiz: VelocityTracker? = null
    /** Giriş (sabit resimden hareketli resme) ve derinliğin gelişi: sıçrama yerine kısa geçiş. */
    private var giris = 0L; private var derin = 0L
    private val fp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val yp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tr = Locale("tr")
    private val hedef = android.graphics.RectF()
    private val dinle: (KilitKare.Kare) -> Unit = { y -> if (!kapali) { if (y.o != null && kare?.o == null) derin = android.os.SystemClock.uptimeMillis(); kare = y; invalidate() } }
    init { setBackgroundColor(Color.BLACK); contentDescription = "Hareketli kilit ekranı"
        KilitKare.dinleyen = dinle
        if (!KilitKare.guncel()) hazirla() }

    fun basla() {
        sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (Store(ctx).parallaxAcik) egimSensoru(ctx, sm)?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        postInvalidateOnAnimation()
    }
    fun dur() { sm?.unregisterListener(this); egim.durakla() }
    fun kapat() { kapali = true; dur(); if (KilitKare.dinleyen === dinle) KilitKare.dinleyen = null }
    fun sifirla() { kay = 0f; invalidate() }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) { egim.besle(e.values[0], e.values[1]); postInvalidateOnAnimation() }
    /** Vakit ve söz katmanı dakikada bir yenilenir; fotoğraf yalnız değiştiyse. */
    fun hazirla() { if (!kapali) KilitKare.hazirla(ctx) }

    fun girisYok() { giris = 1L }
    private fun gecis(t: Long, ms: Float): Float { val x = ((android.os.SystemClock.uptimeMillis() - t) / ms).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    override fun onDraw(c: Canvas) {
        val k = kare
        // Resim henüz yoksa bile saat görünür.
        if (k == null) { c.save(); c.translate(0f, kay * .35f); saat(c, width.toFloat(), height.toFloat(), Store(ctx).telSaat); c.restore(); return }
        if (giris == 0L) giris = android.os.SystemClock.uptimeMillis()
        val a = k.a; val u = k.u; val devam = egim.adim()
        val g = gecis(giris, 600f); val d = if (derin == 0L) 1f else gecis(derin, 600f)
        val f = width / u.width.toFloat()
        c.save(); c.translate(0f, kay * .35f); c.scale(f, f)
        val aw = u.width + (a.width - u.width) * g; val ah = u.height + (a.height - u.height) * g
        val mx = (aw - u.width) / 2f; val my = (ah - u.height) / 2f
        val dx = egim.x * mx; val dy = -egim.y * my
        val o = k.o
        if (o != null) o.ciz(c, a, -mx, -my, aw, ah, dx, dy, fp, d)
        else { hedef.set(-mx + dx, -my + dy, -mx + dx + aw, -my + dy + ah); c.drawBitmap(a, null, hedef, fp) }
        c.drawBitmap(u, -dx * .25f, -dy * .25f, fp)
        saat(c, u.width.toFloat(), u.height.toFloat(), k.ts)
        c.restore()
        if (devam || g < 1f || d < 1f) postInvalidateOnAnimation()
    }
    /** Saat ve tarih, telefonun kilit ekranındakiyle aynı yerde (Ayarlar > Telefon saatinin yeri). */
    private fun saat(c: Canvas, w: Float, h: Float, telSaat: Int) {
        val k = Calendar.getInstance()
        val s = "%02d:%02d".format(k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
        yp.setShadowLayer(h * .004f, 0f, 0f, 0x66000000); yp.alpha = 255
        if (telSaat == 0) {
            yp.textAlign = Paint.Align.CENTER
            yp.typeface = Typeface.DEFAULT; yp.textSize = h * .02f
            c.drawText(java.text.SimpleDateFormat("d MMMM EEEE", tr).format(k.time), w / 2f, h * .105f, yp)
            yp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); yp.textSize = h * .085f
            c.drawText(s, w / 2f, h * .205f, yp)
        } else {
            yp.textAlign = Paint.Align.LEFT
            yp.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); yp.textSize = h * .062f
            c.drawText(s, w * .065f, h * .185f, yp)
            yp.typeface = Typeface.DEFAULT; yp.textSize = h * .02f
            c.drawText(java.text.SimpleDateFormat("d MMMM EEE", tr).format(k.time), w * .065f, h * .22f, yp)
        }
        yp.textAlign = Paint.Align.CENTER; yp.typeface = Typeface.DEFAULT; yp.textSize = h * .0135f; yp.alpha = 200
        c.drawText("Açmak için yukarı kaydırın", w / 2f, h * .955f, yp)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val esik = height * .1f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { y0 = e.rawY; hiz = VelocityTracker.obtain().apply { addMovement(e) } }
            MotionEvent.ACTION_MOVE -> { hiz?.addMovement(e); kay = e.rawY - y0; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                hiz?.addMovement(e); hiz?.computeCurrentVelocity(1000); val vy = hiz?.yVelocity ?: 0f; hiz?.recycle(); hiz = null
                val d = e.rawY - y0; val yeter = abs(d) > esik || (abs(vy) > height * .5f && abs(d) > esik * .3f)
                kay = 0f; invalidate()
                if (e.actionMasked == MotionEvent.ACTION_UP && yeter) { if (d < 0) yukari() else asagi() }
            }
        }
        return true
    }
}
