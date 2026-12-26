package com.seojun.screentranslator

class CopySelection(private val values:List<String>){
    private val selected=sortedSetOf<Int>()
    val text get()=selected.joinToString("\n"){values[it]}
    fun contains(i:Int)=i in selected
    fun toggle(i:Int){ if(i in values.indices && !selected.add(i)) selected.remove(i) }
    fun reset()=selected.clear()
    fun all(){ selected.addAll(values.indices) }
}

class MotionSequence {
    private var down:Long?=null
    private var near:Long?=null
    fun flip(z:Float,now:Long):Boolean {
        if(z < -7 && down==null) down=now
        if(z < 7)return false
        val start=down ?: return false
        down=null
        return now-start in 240L..3500L
    }
    fun wave(covered:Boolean,now:Long):Boolean{
        if(covered){ if(near==null)near=now;return false }
        val start=near ?: return false
        near=null
        return now-start in 85L..1000L
    }
}

object ReviewTime {
    private val days=intArrayOf(1,3,7,14,30,60)
    fun next(streak:Int,now:Long)=now+days[(streak-1).coerceIn(days.indices)]*86400000L
    fun due(dueAt:Long,now:Long)=dueAt<=now
}
