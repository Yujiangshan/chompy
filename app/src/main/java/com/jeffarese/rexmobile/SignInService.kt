package com.jeffarese.rexmobile

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jeffarese.rexmobile.model.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the app awake while the user signs in to Tailscale in the browser. Android freezes an app a few seconds
 * after another covers it, and a frozen one can't see that the sign-in is done, to come back in front. A short
 * service: Android gives it about three minutes. After those, the app catches up once the user comes back to it.
 */
class SignInService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Main thread only. */
    private var waiting: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = (application as RexMobileApp).model
        ServiceCompat.startForeground(
            this, Notifier.SIGNING_IN_ID, model.notifier.signingIn(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0,
        )
        waiting?.cancel()
        waiting = scope.launch {
            model.tailnet.signingIn.first { !it }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Its time is up: Android counts it as a crash if the service stays. */
    override fun onTimeout(startId: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** From the app in front, before the browser opens over it. */
        fun start(context: Context) {
            // Signing in works without it, only the way back is by hand.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, SignInService::class.java)) }
        }
    }
}
