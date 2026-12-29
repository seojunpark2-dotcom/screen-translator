package com.seojun.screentranslator

import kotlin.math.*

data class PixelRegion(val left: Int,val top: Int,val right: Int,val bottom: Int) {
    val width get() = right-left
    val height get() = bottom-top
}
object CaptureGeometry {
    fun nearest(boxes: List<PixelRegion>, x: Float, y: Float, tolerance: Float): Int? {
        var nearest: Int? = null
        var distance = tolerance * tolerance
        for ((index, box) in boxes.withIndex()) {
            val dx = max(0f, max(box.left - x, x - box.right))
            val dy = max(0f, max(box.top - y, y - box.bottom))
            val squared = dx * dx + dy * dy
            if (squared <= distance) {
                nearest = index
                distance = squared
                if (squared == 0f) break
            }
        }
        return nearest
    }

    fun region(x1: Float,y1: Float,x2: Float,y2: Float,width: Int,height: Int): PixelRegion? {
        if(width<=0 || height<=0 || listOf(x1,y1,x2,y2).any { !it.isFinite() }) return null
        val region=PixelRegion(min(x1,x2).toInt().coerceIn(0,width),min(y1,y2).toInt().coerceIn(0,height),max(x1,x2).toInt().coerceIn(0,width),max(y1,y2).toInt().coerceIn(0,height))
        return region.takeIf { it.width>=2 && it.height>=2 }
    }
    fun scale(region: PixelRegion,viewWidth: Int,viewHeight: Int,imageWidth: Int,imageHeight: Int): PixelRegion {
        require(viewWidth>0 && viewHeight>0 && imageWidth>0 && imageHeight>0)
        return PixelRegion((region.left.toLong()*imageWidth/viewWidth).toInt().coerceIn(0,imageWidth),
            (region.top.toLong()*imageHeight/viewHeight).toInt().coerceIn(0,imageHeight),
            ceil(region.right.toDouble()*imageWidth/viewWidth).toInt().coerceIn(0,imageWidth),
            ceil(region.bottom.toDouble()*imageHeight/viewHeight).toInt().coerceIn(0,imageHeight))
    }
}
class TranslationCache(private val capacity: Int) {
    private data class Key(val text: String,val source: String,val target: String,val scene:String)
    private val entries=object: LinkedHashMap<Key,String>(16,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key,String>?) = size>capacity
    }
    @Synchronized fun get(text: String,source: String,target: String,scene:String=""): String? = entries[Key(text,source,target,scene)]
    @Synchronized fun put(text: String,source: String,target: String,result: String,scene:String="") {
        entries[Key(text,source,target,scene)]=result
    }
    @Synchronized fun clear() = entries.clear()
}
