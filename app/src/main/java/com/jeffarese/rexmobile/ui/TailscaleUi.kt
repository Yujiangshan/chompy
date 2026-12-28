package com.jeffarese.rexmobile.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jeffarese.rexmobile.model.NetworkWatch
import com.jeffarese.rexmobile.model.Tailnet
import com.jeffarese.rexmobile.model.TailnetState
import com.jeffarese.rexmobile.ui.onboarding.TAILSCALE_PACKAGE
import com.jeffarese.rexmobile.ui.onboarding.Tailscale
import com.jeffarese.rexmobile.ui.onboarding.tailscaleState
import kotlinx.coroutines.delay

private const val TAILSCALE_PLAY = "https://play.google.com/store/apps/details?id=com.tailscale.ipn"

/** Whether tailnet addresses go through the app's own node, for what an unreachable host's hint says to check. */
val LocalOwnTailnet = compositionLocalOf { false }

/** The Tailscale app's state, read again when the user comes back and when the phone's network changes. */
@Composable
internal fun rememberTailscaleApp(): Tailscale {
    val context = LocalContext.current
    var app by remember { mutableStateOf(tailscaleState(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { app = tailscaleState(context) }
    DisposableEffect(Unit) {
        val watch = NetworkWatch(context) { app = tailscaleState(context) }
        watch.start()
        onDispose { watch.stop() }
    }
    return app
}

/** The Tailscale app if it is here, or its page on Google Play. */
internal fun openTailscaleApp(context: Context, app: Tailscale) {
    runCatching {
        context.startActivity(
            if (app == Tailscale.MISSING) Intent(Intent.ACTION_VIEW, Uri.parse(TAILSCALE_PLAY))
            else context.packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE),
        )
    }
}

/**
 * Open Tailscale's sign-in page over the app, as a custom tab of the user's own browser, where they may already be
 * signed in: an ordinary browser opens it where there are no custom tabs. It is a sheet that leaves the top of the
 * app in sight, where the browser can: Android freezes an app soon after another covers it, and some phones do so
 * whatever the app runs, so it wouldn't see the sign-in finish.
 */
internal fun openSignInPage(activity: Activity, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        // What makes it a custom tab, as androidx.browser does: a session, even none.
        .putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        .putExtra("androidx.browser.customtabs.extra.INITIAL_ACTIVITY_HEIGHT_PX", activity.resources.displayMetrics.heightPixels * 85 / 100)
    // For a result nobody reads: Chrome makes a sheet only for an app it can tell is asking.
    @Suppress("DEPRECATION")
    runCatching { activity.startActivityForResult(intent, SIGN_IN_PAGE) }
        .onFailure { Toast.makeText(activity, "No browser to sign in with", Toast.LENGTH_LONG).show() }
}

private const val SIGN_IN_PAGE = 0x7a11

/**
 * How this phone reaches the tailnet, and what to do about it: sign in, finish signing in, or nothing. For a card
 * of the welcome's, Hosts' or Settings'. [app] is the Tailscale app, which does as well when it is on.
 */
@Composable
internal fun TailscaleSignIn(tailnet: Tailnet, app: Tailscale) {
    val context = LocalContext.current
    val state by tailnet.state.collectAsState()
    val signingIn by tailnet.signingIn.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val s = state) {
            is TailnetState.On -> Line(
                "Connected to Tailscale", listOfNotNull("Built into Chompy", s.address).joinToString(" · "), Rex.online,
            )
            TailnetState.Starting -> {
                Line(if (signingIn) "Opening Tailscale's sign-in page…" else "Connecting to Tailscale…", null, null)
                if (signingIn) Actions { Quiet("Cancel", tailnet::cancelSignIn) }
            }
            TailnetState.NeedsApproval -> {
                Line(
                    "Waiting for approval",
                    "Your tailnet's admin has to approve this phone. Chompy connects by itself once they do.", Rex.blocked,
                )
                Actions { Quiet("Cancel", tailnet::signOut) }
            }
            is TailnetState.SignIn -> if (signingIn) {
                Line("Finish signing in", "In the browser, with your Mac's Tailscale account. Chompy carries on by itself.", null)
                Actions {
                    Quiet("Open the page again", tailnet::signIn)
                    Quiet("Cancel", tailnet::cancelSignIn, Rex.textDim)
                }
            } else {
                Line("Tailscale needs you to sign in again", "It asks every few months, to be sure it's still you.", Rex.blocked)
                Main("Sign in to Tailscale", tailnet::signIn)
            }
            is TailnetState.Failed -> {
                Line("Tailscale couldn't connect", s.message, Rex.error)
                Actions {
                    Quiet("Try again", tailnet::retry)
                    if (signingIn) Quiet("Cancel", tailnet::cancelSignIn, Rex.textDim)
                }
            }
            TailnetState.Off -> when {
                app == Tailscale.ON -> {
                    Line("The Tailscale app is connected", "Chompy reaches your Macs through it.", Rex.online)
                    if (tailnet.supported) Actions { Quiet("Use Chompy's own instead", tailnet::signIn) }
                }
                tailnet.supported -> {
                    Text(
                        "Sign in with your Mac's Tailscale account. It's built into Chompy: nothing to install, and it works alongside a VPN.",
                        color = Rex.textDim, fontSize = 14.sp, lineHeight = 20.sp,
                    )
                    Main("Sign in to Tailscale", tailnet::signIn)
                    Actions { Quiet(if (app == Tailscale.OFF) "Open the Tailscale app instead" else "Use the Tailscale app instead", { openTailscaleApp(context, app) }, Rex.textDim) }
                }
                else -> {
                    Text(
                        if (app == Tailscale.OFF) "Turn Tailscale on in its app, with your Mac's account."
                        else "Install Tailscale here and sign in with your Mac's account.",
                        color = Rex.textDim, fontSize = 14.sp, lineHeight = 20.sp,
                    )
                    Actions { Quiet(if (app == Tailscale.OFF) "Open Tailscale" else "Get Tailscale", { openTailscaleApp(context, app) }) }
                }
            }
        }
    }
}

