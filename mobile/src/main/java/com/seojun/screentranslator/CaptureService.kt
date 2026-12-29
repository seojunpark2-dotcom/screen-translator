package com.seojun.screentranslator

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.*
import android.media.Image
import kotlin.math.*

fun bubbleArt(context:Context, name:String?=null):android.graphics.drawable.Drawable {
    val file=name ?: context.getSharedPreferences("settings",0).getString("bubbleArt","default_point.png")
    return runCatching{
        context.assets.open("point/$file").use {
            android.graphics.drawable.BitmapDrawable(context.resources,BitmapFactory.decodeStream(it))
        }
    }.getOrElse{context.getDrawable(R.drawable.ic_translate)!!}
}

internal data class CaptureProfile(
    val source: String, val target: String, val script: String,
    val smartLanguage: Boolean, val enhance: Boolean, val manga: Boolean, val words: Boolean,
    val engine: String
)

/** Retain pixels only from the requested area. OCR boxes are in full-frame coordinates. */
internal class CapturePixels(
    private val profile: CaptureProfile,
    private val bounds: PixelRegion,
    private val pixels: IntArray
) {
    fun matches(other: CapturePixels): Boolean =
        profile == other.profile && bounds == other.bounds && pixels.contentEquals(other.pixels)

    fun sample(x: Int, y: Int): Int? {
        if (x !in bounds.left until bounds.right || y !in bounds.top until bounds.bottom) return null
        return pixels[(y - bounds.top) * bounds.width + x - bounds.left]
    }
}

