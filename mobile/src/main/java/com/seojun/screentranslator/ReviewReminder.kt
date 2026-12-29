package com.seojun.screentranslator

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.TimeUnit

/** Opt-in, inexact daily review check. No word contents appear on the lock screen. */
class ReviewReminder : JobService() {
    companion object {
        private const val JOB = 765
        private const val CHANNEL = "review"
        const val KEY = "dailyReminder"

        fun restore(context: Context): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!context.getSharedPreferences("settings", 0).getBoolean(KEY, false)) {
                scheduler.cancel(JOB)
                context.getSystemService(NotificationManager::class.java).cancel(JOB)
                return true
            }
            if (scheduler.getPendingJob(JOB) != null) return true
            val info = JobInfo.Builder(JOB, ComponentName(context, ReviewReminder::class.java))
                .setPeriodic(TimeUnit.DAYS.toMillis(1)).build()
            return scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
        }
    }

    private var active: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        Thread {
            val due = runCatching {
                val review = getSharedPreferences("review", 0)
                val queue = DailyReview(review, getSharedPreferences("settings", 0).getInt("dailyLimit", 10))
                HistoryStore(this).use { history ->
                    history.readableDatabase.rawQuery("SELECT id FROM history WHERE favorite=1", null).use { cursor ->
                        var found = false
                        while (!found && cursor.moveToNext()) found = queue.take(cursor.getLong(0))
                        found
                    }
                }
            }
            Handler(Looper.getMainLooper()).post {
                if (active !== params) return@post
                active = null
                if (due.getOrDefault(false) && getSharedPreferences("settings", 0).getBoolean(KEY, false)) notifyReview()
                jobFinished(params, due.isFailure)
            }
        }.start()
        return true
    }

    private fun notifyReview() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "매일 복습 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(this, MainActivity::class.java).setAction("translator.REVIEW")
        val open = PendingIntent.getActivity(this, JOB, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(JOB, Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_translate).setContentTitle("단어장")
            .setContentText("오늘 복습할 단어가 있어요.").setAutoCancel(true).setContentIntent(open).build())
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active = null
        return false
    }
}