/** What is going on: a dot in [color], or a spinner for something under way. */
@Composable
private fun Line(title: String, detail: String?, color: Color?) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (color != null) Box(Modifier.padding(top = 7.dp).size(8.dp).clip(CircleShape).background(color))
        else CircularProgressIndicator(Modifier.padding(top = 4.dp).size(14.dp), strokeWidth = 1.5.dp, color = Rex.textDim)
        Column {
            Text(title, color = Rex.text, fontWeight = FontWeight.Medium)
            detail?.let { Text(it, color = Rex.textDim, fontSize = 13.sp, lineHeight = 18.sp) }
        }
    }
}

@Composable
private fun Main(text: String, onClick: () -> Unit) {
    Button(
        onClick, colors = ButtonDefaults.buttonColors(containerColor = Rex.accent),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(46.dp),
    ) { Text(text, fontSize = 15.sp) }
}

@Composable
private fun Actions(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { content() }

@Composable
private fun Quiet(text: String, onClick: () -> Unit, color: Color = Rex.accent) {
    TextButton(onClick, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(36.dp)) { Text(text, color = color) }
}

/** On Home, only when the node needs the user: its key ran out, or an admin has yet to approve the phone. */
@Composable
internal fun TailnetCard(tailnet: Tailnet) {
    val state by tailnet.state.collectAsState()
    val needsUser = state is TailnetState.SignIn || state is TailnetState.NeedsApproval
    // A node just started may pass through these on its way up.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(needsUser) {
        if (needsUser) delay(1_500)
        shown = needsUser
    }
    AnimatedVisibility(shown, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Box(
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Rex.surface).padding(16.dp),
        ) { TailscaleSignIn(tailnet, Tailscale.OFF) }
    }
}
