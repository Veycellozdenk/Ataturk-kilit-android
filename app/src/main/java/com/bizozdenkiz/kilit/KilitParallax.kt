package com.bizozdenkiz.kilit

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.KeyguardManager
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
        if (!Degistirici.xiaomi) return true
        return runCatching {
            val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE)
            listOf(10020, 10021).all { m.invoke(ops, it, Process.myUid(), ctx.packageName) as Int == AppOpsManager.MODE_ALLOWED }
        }.getOrNull()
    }
    fun durum(ctx: Context): String = when {
        !acik(ctx) -> "Kapalı"
        devirde(ctx) -> "Diğer uygulamada"
        !ustteCizebilir(ctx) || xiaomiIzin(ctx) == false -> "İzin eksik"
        else -> "Açık"
    }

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

    /** Ekran kapanınca çağrılır: ekran yeniden açıldığında hareketli kilit hazır olur. */
    fun goster(ctx: Context) {
        if (!etkin(ctx) || !ustteCizebilir(ctx)) return
        // Telefon görüşmesinde ekran kulakta kapanır: araya girilmez.
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        if (am != null && am.mode != android.media.AudioManager.MODE_NORMAL) return
        runCatching { ctx.startActivity(Intent(ctx, KilitEkrani::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION)) }
            .onFailure { Log.w(ETIKET, "acilamadi", it) }
    }

    // ---------- Kurulum ----------
    private var bekleyen = 0
    /** Eksik izinleri sırayla ister; hepsi tamamsa açık olduğunu söyler. */
    fun kur(a: Activity) {
        if (!etkin(a)) ayarla(a, true)
        when {
            !ustteCizebilir(a) -> pencere(a, "1. adım: üstte gösterme izni", "Açılan ekranda bu uygulamayı bulup \"Diğer uygulamaların üzerinde göster\" iznini açın, sonra geri dönün.", "İzni aç") {
                bekleyen = 1
                runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}"))) }.onFailure { uygulamaAyari(a) } }
            Degistirici.xiaomi && xiaomiIzin(a) != true && !(xiaomiIzin(a) == null && p(a).getBoolean("xiaomiIzinGosterildi", false)) ->
                pencere(a, "2. adım: Xiaomi izinleri", "Açılan ekranda şu iki izni açın, sonra geri dönün:\n\n• Kilit ekranında göster\n• Arka planda çalışırken yeni pencere aç", "İzinleri aç") {
                    bekleyen = 2; p(a).edit().putBoolean("xiaomiIzinGosterildi", true).apply()
                    runCatching { a.startActivity(Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", a.packageName)) }
                        .onFailure { uygulamaAyari(a) } }
            else -> { bekleyen = 0
                AlertDialog.Builder(a).setTitle("Kilit ekranında parallax açık").setMessage("Ekranı kapatıp açın: fotoğraf telefonu eğdikçe kayar.\n\n• Yukarı kaydırın: telefonun kendi kilidi (parmak izi, yüz ya da şifre) açılır.\n• Aşağı kaydırın: bildirimlerin olduğu normal kilit ekranı görünür.")
                    .setPositiveButton("Tamam", null).show() }
        }
    }
    private fun uygulamaAyari(a: Activity) = runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) }
    private fun pencere(a: Activity, b: String, m: String, d: String, f: () -> Unit) {
        AlertDialog.Builder(a).setTitle(b).setMessage(m).setPositiveButton(d) { _, _ -> f() }.setNegativeButton("Sonra", null).show() }
    /** İzin ekranından dönünce sıradaki adım gösterilir. */
    fun donus(a: Activity) { val b = bekleyen; if (b == 0) return; bekleyen = 0
        if (b == 1 && !ustteCizebilir(a)) return
        if (b == 2 && xiaomiIzin(a) == false) return
        kur(a) }
}

