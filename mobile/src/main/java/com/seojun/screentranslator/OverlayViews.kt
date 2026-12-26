package com.seojun.screentranslator

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

class SelectionView(context: Context,private val selected: (PixelRegion?)->Unit): View(context) {
    private var startX=0f; private var startY=0f; private var endX=0f; private var endY=0f
    private var drawing=false
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0x55203028)
        paint.color=Color.WHITE; paint.textSize=18*resources.displayMetrics.scaledDensity
        canvas.drawText("번역할 영역을 드래그하세요 · 작은 탭으로 취소",20f,70f,paint)
        if(drawing) {
            paint.color=0xff10b981.toInt(); paint.style=Paint.Style.STROKE; paint.strokeWidth=4f
            canvas.drawRect(min(startX,endX),min(startY,endY),max(startX,endX),max(startY,endY),paint)
            paint.style=Paint.Style.FILL
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{ startX=event.x;startY=event.y;endX=startX;endY=startY;drawing=true }
            MotionEvent.ACTION_MOVE->{ endX=event.x;endY=event.y }
            MotionEvent.ACTION_UP->{ performClick(); selected(CaptureGeometry.region(startX,startY,event.x,event.y,width,height)); drawing=false }
            MotionEvent.ACTION_CANCEL->{ drawing=false;selected(null) }
        }
        invalidate();return true
    }
    override fun performClick(): Boolean { super.performClick();return true }
}

class ResultOverlayView(
    context: Context,
    private val captureWidth: Int = 0,
    private val captureHeight: Int = 0
): View(context) {
    private val screenOrigin=IntArray(2)
    var blocks: List<TranslationBlock> = emptyList()
    var imageWidth=1;var imageHeight=1
    var original=false
    var offsetX=0f;var offsetY=0f
    var displayWidth=0f;var displayHeight=0f
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val preferences=context.getSharedPreferences("settings",0)
    private val style=preferences.getInt("resultStyle",0)
    private val fontScale=preferences.getInt("fontScale",100).coerceIn(70,150)/100f
    private val textPaint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color=if(this@ResultOverlayView.style==1 || this@ResultOverlayView.style==3)Color.WHITE else Color.rgb(20,40,30)
        if(this@ResultOverlayView.style==3)setShadowLayer(3f,0f,2f,Color.BLACK)
    }
    private val hitBoxes=mutableListOf<Pair<RectF,TranslationBlock>>()
    fun blockAt(x:Float,y:Float)=hitBoxes.lastOrNull{it.first.contains(x,y)}?.second
    override fun onDraw(canvas: Canvas) {
        hitBoxes.clear()
        // MediaProjection includes the system bars. The overlay window may exclude them.
        // Photo previews supply their own letterboxed image rectangle instead.
        if(captureWidth>0 && captureHeight>0){
            getLocationOnScreen(screenOrigin)
            offsetX=-screenOrigin[0].toFloat()
            offsetY=-screenOrigin[1].toFloat()
            displayWidth=captureWidth.toFloat()
            displayHeight=captureHeight.toFloat()
        }
        val sx=(if(displayWidth>0) displayWidth else width.toFloat())/imageWidth
        val sy=(if(displayHeight>0) displayHeight else height.toFloat())/imageHeight
        for(block in blocks) {
            val r=RectF(offsetX+block.bounds.left*sx,offsetY+block.bounds.top*sy,offsetX+block.bounds.right*sx,offsetY+block.bounds.bottom*sy)
            val text=if(original) block.original else block.translated
            r.inset(-5f,-4f)
            val available=max(46f,r.width()-8)
            r.right=r.left+available+8
            if(r.right>width)r.offset(width-r.right,0f)
            textPaint.textSize=fontScale*(min(18f*resources.displayMetrics.scaledDensity,max(12f*resources.displayMetrics.scaledDensity,r.height()*0.7f)))
            fun wrap()=StaticLayout.Builder.obtain(text,0,text.length,textPaint,available.toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
            var layout=wrap()
            val minSize=9f*resources.displayMetrics.scaledDensity
            fun splitsWord()=(1 until layout.lineCount).any{n->
                val at=layout.getLineStart(n)
                at in 1 until text.length && text[at-1].isLetter() && text[at].isLetter()
            }
            while((layout.height>r.height()+4 || (text.contains(' ') && splitsWord())) && textPaint.textSize>minSize){
                textPaint.textSize*=0.9f;layout=wrap()
            }
            r.bottom=max(r.bottom,r.top+layout.height+8)
            if(r.bottom>height)r.offset(0f,max(-r.top,height-r.bottom))
            hitBoxes.add(r to block)
            paint.color=when(style){1->0xff222929.toInt();2->0xffd8ffef.toInt();3->0xb01b1b1b.toInt();else->Color.WHITE};canvas.drawRoundRect(r,7f,7f,paint)
            canvas.save();canvas.translate(r.left+4,r.centerY()-layout.height/2f);layout.draw(canvas);canvas.restore()
        }
    }
}

class ImageTranslationView(context: Context,private val bitmap: Bitmap,blocks: List<TranslationBlock>): android.widget.FrameLayout(context) {
    private val overlay=ResultOverlayView(context).apply { this.blocks=blocks;imageWidth=bitmap.width;imageHeight=bitmap.height }
    init {
        addView(object: View(context) { private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
            override fun onDraw(canvas: Canvas) {
                val scale=min(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
                val w=bitmap.width*scale;val h=bitmap.height*scale;val x=(width-w)/2;val y=(height-h)/2
                canvas.drawBitmap(bitmap,null,RectF(x,y,x+w,y+h),paint)
                this@ImageTranslationView.overlay.offsetX=x;this@ImageTranslationView.overlay.offsetY=y
                this@ImageTranslationView.overlay.displayWidth=w;this@ImageTranslationView.overlay.displayHeight=h
            }
        },LayoutParams(-1,-1))
        addView(overlay,LayoutParams(-1,-1))
        setOnClickListener { overlay.visibility=if(overlay.visibility==VISIBLE) INVISIBLE else VISIBLE }
        minimumHeight=(400*resources.displayMetrics.density).toInt()
    }
}
