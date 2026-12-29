package com.seojun.screentranslator

/** A permission result belongs to one user gesture, even after stopping and restarting. */
internal class PendingCapture {
    private var key:String?=null
    val waiting get()=key!=null
    fun begin():String? {
        if(waiting)return null
        return java.util.UUID.randomUUID().toString().also{key=it}
    }
    fun matches(request:String?)=request!=null && request==key
    fun cancel(){key=null}
    fun accept(request:String?):Boolean{
        if(!matches(request))return false
        cancel()
        return true
    }
}

internal class SubtitleTimer {
    private var previous:String?=null
    private var since=0L
    fun reset(){previous=null}
    fun hide(text:String,now:Long,seconds:Int):Boolean{
        if(previous!=text){previous=text;since=now}
        return seconds>0 && now-since>=seconds*1000L
    }
}

internal fun autoRemaining(start:Long,now:Long,minutes:Int) =
    (minutes*60000L-(now-start)).coerceAtLeast(0L)