/** Kilidin üstünde açılan hareketli ekran. */
class KilitEkrani : Activity() {
    private lateinit var v: KilitGorunum
    private var aciliyor = false
    private val km get() = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    private val alici = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { when (i?.action) {
            Intent.ACTION_USER_PRESENT -> finish()
            Intent.ACTION_SCREEN_ON -> if (!km.isKeyguardLocked) finish()
            Intent.ACTION_TIME_TICK -> v.hazirla()
        } }
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true) else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        @Suppress("DEPRECATION") window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        v = KilitGorunum(this, { ac() }, { finish() }); setContentView(v)
        val f = IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_TIME_TICK) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(alici, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(alici, f)
    }
    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); aciliyor = false; v.sifirla(); v.hazirla() }
    override fun onResume() { super.onResume()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        // Ekran açık ve telefon kilitli değilse (kilit açıldı ya da hiç kilitlenmedi) bu ekrana gerek yok.
        if (pm.isInteractive && !km.isKeyguardLocked) { finish(); return }
        v.sifirla(); v.basla() }
    override fun onPause() { v.dur(); super.onPause() }
    override fun onDestroy() { runCatching { unregisterReceiver(alici) }; if (::v.isInitialized) v.kapat(); super.onDestroy() }
    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }
    /** Telefonun kendi kilidi istenir; başarılı olunca ekran kapanır. */
    private fun ac() {
        if (!km.isKeyguardLocked) { finish(); return }
        if (aciliyor) return
        aciliyor = true
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { finish() }
            override fun onDismissCancelled() { aciliyor = false; v.sifirla() }
            override fun onDismissError() { finish() }
        })
    }
}

/** Fotoğraf (arka), kişi (derinlik) ve takvim/söz katmanlarını eğime göre çizer; saat telefonunki gibi üstte durur. */
class KilitGorunum(private val ctx: Activity, private val yukari: () -> Unit, private val asagi: () -> Unit) : View(ctx), SensorEventListener {
    private val is_ = Executors.newSingleThreadExecutor()
    private var arka: Bitmap? = null; private var ust: Bitmap? = null; private var on: Derinlik.On? = null
    private val egim = Egim()
    private var sm: SensorManager? = null
    private var telSaat = 0; private var kapali = false
    private var y0 = 0f; private var kay = 0f; private var hiz: VelocityTracker? = null
    private val fp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val yp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tr = Locale("tr")
    init { setBackgroundColor(Color.BLACK); contentDescription = "Hareketli kilit ekranı"; hazirla() }

    fun basla() {
        sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (Store(ctx).parallaxAcik) egimSensoru(ctx, sm)?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        postInvalidateOnAnimation()
    }
    fun dur() { sm?.unregisterListener(this); egim.durakla() }
    fun kapat() { kapali = true; dur(); is_.shutdown() }
    fun sifirla() { kay = 0f; invalidate() }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) { egim.besle(e.values[0], e.values[1]); postInvalidateOnAnimation() }

    /** Kilit resmiyle aynı çizim, katmanlara ayrılmış; dakikada bir ve ekran her kapandığında yenilenir. */
    fun hazirla() {
        if (kapali) return
        runCatching { is_.execute { runCatching {
            val st = Store(ctx); val gl = st.gorseller(); val sl = st.sozler()
            val (w, h) = ekranBoyu(ctx); val k = parallaxPay(st)
            val u = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Cizici.ogeUst.set(Canvas(u))
            val tam = try { Cizici.xiaomiKilit(ctx, w, h, gl.getOrNull(st.gIndex), sl.getOrNull(st.sIndex), st, false) } finally { Cizici.ogeUst.set(null) }
            val a = if (k > 1f) Bitmap.createScaledBitmap(tam, (w * k).toInt(), (h * k).toInt(), true) else tam
            val (a2, o) = if (st.parallaxAcik && st.derinlik) Derinlik.ayir(if (a.isMutable) a else a.copy(Bitmap.Config.ARGB_8888, true)) else a to null
            val ts = st.telSaat
            post { if (!kapali) { arka = a2; ust = u; on = o; telSaat = ts; invalidate() } }
        }.onFailure { Log.w("KilitParallax", "cizilemedi", it) } } }
    }

    override fun onDraw(c: Canvas) {
        val a = arka ?: return; val u = ust ?: return
        val devam = egim.adim()
        val f = width / u.width.toFloat()
        c.save(); c.translate(0f, kay * .35f); c.scale(f, f)
        val mx = (a.width - u.width) / 2f; val my = (a.height - u.height) / 2f
        val dx = egim.x * mx; val dy = -egim.y * my
        c.drawBitmap(a, -mx + dx, -my + dy, fp)
        on?.let { o -> c.drawBitmap(o.bmp, -mx + o.x + dx * ON_KAYMA, -my + o.y + dy * ON_KAYMA, fp) }
        c.drawBitmap(u, -dx * .25f, -dy * .25f, fp)
        saat(c, u.width.toFloat(), u.height.toFloat())
        c.restore()
        if (devam) postInvalidateOnAnimation()
    }
    /** Saat ve tarih, telefonun kilit ekranındakiyle aynı yerde (Ayarlar > Telefon saatinin yeri). */
    private fun saat(c: Canvas, w: Float, h: Float) {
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
