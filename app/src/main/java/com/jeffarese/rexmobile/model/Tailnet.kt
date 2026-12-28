package com.jeffarese.rexmobile.model

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.jeffarese.rexmobile.rex.RexJson
import com.jeffarese.rexmobile.tailnet.TailnetNative
import com.jeffarese.rexmobile.ui.onboarding.isTailnetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.net.Authenticator
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.concurrent.thread

/** How the app's own Tailscale node is doing. */
sealed interface TailnetState {
    /** Not signed in: tailnet addresses go wherever the phone sends them, such as through the Tailscale app. */
    data object Off : TailnetState
    data object Starting : TailnetState
    /** Someone has to sign in at [url], or, with none, start again to be given one ([Tailnet.signIn] does). */
    data class SignIn(val url: String?) : TailnetState
    /** Signed in, on a tailnet whose admin approves each new device. */
    data object NeedsApproval : TailnetState
    data class On(val address: String?) : TailnetState
    data class Failed(val message: String) : TailnetState
}

/** A running node: tsnet's, or a test's. */
interface TailnetNode {
    /** Its SOCKS5 proxy into the tailnet, on 127.0.0.1, which every app on the phone can reach: hence the password. */
    val proxyPort: Int
    val proxyPassword: String
    /** Tailscale's own account of how it is doing, as JSON. */
    fun status(): String
    fun networkChanged(interfaceName: String, gateway: String)
    fun close()
    /** Gives up its place on the tailnet for good, and closes. */
    fun logout()
}

fun interface TailnetStarter {
    fun start(dir: String, name: String, changed: () -> Unit): TailnetNode
}

/**
 * The app's own place on the user's tailnet: a Tailscale node inside the app (tsnet), so a phone reaches Rex with
 * no Tailscale app and with its one VPN slot free. The user signs in once, in the browser, and it is a device on
 * their tailnet from then on.
 *
 * The app's connections find it through [proxies]: tailnet addresses go through the node while it is joined, and
 * everything else as before. It runs while the app keeps its connections ([start], [stop]), and starts by itself
 * for a connection made while it isn't running, such as Notify when away's.
 */