class CaptureService: Service(),android.hardware.SensorEventListener {
    private var drop:Point?=null
    private var lastShake=0L
    private val gestures=MotionSequence()
    private var copying=false
    private var tools:FloatingTools?=null
    private var speech:android.speech.tts.TextToSpeech?=null
    private var canSpeak=false
    private var speechRevision=0L
    private val dock=Runnable{
        val params=bubbleParams
        val view=bubble
        if(view!=null && params!=null && !busy && menuView==null && tools==null && resultView==null && !automatic && view.visibility==View.VISIBLE){
            view.animate().translationX((if(params.x==0)-1 else 1)*params.width*0.36f).alpha(0.5f).setDuration(210).start()
        }
    }
    private fun reveal(schedule:Boolean=true){
        main.removeCallbacks(dock)
        bubble?.let{it.animate().cancel();it.translationX=0f;it.alpha=prefs.getInt("bubbleAlpha",90).coerceIn(25,100)/100f}
        val seconds=listOf(0,3,5,10,20).getOrNull(prefs.getInt("dockDelay",0)) ?: 0
        if(schedule && seconds>0)main.postDelayed(dock,seconds*1000L)
    }
    override fun onAccuracyChanged(sensor:android.hardware.Sensor?,accuracy:Int)=Unit
    override fun onSensorChanged(event:android.hardware.SensorEvent){
        val now=SystemClock.elapsedRealtime()
        if(now-lastShake<2000 || stopped || busy || automatic || menuView!=null || selectionView!=null || tools!=null || bubble?.visibility!=View.VISIBLE)return
        val v=event.values
        val match=when(event.sensor.type){
            android.hardware.Sensor.TYPE_PROXIMITY-> prefs.getBoolean("wave",false) && gestures.wave(v[0]<minOf(5f,event.sensor.maximumRange),now)
            android.hardware.Sensor.TYPE_ACCELEROMETER-> (prefs.getBoolean("flip",false) && gestures.flip(v[2],now)) ||
                (prefs.getBoolean("shake",false) && v[0]*v[0]+v[1]*v[1]+v[2]*v[2]>625f)
            else->false
        }
        if(match){lastShake=now;action(prefs.getInt("motionAction",0))}
    }
    companion object {
        const val STATE="com.seojun.screentranslator.STATE"
        @Volatile var running=false
            private set
        private val consent=PendingCapture()
        fun accepting(key:String?)=running && consent.matches(key)
    }
    private val awaiting get()=consent.waiting
    private val subtitles=SubtitleTimer()
    private var asking=false
    private var question:ScreenQuestion?=null
    private var controls:View?=null
    private var startedAt=0L
    private var changedAt=0L
    private var hidden=false
    private val autoStop=Runnable { if(automatic){pauseCapture(true);toast("자동 번역을 중지했습니다.")} }
    private fun setRunning(value:Boolean) {
        running=value
        sendBroadcast(Intent(STATE).setPackage(packageName))
    }
    private fun openPage(page:String){
        startActivity(Intent(this,MainActivity::class.java).apply{
            action="translator.$page"
            flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
    }
    private fun action(index:Int){
        if(stopped || awaiting)return
        drop=null
        copying=false
        asking=false
        when(index){
            -1->showBubble()
            0->{
                if(continuous && prefs.getBoolean("fullContinuous",true))return
                pauseCapture(true)
                selected=null
                continuous=prefs.getBoolean("fullContinuous",true)
                automatic=continuous
                requestCapture()
            }
            1->selectArea()
            2->showMenu()
            3->if(automatic)pauseCapture(true) else {pauseCapture(true);selected=null;automatic=true;requestCapture()}
            4->pauseCapture(true)
            5,11->{pauseCapture(true);selected=null;copying=index==5;asking=index==11;requestCapture()}
            6->chatPanel()
            7->toggleWord()
            8->openPage("HOME")
            9->Unit
            10->openPage("PHOTO")
            12->openPage("AI")
            13->selectArea(true)
            14->openPage("SETTINGS")
            15->stopTranslation()
            16->bubbleParams?.let { p->
                p.x=if(p.x==0)max(0,captureWidth-p.width) else 0
                prefs.edit().putInt("bubbleX",p.x).apply()
                bubble?.let { windows.updateViewLayout(it,p) }
                showBubble()
            }
            17->{updatePoint();showBubble();setRunning(true)}
            18->openPage("SOURCE")
            19->openPage("TARGET")
            else->{pauseCapture(true);selected=null;requestCapture()}
        }
    }
    private lateinit var windows: WindowManager
    private lateinit var engine: TranslationEngine
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var worker: HandlerThread
    private lateinit var imageHandler: Handler
    private val main=Handler(Looper.getMainLooper())
    private var projection: MediaProjection?=null
    private var display: VirtualDisplay?=null
    @Volatile private var reader: ImageReader?=null
    private var bubble: TextView?=null
    private var bubbleParams: WindowManager.LayoutParams?=null
    private var resultView: ResultOverlayView?=null
    // Only the current screen's live overlay can hold this full-resolution reference.
    private var coverSource: Bitmap?=null
    private val whiteLabels=mutableListOf<WhiteLabel>()
    private var fullRegions=emptyList<Rect>()
    private var selectionView: View?=null
    private var menuView: View?=null
    private var selected: PixelRegion?=null
    private var continuous=false
    private var watch: ScreenWatch?=null
    private var refreshing=false
    private val refreshDelay=RefreshDelay()
    private val recovery=FrameRecovery()
    private var lastError: String?=null
    private var busy=false
    private var processingFrame=false
    private var automatic=false
    @Volatile private var stopped=false
    private val session=CaptureSessionGate()
    private var captureWidth=1
    private var captureHeight=1
    private var previousPixels: CapturePixels?=null
    private data class PageResult(val blocks:List<TranslationBlock>, val regions:List<Rect>)
    private var previousPage: PageResult?=null
    private var activeProfile: CaptureProfile?=null
    private var lastSaved=""
    private val settingsChanged=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(!stopped && continuous && !prefs.getBoolean("fullContinuous",true)) pauseCapture(true)
        else if(!stopped && automatic && StylePrefs.affects(prefs,
                if(selected==null) StyleScope.SCREEN else StyleScope.AREA,key)) invalidateTranslation()
        else if(!stopped && activeProfile?.let { it != profile() } == true) invalidateTranslation()
    }
    private val showProgress=Runnable {
        if(!stopped && busy && processingFrame)showBubble()
    }
    private val screenOff=object: BroadcastReceiver() { override fun onReceive(context: Context?,intent: Intent?) { stopTranslation() } }
    private val arm=Runnable { if(busy && !processingFrame && !stopped) armReader() }
    private val timeout=Runnable { if(busy && !processingFrame && !stopped) retryCapture() }
    private val repeat=Runnable { if(automatic)requestCapture() }
    private val projectionCallback=object: MediaProjection.Callback() {
        override fun onStop() { stopTranslation() }
        override fun onCapturedContentResize(width: Int,height: Int) { if(width>0 && height>0 && !stopped) resize(width,height) }
    }

    override fun onCreate() {
        super.onCreate(); windows=getSystemService(WindowManager::class.java)
        prefs=getSharedPreferences("settings",MODE_PRIVATE); engine=TranslationEngine(this)
        prefs.registerOnSharedPreferenceChangeListener(settingsChanged)
        worker=HandlerThread("capture-pixels").also { it.start() }; imageHandler=Handler(worker.looper)
        if(Build.VERSION.SDK_INT>=33) registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
    override fun onBind(intent: Intent?): IBinder?=null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        when(intent?.action) {
            "stop"->{ stopTranslation();return START_NOT_STICKY }
            "pause"->{ pauseCapture(true);return START_NOT_STICKY }
            "show"->{hidden=false;showBubble();return START_NOT_STICKY}
            "cancel"->{if(consent.accept(intent.getStringExtra("request")))pauseCapture(true);return START_NOT_STICKY}
            "point"->{
                if(!android.provider.Settings.canDrawOverlays(this)){stopSelf();return START_NOT_STICKY}
                if(!running){
                    val size=displaySize();captureWidth=size.first;captureHeight=size.second
                    setRunning(true)
                }
                showBubble()
                val task=intent.getIntExtra("task",-1)
                if(task>=0)action(task)
                return START_NOT_STICKY
            }
        }
        if(projection!=null) return START_NOT_STICKY
        if(!consent.accept(intent?.getStringExtra("request"))){stopSelf();return START_NOT_STICKY}
        @Suppress("DEPRECATION") val data=intent?.getParcelableExtra<Intent>("data")
        if(data==null || intent.getIntExtra("code",0)!=Activity.RESULT_OK) { stopSelf();return START_NOT_STICKY }
        if(!android.provider.Settings.canDrawOverlays(this)) { stopSelf();return START_NOT_STICKY }
        try {
            createNotification()
            projection=getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK,data)
            projection!!.registerCallback(projectionCallback,main)
            val metrics=displaySize();captureWidth=metrics.first;captureHeight=metrics.second
            display=projection!!.createVirtualDisplay("Screen translation",captureWidth,captureHeight,resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,main) ?: error("화면 공유를 시작할 수 없습니다.")
            if(prefs.getBoolean("shake",false)||prefs.getBoolean("flip",false)){
                val sensors=getSystemService(android.hardware.SensorManager::class.java)
                sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let{sensors.registerListener(this,it,android.hardware.SensorManager.SENSOR_DELAY_UI)}
            }
            if(prefs.getBoolean("wave",false)){
                val sensors=getSystemService(android.hardware.SensorManager::class.java)
                sensors.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY)?.let{sensors.registerListener(this,it,android.hardware.SensorManager.SENSOR_DELAY_UI)}
            }
            speech=android.speech.tts.TextToSpeech(this){canSpeak=it==android.speech.tts.TextToSpeech.SUCCESS}
            hidden=prefs.getBoolean("hideBubble",false) && getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            requestCapture(afterConsent=true)
        } catch(e: Exception) { toast("화면 번역을 시작할 수 없습니다: ${e.message}");stopSelf() }
        return START_NOT_STICKY
    }
    private fun createNotification() {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capture","화면 번역",NotificationManager.IMPORTANCE_LOW))
        fun action(name: String)=PendingIntent.getService(this,name.hashCode(),Intent(this,CaptureService::class.java).setAction(name),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(this,"capture").setSmallIcon(R.drawable.ic_translate).setContentTitle("스크린번역2 실행 중")
            .setContentText("화면은 기기에서만 처리됩니다").setOngoing(true).setContentIntent(action("show"))
            .addAction(Notification.Action.Builder(null,"일시정지",action("pause")).build())
            .addAction(Notification.Action.Builder(null,"종료",action("stop")).build()).build()
        if(Build.VERSION.SDK_INT>=29) startForeground(1,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1,notification)
    }
    private fun displaySize(): Pair<Int,Int> {
        if(Build.VERSION.SDK_INT>=30) return windows.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        val metrics=android.util.DisplayMetrics();@Suppress("DEPRECATION") windows.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }
    // Each request owns its output surface. Attaching it after our windows disappear
    // asks the compositor for a frame even on a completely stationary page.
    private fun armReader() {
        val attempt=recovery.arm() ?: return
        detachReader()
        val live=continuous
        val keepSource=live && FullOverlayStyle(this).let { !it.white && it.opacity==100 }
        val epoch=session.current()
        try {
            val next=ImageReader.newInstance(captureWidth,captureHeight,PixelFormat.RGBA_8888,3)
            reader=next
            // Only the image thread owns these three fields.
            var first=true
            var queued=false
            var nextSampleAt=0L
            val consume=Runnable {
                queued=false
                if(stopped || next!==reader || !session.accepts(epoch))return@Runnable
                try {
                    val frame=next.acquireLatestImage() ?: return@Runnable
                    frame.use {
                        val plane=it.planes.first()
                        require(plane.pixelStride==4)
                        val sample=if(live) ScreenSample.read(plane.buffer,it.width,it.height,plane.rowStride) else null
                        if(first){
                            val (bitmap,original)=frameBitmap(it,keepSource)
                            first=false
                            main.post {
                                if(next!==reader || stopped || !session.accepts(epoch) || !recovery.accept(attempt)){
                                    bitmap.recycle()
                                    original?.recycle()
                                }else {
                                    coverSource=original
                                    main.removeCallbacks(timeout)
                                    if(sample!=null){
                                        watch=ScreenWatch(sample)
                                        showBubble()
                                        if(!hidden)watch?.presentBubble(SystemClock.elapsedRealtime())
                                    }else detachReader()
                                    process(bitmap)
                                }
                            }
                        }else if(sample!=null){
                            main.post {
                                if(!stopped && next===reader && session.accepts(epoch)) observe(sample)
                            }
                        }
                        nextSampleAt=SystemClock.uptimeMillis()+140
                    }
                } catch(_:Exception){
                    main.post {
                        if(next===reader && !stopped && session.accepts(epoch)){
                            if(processingFrame || !busy) queueRefresh() else retryCapture()
                        }
                    }
                }
            }
            next.setOnImageAvailableListener({ source ->
                if(source!==reader || queued || (!first && !live))return@setOnImageAvailableListener
                // Delay the read, not the notification. The final frame of a short swipe matters.
                queued=true
                imageHandler.postAtTime(consume,nextSampleAt)
            },imageHandler)
            checkNotNull(display).surface=next.surface
            main.postDelayed(timeout,attempt.timeoutMs)
        }catch(_:Exception){ retryCapture() }
    }

    private fun frameBitmap(frame:Image,keepSource:Boolean): Pair<Bitmap,Bitmap?> {
        val plane=frame.planes.first()
        val data=packedRgba(plane.buffer,frame.width,frame.height,plane.rowStride)
        val full=Bitmap.createBitmap(frame.width,frame.height,Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(data)
        val factor=1600f/max(full.width,full.height)
        if(factor>=1f && !keepSource)return full to null
        val small=if(factor>=1f) full.copy(Bitmap.Config.ARGB_8888,false)
            else Bitmap.createScaledBitmap(full,max(1,(full.width*factor).toInt()),max(1,(full.height*factor).toInt()),true)
        if(!keepSource)full.recycle()
        return small to full.takeIf { keepSource }
    }

    private fun detachReader(){
        val old=reader ?: return
        reader=null
        runCatching { display?.surface=null }
        imageHandler.post { old.close() }
    }

    private fun retryCapture(){
        main.removeCallbacks(timeout)
        detachReader()
        when(recovery.missed(continuous)){
            FrameRecovery.Outcome.RETRY -> main.postDelayed(arm,120)
            FrameRecovery.Outcome.WAIT_FOR_SCREEN -> {
                busy=false
                showBubble()
                if(lastError==null){
                    val message="화면을 기다리고 있습니다. 화면 공유 상태를 확인하세요."
                    lastError=message
                    toast(message)
                }
                main.postDelayed(repeat,2500)
            }
            FrameRecovery.Outcome.FAIL -> finishFailure("화면을 가져오지 못했습니다. 캡처 권한과 보안 화면 여부를 확인하세요.")
        }
    }

    private fun observe(sample:ScreenSample){
        val monitor=watch ?: return
        val now=SystemClock.elapsedRealtime()
        val changed=if(monitor.presenting(now)) {
            val button=bubble?.takeIf { it.isShown }?.let { view ->
                val pos=IntArray(2)
                view.getLocationOnScreen(pos)
                PixelRegion(pos[0]-8,pos[1]-8,pos[0]+view.width+8,pos[1]+view.height+8)
            }
            val painted=if(whiteLabels.isEmpty())resultView?.drawnRegions().orEmpty()
                else whiteLabels.map { label ->
                    val box=label.bounds
                    val xy=intArrayOf(box.left,box.top)
                    if(label.isLaidOut)label.getLocationOnScreen(xy)
                    PixelRegion(xy[0]-3,xy[1]-3,xy[0]+box.width+3,xy[1]+box.height+3)
                }
            monitor.changed(sample,now,painted,button)
        } else monitor.changed(sample,now)
        if(changed)queueRefresh()
    }

    private fun queueRefresh(){
        if(!continuous || stopped)return
        if(!refreshing){
            refreshing=true
            main.removeCallbacks(showProgress)
            // Invalidate the OCR callback without discarding the reader tracking the scroll.
            engine.cancelPending()
            busy=false
            processingFrame=false
            removeResults()
            showBubble()
        }
        main.removeCallbacks(repeat)
        main.postDelayed(repeat,refreshDelay.next(SystemClock.elapsedRealtime()))
    }

    private fun resize(width: Int,height: Int) {
        if(width==captureWidth && height==captureHeight) return
        val hadArea=selected!=null || selectionView!=null
        val resumeAll=session.repeatAfterResize(automatic,hadArea)
        val resumeContinuous=continuous && resumeAll
        val originalStart=startedAt
        // Once process() consumes the gesture, a retry could become a full-screen scan.
        val retryFirst=session.retryBeforeRecognition(busy,processingFrame,hadArea) && previousPixels==null
        val cancelledScan=busy && processingFrame && !automatic
        val oldDrop=drop
        val oldCopy=copying
        val oldAsk=asking
        pauseCapture(true)
        selected=null
        automatic=resumeAll
        continuous=resumeContinuous
        if(resumeAll && !continuous && originalStart!=0L){
            startedAt=originalStart
            main.postDelayed(autoStop,autoRemaining(startedAt,SystemClock.elapsedRealtime(),prefs.getInt("globalMinutes",30)))
        }
        if(hadArea)toast("화면 크기가 바뀌어 영역 번역을 중지했습니다. 영역을 다시 선택해 주세요.")
        else if(cancelledScan)toast("화면 크기가 바뀌어 인식을 중지했습니다. 다시 시도해 주세요.")
        removeResults();removeSelection()
        captureWidth=width;captureHeight=height
        try {
            display?.resize(width,height,resources.displayMetrics.densityDpi)
            bubbleParams?.let { p->p.x=p.x.coerceIn(0,max(0,width-p.width));p.y=p.y.coerceIn(0,max(0,height-p.height));bubble?.let { windows.updateViewLayout(it,p) } }
            if(retryFirst || continuous){
                drop=oldDrop;copying=oldCopy;asking=oldAsk
                requestCapture()
            }else{showBubble();scheduleNext()}
        } catch(e: Exception) { toast("화면 크기가 변경되었습니다. 화면 번역을 다시 시작하세요.");stopSelf() }
    }
    override fun onConfigurationChanged(config: Configuration) { super.onConfigurationChanged(config); if(projection==null){val size=displaySize();captureWidth=size.first;captureHeight=size.second} else if(Build.VERSION.SDK_INT<34) displaySize().let { resize(it.first,it.second) } }
    private fun dp(value: Int)=(value*resources.displayMetrics.density).toInt()
    private fun params(width: Int,height: Int,touchable: Boolean=true)=WindowManager.LayoutParams(width,height,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if(touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),PixelFormat.TRANSLUCENT).apply {
        gravity=Gravity.TOP or Gravity.LEFT
        // Android 12+ blocks touches through an untrusted overlay above the obscuring limit.
        if(!touchable) alpha=if(Build.VERSION.SDK_INT>=31) min(0.75f,getSystemService(android.hardware.input.InputManager::class.java).maximumObscuringOpacityForTouch) else 0.75f
        if(Build.VERSION.SDK_INT>=28) layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    private fun showBubble() {
        if(stopped || awaiting || hidden) return
        bubble?.let {
            it.visibility=View.VISIBLE
            it.text=if(continuous) "Ⅱ" else if(busy) "…" else ""
            it.contentDescription=if(continuous)"전체 번역 중 · 눌러서 일시정지" else if(busy)"번역 중 · 눌러서 취소" else "화면 번역 플로팅 버튼"
            reveal()
            return
        }
        val size=dp(prefs.getInt("bubbleSize",56).coerceIn(40,88))
        val view=TextView(this).apply {
            text=if(continuous)"Ⅱ" else "";textSize=23f;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
            background=bubbleArt(this@CaptureService)
            alpha=prefs.getInt("bubbleAlpha",90).coerceIn(25,100)/100f;contentDescription=if(continuous)"전체 번역 중 · 눌러서 일시정지" else "화면 번역 플로팅 버튼"
        }
        val p=params(size,size).apply { x=prefs.getInt("bubbleX",captureWidth-size).coerceIn(0,max(0,captureWidth-size));y=prefs.getInt("bubbleY",dp(270)).coerceIn(0,max(0,captureHeight-size)) }
        val gestures=GestureDetector(this,object: GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent)=true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if(continuous || busy)pauseCapture(true) else action(prefs.getInt("tap",2))
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { action(prefs.getInt("double",9));return true }
            override fun onLongPress(e: MotionEvent) { action(prefs.getInt("long",8)) }
        })
        var downX=0f;var downY=0f;var initialX=0;var initialY=0;var dragging=false
        view.setOnTouchListener { _,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN->{reveal(false);downX=event.rawX;downY=event.rawY;initialX=p.x;initialY=p.y;dragging=false}
                MotionEvent.ACTION_MOVE->{
                    val dx=event.rawX-downX;val dy=event.rawY-downY
                    if(abs(dx)+abs(dy)>dp(8)) dragging=true
                    if(dragging) { p.x=(initialX+dx.toInt()).coerceIn(0,max(0,captureWidth-size));p.y=(initialY+dy.toInt()).coerceIn(0,max(0,captureHeight-size));windows.updateViewLayout(view,p) }
                }
                MotionEvent.ACTION_UP->if(dragging) {
                    val center=Point(p.x+size/2,p.y+size/2)
                    val right=max(0,captureWidth-size)
                    p.x=when(prefs.getInt("edge",0)){1->0;2->right;else->if(center.x<captureWidth/2)0 else right}
                    if(prefs.getBoolean("fixedPoint",false)&&center.x in size..right){p.x=initialX;p.y=initialY}
                    windows.updateViewLayout(view,p)
                    prefs.edit().putInt("bubbleX",p.x).putInt("bubbleY",p.y).apply()
                    if(prefs.getBoolean("dragTranslate",true) && center.x in size..right){
                        pauseCapture(false)
                        selected=null;drop=center;requestCapture()
                    }
                }
            }
            if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL)reveal()
            if(dragging) { val cancel=MotionEvent.obtain(event);cancel.action=MotionEvent.ACTION_CANCEL;gestures.onTouchEvent(cancel);cancel.recycle() }
            else gestures.onTouchEvent(event)
            true
        }
        bubble=view;bubbleParams=p
        updatePoint();reveal()
        try { windows.addView(view,p); if(Build.VERSION.SDK_INT>=29)view.systemGestureExclusionRects=listOf(Rect(0,0,size,size)) } catch(_: Exception) { bubble=null;stopSelf() }
    }
    private fun updatePoint(){
        val view=bubble ?: return
        if(prefs.getBoolean("wordPoint",false)){
            view.background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(0xff10b981.toInt());setStroke(dp(2),Color.WHITE)}
            val icon=getDrawable(R.drawable.nav_word)!!.mutate()
            icon.setTint(Color.WHITE);icon.setBounds(0,0,dp(25),dp(25))
            view.setCompoundDrawables(null,icon,null,null);view.setPadding(0,((bubbleParams?.height ?: dp(56))-dp(25))/2,0,0)
        }else{
            view.setCompoundDrawables(null,null,null,null);view.setPadding(0,0,0,0)
            view.background=bubbleArt(this)
        }
    }
    private fun toggleWord(){
        pauseCapture(true)
        val enabled=!prefs.getBoolean("wordPoint",false)
        prefs.edit().putBoolean("wordPoint",enabled).putInt("displayMode",if(enabled)2 else 0).apply();setRunning(true)
        updatePoint();toast(if(enabled)"단어 위에 버블을 놓으세요" else "문장 번역 모드")
    }
    private fun selectArea(repeatSelection: Boolean = false) {
        if(stopped || awaiting) return
        // The home shortcut can switch modes without first opening the floating menu.
        pauseCapture(false)
        selected=null
        val view=SelectionView(this) { region ->
            selected=region;removeSelection();showBubble()
            if(region!=null) { automatic=repeatSelection;requestCapture() }
        }
        selectionView=view;windows.addView(view,params(-1,-1))
    }
    private fun chatPanel(){
        pauseCapture(true)
        val panel=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(18),dp(12),dp(18),dp(12))
            background=GradientDrawable().apply{cornerRadius=dp(20).toFloat();setColor(Color.WHITE)}
        }
        val entry=EditText(this).apply{
            hint="번역할 대화 입력";setHintTextColor(Color.DKGRAY);setTextColor(Color.BLACK);maxLines=5
            setBackgroundColor(0xffeff9f5.toInt())
            setPadding(dp(12),dp(12),dp(12),dp(12))
        }
        val output=TextView(this).apply{setTextColor(Color.rgb(0,91,69));textSize=17f;maxLines=6;setTextIsSelectable(true)}
        val actions=LinearLayout(this)
        val bar=LinearLayout(this)
        val lang=prefs.getString("target","ko")!!
        val source=prefs.getString("source","auto")!!
        var reverse=false
        val direction=Button(this).apply{
            setTextColor(Color.BLACK);background=null
            text="채팅 번역   $source → $lang"
            setOnClickListener{
                if(source=="auto"){toast("언어 전환은 홈에서 원본 언어를 지정한 뒤 사용할 수 있습니다.");return@setOnClickListener}
                reverse=!reverse;text=if(reverse)"채팅 번역   $lang → $source" else "채팅 번역   $source → $lang"
            }
        }
        bar.addView(direction,LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply{text="닫기";setTextColor(Color.BLACK);background=null;setOnClickListener{pauseCapture(true)}})
        panel.addView(bar);panel.addView(entry);panel.addView(output);panel.addView(actions)
        val copy=Button(this).apply{
            text="복사";isEnabled=false;setOnClickListener{
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("번역",output.text));pauseCapture(true)
            }
        }
        val run=Button(this).apply{
            text="번역";setOnClickListener {
                val body=entry.text.toString().trim()
                if(body.isNotEmpty()){
                    isEnabled=false;copy.isEnabled=false;direction.isEnabled=false;entry.isEnabled=false
                    val requested=profile()
                    activeProfile=requested
                    output.text="${ModelStore.label(this@CaptureService)} 번역 중…"
                    fun display(result:String,ok:Boolean){
                        if(menuView!==panel || stopped)return
                        if(requested!=profile()){invalidateTranslation();return}
                        output.text=result;copy.isEnabled=ok;isEnabled=true;direction.isEnabled=true;entry.isEnabled=true
                    }
                    engine.translate(body,if(reverse) lang else source,if(reverse) source else lang,{display(it,true)},{display(it,false)})
                }
            }
        }
        listOf(run,copy).forEach{actions.addView(it,LinearLayout.LayoutParams(0,-2,1f))}
        val p=params(min(dp(345),captureWidth-dp(16)),-2).apply{
            flags=0;gravity=Gravity.CENTER
            @Suppress("DEPRECATION")
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        menuView=panel;windows.addView(panel,p)
    }

    private fun showMenu() {
        if(stopped)return
        pauseCapture(true,clearResults=continuous)
        val menu=FloatingMenu(this){index->
            removeMenu()
            if(index!=-1 && index!=4)removeResults()
            action(index)
        }
        menuView=menu
        windows.addView(menu,params(-1,-1))
    }

    private fun requestCapture(afterConsent:Boolean=false) {
        if(busy || stopped || awaiting)return
        if(projection==null){
            val key=consent.begin()?:return
            bubble?.visibility=View.GONE
            try {
                startActivity(Intent(this,CaptureConsentActivity::class.java).putExtra("request",key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch(_:Exception) {
                consent.cancel()
                pauseCapture(true)
                toast("앱을 열고 다시 시도하세요.")
            }
            return
        }
        if(automatic && !continuous && startedAt==0L){
            startedAt=SystemClock.elapsedRealtime()
            changedAt=startedAt
            val minutes=if(selected==null)prefs.getInt("globalMinutes",30) else prefs.getInt("areaMinutes",30)
            if(minutes>0)main.postDelayed(autoStop,minutes*60000L)
        }
        processingFrame=false
        main.removeCallbacks(showProgress)
        busy=true;main.removeCallbacks(repeat);removeResults();removeMenu();bubble?.visibility=View.GONE
        session.invalidate()
        detachReader()
        watch=null
        refreshing=false
        refreshDelay.reset()
        recovery.begin()
        main.removeCallbacks(arm)
        main.postDelayed(arm,if(afterConsent) 400L else if(continuous) 95L else 150L)
    }
    private fun profile(): CaptureProfile {
        val source=prefs.getString("source","auto")!!
        val manga=prefs.getBoolean("mangaMode",true)
        val script=prefs.getString("script","multi")!!
        return CaptureProfile(
            source,prefs.getString("target","ko")!!,
            if(manga && source=="ja" && script=="multi")"ja" else script,
            prefs.getBoolean("smartLanguage",false),prefs.getBoolean("enhance",false),
            manga,prefs.getBoolean("wordPoint",false),engine.signature()
        )
    }
    private fun cancelFrame() {
        session.invalidate()
        engine.cancelPending()
        main.removeCallbacks(arm)
        recovery.cancel()
        detachReader()
        watch=null;refreshing=false;refreshDelay.reset()
        busy=false;processingFrame=false
        activeProfile=null;previousPixels=null;previousPage=null
        fullRegions=emptyList()
        main.removeCallbacks(showProgress);main.removeCallbacks(repeat);main.removeCallbacks(timeout)
        subtitles.reset()
    }
    private fun invalidateTranslation() {
        // Never turn an interrupted gesture into a full-screen request.
        lastSaved=""
        if(automatic){
            cancelFrame()
            removeResults()
            // Retain the selected area and the original automatic stop deadline.
            showBubble();scheduleNext()
        }else{
            val interrupted=busy || menuView!=null
            pauseCapture(true)
            if(interrupted)toast("번역 설정이 변경되었습니다. 다시 시도해 주세요.")
        }
    }
    private fun pauseCapture(show: Boolean, clearResults: Boolean = true) {
        consent.cancel()
        cancelFrame()
        asking=false;startedAt=0L;main.removeCallbacks(autoStop)
        drop=null;copying=false;automatic=false;continuous=false;lastError=null
        lastSaved=""
        if(clearResults) removeResults()
        removeSelection();removeMenu()
        if(show) showBubble() else bubble?.visibility=View.GONE
    }
    private fun process(bitmap: Bitmap) {
        processingFrame=true
        main.removeCallbacks(timeout)
        val token=session.current()
        val region=selected?.let { CaptureGeometry.scale(it,captureWidth,captureHeight,bitmap.width,bitmap.height) }
        if(region!=null && (region.width<=0 || region.height<=0)){
            bitmap.recycle();pauseCapture(true);toast("영역을 다시 선택해 주세요.");return
        }
        val requested=profile()
        activeProfile=requested
        val source=requested.source
        val target=requested.target
        val script=requested.script
        // Settings can change on a worker before Android delivers the preferences listener.
        fun current(): Boolean {
            if(stopped || refreshing || !session.accepts(token))return false
            if(requested==profile())return true
            invalidateTranslation()
            return false
        }
        fun fail(reason:String){if(current())finishFailure(reason)}
        val point=drop;drop=null
        val copyMode=copying;copying=false
        val ask=asking;asking=false
        val localAi=ModelStore.selected(this)!=null
        if(localAi && !continuous && !ask && !copyMode)main.postDelayed(showProgress,700)
        if(ask || copyMode || point!=null){
            val word=point!=null && requested.words
            val width=bitmap.width;val height=bitmap.height
            engine.scan(bitmap,script,word,{raw->
                val sample=point?.let { p ->
                    bitmap.getPixel((p.x.toLong()*width/captureWidth).toInt().coerceIn(0,width-1),
                        (p.y.toLong()*height/captureHeight).toInt().coerceIn(0,height-1))
                }
                bitmap.recycle()
                if(!current())return@scan
                if(raw.isEmpty()){fail("인식된 글자가 없습니다.");return@scan}
                if(ask){
                    busy=false
                    val panel=ScreenQuestion(this)
                    question=panel
                    panel.show(raw.joinToString("\n"){it.original}) { question=null;showBubble() }
                }else if(point==null){
                    present(raw,width,height,FloatingTools.Mode.COPY,source,target)
                }else{
                    val x=point.x.toFloat()*width/captureWidth
                    val y=point.y.toFloat()*height/captureHeight
                    val boxes=raw.map { b -> b.bounds.let { PixelRegion(it.left,it.top,it.right,it.bottom) } }
                    val nearest=CaptureGeometry.nearest(boxes,x,y,dp(12)*width.toFloat()/captureWidth)
                    if(nearest==null){
                        fail("놓은 위치에 글자가 없습니다.")
                        return@scan
                    }
                    val best=raw[nearest]
                    fun translatePoint(language:String){
                        if(!current())return
                        engine.translatePoint(best,if(word)emptyList() else raw,language,target,{meaning->
                            if(!current())return@translatePoint
                            val block=best.copy(translated=meaning)
                            present(listOf(block),width,height,if(word)FloatingTools.Mode.WORD else FloatingTools.Mode.PHRASE,language,target,sample)
                            autoSpeak(meaning,target)
                            if(prefs.getBoolean("saveHistory",true))record(block,language,target,false)
                        },::fail)
                    }
                    if(source=="auto" && word && !localAi){
                        val row=raw.filter{it.bounds.centerY() in best.bounds.top..best.bounds.bottom}
                            .sortedBy{it.bounds.left}.joinToString(" "){it.original}
                        engine.sourceLanguage(row,::translatePoint,::fail)
                    } else translatePoint(source)
                }
            },::fail,trustedOnly=point!=null && !word)
            return
        }
        val previous=previousPixels
        imageHandler.post {
            val bounds=region ?: PixelRegion(0,0,bitmap.width,bitmap.height)
            val buffer=IntArray(bounds.width*bounds.height)
            bitmap.getPixels(buffer,0,bounds.width,bounds.left,bounds.top,bounds.width,bounds.height)
            val pixels=CapturePixels(requested,bounds,buffer)
            val unchanged=previous?.matches(pixels)==true
            main.post result@ {
                if(!current()) { bitmap.recycle();return@result }
                val cached=previousPage
                if(unchanged && cached!=null) {
                    fullRegions=cached.regions
                    displayResults(cached.blocks,bitmap.width,bitmap.height)
                    bitmap.recycle();return@result
                }
                val clipped=if(region!=null) Bitmap.createBitmap(bitmap,region.left,region.top,region.width,region.height) else bitmap
                val fullWidth=bitmap.width;val fullHeight=bitmap.height
                if(clipped!==bitmap)bitmap.recycle()
                fun visible(blocks: List<TranslationBlock>) =
                    blocks.filter { it.original.trim()!=it.translated.trim() }.map {
                        if(region==null)it else it.copy(bounds=Rect(it.bounds).apply { offset(region.left,region.top) })
                    }
                fun complete(blocks: List<TranslationBlock>){
                    clipped.recycle()
                    if(!current())return
                    val positioned=visible(blocks)
                    previousPixels=pixels
                    previousPage=PageResult(positioned,if(region==null)fullRegions else emptyList())
                    changedAt=SystemClock.elapsedRealtime()
                    if(!automatic)autoSpeak(positioned.joinToString(" "){it.translated},target)
                    displayResults(positioned,fullWidth,fullHeight)
                    val text=positioned.joinToString("\n") { it.original }
                    if(text.isNotBlank() && text!=lastSaved && prefs.getBoolean("saveHistory",true) && (!automatic || region==null || prefs.getBoolean("areaHistory",true))) {
                        lastSaved=text;imageHandler.post { HistoryStore(this).use { store -> store.add(text,positioned.joinToString("\n") { it.translated },source,target) } }
                    }
                }
                if(region==null){
                    engine.recognizeFull(clipped,script,source,target,{ partial ->
                        if(current() && continuous)renderLive(visible(partial),fullWidth,fullHeight,pixels)
                    },::complete,::fail,screenContent(fullWidth,fullHeight)) { regions ->
                        if(current())fullRegions=regions
                    }
                }else engine.recognize(clipped,script,source,target,::complete,::fail)
            }
        }
    }

    private fun screenContent(width:Int,height:Int):PixelRegion? {
        if(Build.VERSION.SDK_INT<30 || prefs.getBoolean("singleApp",false))return null
        val metrics=windows.currentWindowMetrics
        if(metrics.bounds.width()!=captureWidth || metrics.bounds.height()!=captureHeight)return null
        val bars=metrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
        return CaptureGeometry.scale(PixelRegion(bars.left,bars.top,captureWidth-bars.right,captureHeight-bars.bottom),
            captureWidth,captureHeight,width,height)
    }

    private fun record(block:TranslationBlock,from:String,to:String,favorite:Boolean){
        imageHandler.post{
            val saved=runCatching{ HistoryStore(this).use{it.add(block.original,block.translated,from,to,favorite)} }.isSuccess
            if(favorite)main.post{if(!stopped)toast(if(saved)"단어장에 저장했습니다." else "저장 실패")}
        }
    }
    private fun present(blocks:List<TranslationBlock>,width:Int,height:Int,mode:FloatingTools.Mode,source:String,target:String,sample:Int?=null){
        busy=false
        val view=FloatingTools(this,blocks,captureWidth,captureHeight,width,height,mode,
            close={pauseCapture(true)},
            copy={v->if(v.isNotBlank()){
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("텍스트",v))
                toast("복사했습니다.")
            }else toast("먼저 글자를 선택하세요.")},
            speak={v->
                val revision=++speechRevision
                val owner=tools
                speech?.stop()
                fun read(lang:String){
                    if(stopped || owner==null || owner!==tools || revision!=speechRevision)return
                    if(!canSpeak || (speech?.setLanguage(java.util.Locale.forLanguageTag(lang)) ?: -1)<0)toast("이 언어의 음성을 확인하세요.")
                    else speech?.speak(v,android.speech.tts.TextToSpeech.QUEUE_FLUSH,null,"selection")
                }
                if(v.isNotBlank())if(source=="auto")engine.sourceLanguage(v,::read){
                    if(!stopped && owner===tools && revision==speechRevision)toast(it)
                } else read(source)
            },
            save={record(it,source,target,true)},
            translate={v,show->engine.translate(v,source,target,show,show)},sample=sample)
        tools=view
        windows.addView(view,params(-1,-1))
        showBubble()
    }
    private fun autoSpeak(value:String,target:String){
        if(value.isBlank()||!canSpeak||!prefs.getBoolean("autoTts",false))return
        val tts=speech?:return
        if(tts.setLanguage(java.util.Locale.forLanguageTag(target))>=0)
            tts.speak(value.take(android.speech.tts.TextToSpeech.getMaxSpeechInputLength()),android.speech.tts.TextToSpeech.QUEUE_FLUSH,null,"translation")
    }
    // A full-display opaque window would block scrolling. Use a white surface only
    // where a translated block is drawn. A tap briefly uncovers the original controls.
    private fun showWhiteLabels(blocks:List<TranslationBlock>,width:Int,height:Int,style:FullOverlayStyle) {
        val first=whiteLabels.size
        if(first>=blocks.size)return
        watch?.present(SystemClock.elapsedRealtime(),first,blocks.size)
        try {
            for(index in first until blocks.size){
                val label=WhiteLabel(this,blocks[index],width,height,captureWidth,captureHeight,style,fullRegions)
                val box=label.bounds
                val p=params(box.width,box.height).apply{
                    x=box.left
                    y=box.top
                    flags=flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    if(Build.VERSION.SDK_INT>=30)setFitInsetsTypes(0)
                }
                label.setOnClickListener {
                    if(!stopped && continuous && label in whiteLabels){
                        cancelFrame()
                        removeResults()
                        showBubble()
                        main.postDelayed(repeat,1800)
                    }
                }
                windows.addView(label,p)
                whiteLabels.add(label)
            }
            // Keep the pause button reachable even if it lies over an OCR block.
            val point=bubbleParams
            val button=bubble
            if(point!=null && button!=null && button.isShown && whiteLabels.drop(first).any {
                val box=it.bounds
                point.x<box.right && point.x+point.width>box.left &&
                    point.y<box.bottom && point.y+point.height>box.top
            }){
                watch?.presentBubble(SystemClock.elapsedRealtime())
                remove(button)
                windows.addView(button,point)
            }
        } catch(_:RuntimeException){
            pauseCapture(true)
            toast("흰색 번역창을 표시할 수 없습니다. 전체 번역 설정에서 순백색 배경을 꺼 주세요.")
        }
    }

    private fun renderLive(blocks:List<TranslationBlock>, width:Int, height:Int, pixels:CapturePixels?) {
        if(blocks.isEmpty())return
        val style=FullOverlayStyle(this)
        if(style.white){
            showWhiteLabels(blocks,width,height,style)
            return
        }
        val existing=resultView
        if(existing?.blocks==blocks)return
        val view=existing ?: ResultOverlayView(this,captureWidth,captureHeight,fullScreen=true)
        val now=SystemClock.elapsedRealtime()
        val previousCount=view.blocks.size
        view.imageWidth=width
        view.imageHeight=height
        view.samples=blocks.map { pixels?.sample(it.bounds.left,it.bounds.top) }
        view.blocks=blocks
        watch?.present(now,previousCount,blocks.size)
        if(existing==null){
            val layout=params(-1,-1,false)
            if(Build.VERSION.SDK_INT>=31){
                val allowed=getSystemService(android.hardware.input.InputManager::class.java).maximumObscuringOpacityForTouch
                layout.alpha=min(0.8f,allowed)
            }
            view.setCoverSource(coverSource,layout.alpha)
            resultView=view
            windows.addView(view,layout)
        }else view.invalidate()
    }

    private fun displayResults(blocks: List<TranslationBlock>,width: Int,height: Int) {
        busy=false
        processingFrame=false
        lastError=null
        if(continuous){
            if(blocks.isEmpty())coverSource=null
            renderLive(blocks,width,height,previousPixels)
            showBubble()
            return
        }
        if(automatic && selected!=null && subtitles.hide(blocks.joinToString("\n"){it.original},SystemClock.elapsedRealtime(),prefs.getInt("areaHideSeconds",5))){
            showBubble();scheduleNext();return
        }
        if(blocks.isEmpty()) { if(!automatic) toast("번역할 다른 언어를 찾지 못했습니다. OCR 설정을 확인하세요.") }
        else {
            val view=ResultOverlayView(this,captureWidth,captureHeight,fullScreen=selected==null).apply { this.blocks=blocks;imageWidth=width;imageHeight=height
                val autoArea=automatic && selected!=null
                samples=blocks.map{b->previousPixels?.sample(b.bounds.left,b.bounds.top)}
                if(automatic && !continuous && selected==null)alpha=prefs.getInt("globalOpacity",100).coerceIn(10,100)/100f
                if(autoArea && !prefs.getBoolean("areaHideRect",false))outline=selected
                if(automatic && !continuous && !autoArea && prefs.getBoolean("globalFlash",true) && SystemClock.elapsedRealtime()-changedAt<250)flash()
            }
            if(!automatic){
                val gestures=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
                    override fun onDown(e:MotionEvent)=true
                    override fun onSingleTapUp(e:MotionEvent):Boolean{
                        val current=view.blockAt(e.x,e.y)
                        if(current==null){
                            if(prefs.getBoolean("fullBlankClose",false)||prefs.getBoolean("fullHideClose",false))removeResults()
                        }
                        else {view.original=!view.original;view.invalidate()}
                        return true
                    }
                    override fun onLongPress(e:MotionEvent){
                        val current=view.blockAt(e.x,e.y)?:return
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("번역",current.translated))
                        toast("번역문을 복사했습니다.")
                    }
                    override fun onFling(first:MotionEvent?,last:MotionEvent,dx:Float,dy:Float):Boolean{
                        if(dy < -dp(300) && prefs.getBoolean("fullSwipe",false)){removeResults();return true};return false
                    }
                })
                view.setOnTouchListener{_,event->gestures.onTouchEvent(event)}
                if(!prefs.getBoolean("resultHelp",false)){
                    toast("번역문 탭: 원문 · 길게: 복사")
                    prefs.edit().putBoolean("resultHelp",true).apply()
                }
            }
            resultView=view;windows.addView(view,params(-1,-1,!automatic))
            if(!automatic){
                val bar=LinearLayout(this)
                fun control(name:String,label:String,run:()->Unit){
                    bar.addView(TextView(this).apply{
                        text=label;textSize=21f;contentDescription=name;gravity=Gravity.CENTER
                        setTextColor(Color.WHITE);setBackgroundColor(0xc02a2623.toInt())
                        setOnClickListener{run()}
                    },dp(46),dp(46))
                }
                if(!prefs.getBoolean("fullHideSettings",false))control("설정","⚙"){removeResults();openPage("FULL")}
                if(!prefs.getBoolean("fullHideClose",false))control("닫기","×"){removeResults()}
                if(bar.childCount>0){
                    controls=bar
                    windows.addView(bar,params(-2,-2).apply{gravity=Gravity.TOP or Gravity.END;y=dp(55);x=dp(10)})
                }
            }
            bubble?.let{b->bubbleParams?.let{bp->remove(b);windows.addView(b,bp)}}
        }
        showBubble();scheduleNext()
    }
    private fun scheduleNext() {
        main.removeCallbacks(repeat)
        if(!automatic || stopped)return
        if(continuous){
            if(watch==null)main.postDelayed(repeat,320)
        }else main.postDelayed(repeat,prefs.getInt("interval",3).coerceIn(2,15)*1000L)
    }
    private fun finishFailure(message: String) {
        if(continuous && watch!=null){
            // Keep valid rows. Clearing them here would look like another page change.
            if(resultView==null)coverSource=null
            busy=false
            processingFrame=false
            showBubble()
            if(message!=lastError)toast(message)
            lastError=message
            return
        }
        val repeating=automatic
        pauseCapture(true)
        toast(if(repeating)"자동 번역 중지 · $message" else message)
    }
    private fun toast(message: String) { Toast.makeText(this,message,Toast.LENGTH_LONG).show() }
    private fun remove(view: View?) { if(view!=null) try { windows.removeView(view) } catch(_: IllegalArgumentException) { android.util.Log.d("ScreenTranslator","Overlay already detached") } }
    private fun removeResults() {
        coverSource=null
        whiteLabels.forEach { remove(it) }
        whiteLabels.clear()
        question?.close();question=null;remove(controls);controls=null
        remove(resultView);resultView=null;remove(tools);tools=null
        speechRevision++;speech?.stop()
    }
    private fun removeSelection() { remove(selectionView);selectionView=null }
    private fun removeMenu() { remove(menuView);menuView=null }
    private fun stopTranslation() {
        if(stopped)return
        // stopSelf() can return before onDestroy. Reject queued frames immediately.
        stopped=true
        pauseCapture(false)
        stopSelf()
    }
    override fun onDestroy() {
        stopped=true;consent.cancel();setRunning(false);watch=null;session.invalidate();main.removeCallbacksAndMessages(null)
        prefs.unregisterOnSharedPreferenceChangeListener(settingsChanged)
        engine.cancelPending()
        speech?.shutdown();speech=null
        getSystemService(android.hardware.SensorManager::class.java).unregisterListener(this)
        unregisterReceiver(screenOff);removeResults();removeSelection();removeMenu();remove(bubble);bubble=null
        display?.release();display=null
        projection?.unregisterCallback(projectionCallback);projection?.stop();projection=null
        val old=reader;reader=null;imageHandler.post { old?.close();worker.quitSafely() }
        previousPixels=null;previousPage=null;engine.close();stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
