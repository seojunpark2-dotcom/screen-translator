package com.seojun.screentranslator

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import kotlin.math.*

/** One interactive window. Only text explicitly selected for copying leaves this view. */
class FloatingTools(
    context:Context, private val blocks:List<TranslationBlock>,
    private val screenWidth:Int,private val screenHeight:Int,
    private val imageWidth:Int,private val imageHeight:Int,
    private val mode:Mode,
    private val close:()->Unit,private val copy:(String)->Unit,
    private val speak:(String)->Unit,private val save:(TranslationBlock)->Unit,
    private val translate:(String,(String)->Unit)->Unit,
    private val sample: Int? = null
):FrameLayout(context){
    enum class Mode { COPY,WORD,PHRASE }
    private val selected=CopySelection(blocks.map{it.original})
    private val green=Color.rgb(0,137,96)
    private val accent=Color.rgb(16,185,129)
    private val ink=Color.rgb(22,28,27)
    private val panel=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
    private val text=TextView(context)
    private val output=TextView(context)
    private val origin=IntArray(2)
    private val boxes=mutableListOf<RectF>()
    private var revision=0
    private var upper=false
    private val marks=object:View(context){
        val brush=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas){
            getLocationOnScreen(origin)
            val sx=screenWidth.toFloat()/imageWidth
            val sy=screenHeight.toFloat()/imageHeight
            boxes.clear()
            if(mode==Mode.COPY)canvas.drawColor(0x19000000)
            blocks.forEachIndexed{i,b->
                val r=RectF(b.bounds.left*sx,b.bounds.top*sy,b.bounds.right*sx,b.bounds.bottom*sy)
                r.offset(-origin[0].toFloat(),-origin[1].toFloat())
                r.inset(-dp(2).toFloat(),-dp(2).toFloat()); boxes.add(r)
                brush.style=Paint.Style.FILL
                if(mode==Mode.COPY){
                    if(selected.contains(i)){brush.color=0x48ff4444; canvas.drawRect(r,brush)}
                    brush.style=Paint.Style.STROKE
                    brush.strokeWidth=if(selected.contains(i))dp(2).toFloat() else 1.5f
                    brush.color=if(selected.contains(i))Color.RED else 0x99e53737.toInt()
                    canvas.drawRect(r,brush)
                }else{
                    brush.color=0x6610b981;canvas.drawRoundRect(r,dp(5).toFloat(),dp(5).toFloat(),brush)
                    brush.color=accent;brush.style=Paint.Style.STROKE;brush.strokeWidth=dp(2).toFloat()
                    val x=r.centerX().coerceIn(0f,width.toFloat())
                    val y=r.centerY()
                    canvas.drawCircle(x,y,dp(13).toFloat(),brush)
                    canvas.drawLine(x+dp(9),y+dp(9),x+dp(23),y+dp(23),brush)
                }
            }
        }
    }
    private fun dp(v:Int)=(v*resources.displayMetrics.density).roundToInt()
    private fun bg(color:Int,radius:Int=16)=GradientDrawable().apply{
        cornerRadius=dp(radius).toFloat();setColor(color)
    }
    private fun action(label:String,run:()->Unit)=TextView(context).apply{
        text=label; textSize=14f; gravity=Gravity.CENTER;setTextColor(green)
        setPadding(dp(11),0,dp(11),0);minimumHeight=dp(43);isClickable=true
        background=bg(Color.WHITE,22).apply{setStroke(1,0xffd3dfdb.toInt())}
        setOnClickListener{run()}
    }
    private fun row(vararg items:View){
        val line=LinearLayout(context)
        items.forEach{line.addView(it,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(5)})}
        panel.addView(HorizontalScrollView(context).apply{addView(line);isHorizontalScrollBarEnabled=false})
    }
    private fun update(){
        speak("")
        revision++;text.text=selected.text.ifEmpty{"빨간 테두리 안의 글자를 선택하세요"}
        output.text="";output.visibility=GONE;marks.invalidate()
    }
    private fun position(){
        if(width==0||height==0)return
        val margin=dp(10)
        val usable=(height-dp(80)).coerceAtLeast(1)
        panel.measure(MeasureSpec.makeMeasureSpec((width-2*margin).coerceAtLeast(1),MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(usable,MeasureSpec.AT_MOST))
        val top=dp(32)
        val bottom=(height-panel.measuredHeight-dp(28)).coerceAtLeast(top)
        val y=if(mode==Mode.COPY) {if(upper)top else bottom} else{
            val b=blocks.first().bounds
            val before=b.top.toFloat()*screenHeight/imageHeight-origin[1]-panel.measuredHeight-dp(23)
            val after=b.bottom.toFloat()*screenHeight/imageHeight-origin[1]+dp(25)
            (if(before>=top)before else after).toInt().coerceIn(top,bottom)
        }
        panel.translationY=y.toFloat()
    }
    init {
        addView(marks,LayoutParams(-1,-1))
        panel.background=bg(Color.WHITE,18);panel.elevation=dp(8).toFloat();panel.isClickable=true
        panel.setPadding(dp(10),dp(7),dp(10),dp(9))
        text.apply{
            setTextColor(ink);textSize=if(mode==Mode.COPY)16f else 19f
            if(mode!=Mode.COPY)setTypeface(null,Typeface.BOLD)
            if(mode==Mode.PHRASE)gravity=Gravity.CENTER
            setTextIsSelectable(true);setPadding(dp(6),dp(6),dp(6),dp(6))
            maxHeight=dp(120);movementMethod=android.text.method.ScrollingMovementMethod()
        }
        output.apply{
            textSize=16f;setTextColor(ink);setTextIsSelectable(true)
            setPadding(dp(7),dp(5),dp(7),dp(5));background=bg(0xfff2f6f5.toInt(),6)
            maxHeight=dp(110);movementMethod=android.text.method.ScrollingMovementMethod()
        }
        if (mode != Mode.COPY) {
            val style = FullOverlayStyle(context, StyleScope.DRAG)
            val inkPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
            val fill = Paint()
            style.applyTo(inkPaint, fill, sample)
            val translated = if (mode == Mode.WORD) output else text
            translated.apply {
                setTextColor(inkPaint.color)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, inkPaint.textSize)
                typeface = inkPaint.typeface ?: Typeface.DEFAULT
                paint.isFakeBoldText = inkPaint.isFakeBoldText
                paint.isSubpixelText = inkPaint.isSubpixelText
                if (fill.alpha < 128) setShadowLayer(dp(2).toFloat(),0f,1f,FullOverlayStyle.smartColors(inkPaint.color).second)
                val padding = dp(5) + style.padding.roundToInt()
                setPadding(padding,padding,padding,padding)
            }
            if (mode == Mode.PHRASE) {
                panel.background = bg(fill.color,10)
                panel.elevation = 0f
            } else {
                panel.background = bg(Color.TRANSPARENT)
                panel.elevation = 0f
                text.background = bg(Color.WHITE,6)
                output.background = bg(fill.color,6)
            }
        }
        if(mode==Mode.COPY){
            row(action("초기화"){selected.reset();update()},action("전체 선택"){selected.all();update()},
                action("전체 복사"){copy(blocks.joinToString("\n"){it.original})},
                action("닫기",close))
            panel.addView(text);panel.addView(output)
            row(action("복사"){copy(selected.text)},action("번역"){
                val v=selected.text
                if(v.isNotBlank()){
                    val r=++revision
                    output.visibility=VISIBLE;output.text="번역 중…"
                    translate(v){if(r==revision&&isAttachedToWindow){output.text=it;post{position()}}}
                }
            },action("듣기"){speak(selected.text)},action("패널 이동"){upper=!upper;position()})
            update()
        }else{
            val block=blocks.first()
            text.text=if(mode==Mode.WORD)block.original else block.translated
            output.text=if(mode==Mode.WORD)block.translated else block.original
            val showOriginal = context.getSharedPreferences("settings",0).getInt("displayMode",0) == 1
            output.visibility=if(mode==Mode.WORD || showOriginal)VISIBLE else GONE
            panel.addView(text);panel.addView(output)
            row(action("복사"){copy(block.translated)},action("단어장"){save(block)},
                action("듣기"){speak(block.original)},action(if(mode==Mode.WORD)"닫기" else "원문"){
                    if(mode==Mode.WORD)close()
                    else {output.visibility=if(output.visibility==VISIBLE)GONE else VISIBLE;post{position()}}
                })
        }
        addView(panel,LayoutParams(-1,-2).apply{leftMargin=dp(10);rightMargin=dp(10)})
        panel.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->position()}
        marks.setOnTouchListener{_,e->
            if(e.actionMasked==MotionEvent.ACTION_UP){
                if(mode!=Mode.COPY) close()
                else{
                    val i=boxes.indexOfFirst{it.contains(e.x,e.y)}
                    if(i>=0){selected.toggle(i);update()}
                    else {upper=!upper;position()}
                }
            }
            true
        }
    }
}