class Tailnet(
    context: Context,
    private val starter: TailnetStarter = TsnetStarter,
    /** The library is built for Android 10. Older phones use the Tailscale app. */
    val supported: Boolean = Build.VERSION.SDK_INT >= 29,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs = context.getSharedPreferences("tailnet", Context.MODE_PRIVATE)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    /** The node's identity, which is this device's place on the tailnet: never in a backup, to be restored on another. */
    private val dir = File(context.noBackupFilesDir, "tailnet")
    private val name = deviceName(Build.MODEL)

    /** Whether the user has signed in, and not out since, though an admin may have yet to approve the phone. */
    var joined: Boolean
        get() = supported && prefs.getBoolean("joined", false)
        private set(value) = prefs.edit().putBoolean("joined", value).apply()

    private val _state = MutableStateFlow(if (joined) TailnetState.Starting else TailnetState.Off)
    val state: StateFlow<TailnetState> = _state

    private val _signingIn = MutableStateFlow(false)
    /** From [signIn] until it is done or given up. */
    val signingIn: StateFlow<Boolean> = _signingIn

    private val _pages = Channel<String>(Channel.CONFLATED)
    /** Pages to sign in at, each to open once. */
    val pages: Flow<String> = _pages.receiveAsFlow()

    private val _arrivals = Channel<Unit>(Channel.CONFLATED)
    /** Signing in just finished, so the app can come back in front of the browser. */
    val arrivals: Flow<Unit> = _arrivals.receiveAsFlow()

    // The rest changes only on [scope], one thing at a time.
    @Volatile private var node: TailnetNode? = null
    @Volatile private var port = 0
    /** The app has a use for the node, so a network coming back starts one that couldn't. */
    private var wanted = false
    /** [signIn] was asked for, and its page hasn't been opened yet. */
    private var pageWanted = false
    private val changes = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var password = ""

    init {
        if (supported) Authenticator.setDefault(ProxySignIn())
        scope.launch { for (change in changes) refresh() }
    }

    /** Whether tailnet addresses go through the node now, or will once it is up. */
    val carries: Boolean get() = joined && state.value.let { it is TailnetState.On || it is TailnetState.Starting }

    /** Start signing in: [pages] gets the page to do it on. Again, it opens the page again. */
    fun signIn() {
        if (!supported) return
        _signingIn.value = true
        scope.launch {
            wanted = true
            pageWanted = true
            val at = _state.value
            if (at is TailnetState.SignIn && at.url != null && node != null) return@launch openPage(at.url)
            // A node is given a page to sign in at only as it starts.
            stopNode()
            startNode()
        }
    }

    /** Give up signing in. A device that had joined stays on its tailnet's list, to sign in again later. */
    fun cancelSignIn() {
        _signingIn.value = false
        scope.launch {
            pageWanted = false
            if (joined) return@launch
            stopNode()
            dir.deleteRecursively()
            _state.value = TailnetState.Off
        }
    }

    /** End this device's access to the tailnet, and forget its keys. */
    fun signOut() {
        _signingIn.value = false
        scope.launch {
            joined = false
            pageWanted = false
            // Off right away: telling Tailscale takes a moment, and can't be done without a network.
            _state.value = TailnetState.Off
            val leaving = node
            port = 0
            node = null
            unwatchNetwork()
            runCatching { leaving?.logout() }.onFailure { Log.w(TAG, "couldn't tell Tailscale about signing out", it) }
            dir.deleteRecursively()
        }
    }

    /** The app is in use: be on the tailnet, if the user has joined it. */
    fun start() {
        scope.launch {
            wanted = true
            if (joined && node == null) startNode()
        }
    }

    /** Try again after [TailnetState.Failed], from the beginning. */
    fun retry() {
        if (!joined || _signingIn.value) return signIn()
        scope.launch {
            wanted = true
            stopNode()
            startNode()
        }
    }

    /** The app has let its connections go. Not while signing in, when the browser is in front of it. */
    fun stop() {
        scope.launch {
            if (_signingIn.value) return@launch
            wanted = false
            stopNode()
            if (joined) _state.value = TailnetState.Starting
        }
    }

    private fun startNode() {
        _state.value = TailnetState.Starting
        watchNetwork()
        try {
            val started = starter.start(dir.path, name) { changes.trySend(Unit) }
            node = started
            password = started.proxyPassword
            port = started.proxyPort
            changes.trySend(Unit)
        } catch (e: Exception) {
            failed(e)
        } catch (e: LinkageError) {
            failed(e)
        }
    }

    private fun failed(e: Throwable) {
        Log.w(TAG, "the node didn't start", e)
        pageWanted = false
        _state.value = TailnetState.Failed(
            if (connectivity?.activeNetwork == null) "No network" else e.message?.removePrefix("tsnet: ")?.ifEmpty { null } ?: "Tailscale couldn't start",
        )
    }

    private fun stopNode() {
        unwatchNetwork()
        port = 0
        val stopping = node ?: return
        node = null
        runCatching { stopping.close() }
    }

    /** Read the node's status after it said something changed. */
    private fun refresh() {
        val from = node ?: return
        val status = runCatching { RexJson.decodeFromString(Status.serializer(), from.status()) }
            .onFailure { Log.w(TAG, "couldn't read the node's status", it) }.getOrNull() ?: return
        val next = status.toState(signingIn = _signingIn.value)
        val signedIn = next is TailnetState.On || next is TailnetState.NeedsApproval
        if (signedIn && !joined) joined = true
        _state.value = next
        if (next is TailnetState.SignIn && next.url != null && pageWanted) openPage(next.url)
        // Nothing more to do in the browser, though an admin may still have to act.
        if (signedIn && _signingIn.value) {
            _signingIn.value = false
            if (!pageWanted) _arrivals.trySend(Unit)
            pageWanted = false
        }
    }

    private fun openPage(url: String) {
        pageWanted = false
        _pages.trySend(url)
    }

    // Android tells an app about its network, and only the app can tell the node.

    private var watching: ConnectivityManager.NetworkCallback? = null

    private fun watchNetwork() {
        if (watching != null || connectivity == null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.hasGateway() }?.gateway?.hostAddress
                networkIs(link.interfaceName.orEmpty(), gateway.orEmpty())
            }

            override fun onLost(network: Network) = networkIs("", "")
        }
        val main = Handler(Looper.getMainLooper())
        runCatching {
            // The network under any VPN, whose own stays the same while the phone moves from Wi-Fi to mobile data.
            if (Build.VERSION.SDK_INT >= 31) {
                val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
                connectivity.registerBestMatchingNetworkCallback(request, callback, main)
            } else {
                connectivity.registerDefaultNetworkCallback(callback, main)
            }
            watching = callback
        }
    }

    private fun unwatchNetwork() {
        watching?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        watching = null
    }

    private fun networkIs(interfaceName: String, gateway: String) {
        scope.launch {
            val running = node
            if (running != null) runCatching { running.networkChanged(interfaceName, gateway) }
            // One started without a network fails.
            else if (interfaceName.isNotEmpty() && wanted && (joined || _signingIn.value) && _state.value is TailnetState.Failed) startNode()
        }
    }

    /** The node's proxy for a connection to a tailnet address, starting the node if need be. Not on the main thread. */
    private fun proxyPort(): Int? {
        if (!carries) return null
        // Until it is up it knows no machine by name, so a connection made as the app opens waits for that.
        if (port == 0 || state.value is TailnetState.Starting) runBlocking {
            withTimeoutOrNull(START_WAIT_MS) {
                scope.async { if (joined && node == null) startNode() }.await()
                state.first { it !is TailnetState.Starting }
            }
        }
        return port.takeIf { it != 0 }
    }

    /** Sends tailnet addresses through the node while it is joined, and the rest where they would have gone. */
    val proxies: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> {
            val port = if (isTailnetAddress(uri.toString())) proxyPort() else null
            if (port == null) return getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress(LOOPBACK, port)))
        }

        override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) = Unit
    }

    /** Java asks this, the process's one, for a SOCKS proxy's sign-in. It answers only for the node's. */
    private inner class ProxySignIn : Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? {
            if (requestingProtocol != "SOCKS5" || port == 0 || requestingPort != port) return null
            if (requestingSite?.isLoopbackAddress == false) return null
            return PasswordAuthentication(PROXY_USER, password.toCharArray())
        }
    }

    /** What tsnet's status says, of which the app reads this much. */
    @Serializable
    internal data class Status(
        val state: String = "",
        val authUrl: String = "",
        val ips: List<String> = emptyList(),
        val error: String = "",
    ) {
        fun toState(signingIn: Boolean): TailnetState = when (state) {
            "Running" -> TailnetState.On(ips.firstOrNull())
            "NeedsMachineAuth" -> TailnetState.NeedsApproval
            "NeedsLogin" -> when {
                authUrl.isNotEmpty() -> TailnetState.SignIn(authUrl)
                error.isNotEmpty() -> TailnetState.Failed(error)
                // Its page is on the way.
                signingIn -> TailnetState.Starting
                // The key ran out, as Tailscale's do after some months.
                else -> TailnetState.SignIn(null)
            }
            else -> TailnetState.Starting
        }
    }

    internal companion object {
        const val TAG = "Tailnet"
        /** tsnet's proxy takes no other. */
        const val PROXY_USER = "tsnet"
        const val START_WAIT_MS = 5_000L
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        /** This device's name in the tailnet's list: "Pixel 9 Pro" → "chompy-pixel-9-pro". */
        fun deviceName(model: String): String =
            ("chompy-" + model.lowercase().replace(Regex("[^a-z0-9]+"), "-")).take(50).trim('-')
    }
}

/** The real node. Nothing of it loads until the user signs in. */
private object TsnetStarter : TailnetStarter {
    @Serializable
    private data class Started(val id: Long = 0, val port: Int = 0, val password: String = "", val error: String = "")

    override fun start(dir: String, name: String, changed: () -> Unit): TailnetNode {
        val started = RexJson.decodeFromString(Started.serializer(), TailnetNative.start(dir, name))
        if (started.error.isNotEmpty()) throw IOException(started.error)
        val id = started.id
        thread(isDaemon = true, name = "tailnet-$id") { while (TailnetNative.awaitChange(id)) changed() }
        return object : TailnetNode {
            override val proxyPort = started.port
            override val proxyPassword = started.password
            override fun status(): String = TailnetNative.status(id)
            override fun networkChanged(interfaceName: String, gateway: String) = TailnetNative.networkChanged(id, interfaceName, gateway)
            override fun close() = TailnetNative.close(id)
            override fun logout() = TailnetNative.logout(id).let { if (it.isNotEmpty()) throw IOException(it) }
        }
    }
}
