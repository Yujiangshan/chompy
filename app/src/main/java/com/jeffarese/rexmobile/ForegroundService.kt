package com.jeffarese.rexmobile

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.os.Build
import androidx.core.app.ServiceCompat

/** Android can withdraw permission to promote the service after accepting the start request. */
internal fun Service.promoteOrStop(startId: Int, id: Int, notification: Notification, type: Int): Boolean {
    try {
        ServiceCompat.startForeground(this, id, notification, type)
        return true
    } catch (error: IllegalStateException) {
        if (Build.VERSION.SDK_INT < 31 || error !is ForegroundServiceStartNotAllowedException) throw error
        // Stop just this start. Leave the user's preference alone so the next foreground visit retries.
        stopSelf(startId)
        return false
    }
}
