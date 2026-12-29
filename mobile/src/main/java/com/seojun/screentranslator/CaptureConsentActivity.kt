package com.seojun.screentranslator

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/** A single, system-mediated grant for a pending gesture. No reusable capture token. */
class CaptureConsentActivity: Activity() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        if(state!=null)return
        val manager=getSystemService(MediaProjectionManager::class.java)
        val single=getSharedPreferences("settings",0).getBoolean("singleApp",false)
        val prompt=if(Build.VERSION.SDK_INT>=34 && !single)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        startActivityForResult(prompt,1)
    }

    @Deprecated("Platform result")
    override fun onActivityResult(request:Int,result:Int,data:Intent?) {
        super.onActivityResult(request,result,data)
        val key=intent.getStringExtra("request")
        if(request==1 && CaptureService.accepting(key)){
            val service=Intent(this,CaptureService::class.java).putExtra("request",key)
            if(result==RESULT_OK && data!=null)
                startForegroundService(service.putExtra("code",result).putExtra("data",data))
            else startService(service.setAction("cancel"))
        }
        finish()
    }
}
