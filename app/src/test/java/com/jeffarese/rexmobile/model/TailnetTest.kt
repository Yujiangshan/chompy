package com.jeffarese.rexmobile.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** The app's own Tailscale node, with a stand-in for tsnet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TailnetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class FakeNode(override val proxyPort: Int, private val changed: () -> Unit) : TailnetNode {
        override val proxyPassword = "secret"
        @Volatile var json = """{"state":"NoState","ips":[],"health":[]}"""
        @Volatile var closed = false
        @Volatile var loggedOut = false
        override fun status() = json
        override fun networkChanged(interfaceName: String, gateway: String) = Unit
        override fun close() { closed = true }
        override fun logout() { loggedOut = true; closed = true }
        fun say(status: String) { json = status; changed() }
        fun running() = say("""{"state":"Running","ips":["100.64.0.9"],"health":[]}""")
        fun page(url: String) = say("""{"state":"NeedsLogin","authUrl":"$url","ips":[],"health":[]}""")
    }

    private val nodes = CopyOnWriteArrayList<FakeNode>()
    @Volatile private var refuse: String? = null
    private val starter = TailnetStarter { _, _, changed ->
        refuse?.let { throw IllegalStateException(it) }
        FakeNode(41000 + nodes.size, changed).also { nodes += it }
    }

    private fun tailnet() = Tailnet(context, starter, supported = true)

    @Before
    fun clear() {
        context.getSharedPreferences("tailnet", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun Tailnet.await(state: TailnetState) = runBlocking { withTimeout(5_000) { this@await.state.first { it == state } } }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never: $what" }; Thread.sleep(5) }
    }
    private fun Tailnet.proxyFor(url: String) = proxies.select(URI(url)).single()

    /** Signed in, as after the browser. */
    private fun joined(): Tailnet = tailnet().also { t ->
        t.signIn()
        until("a node") { nodes.isNotEmpty() }
        nodes.last().running()
        t.await(TailnetState.On("100.64.0.9"))
    }

    @Test
    fun nothingStartsUntilTheUserSignsIn() {
        val t = tailnet()
        t.start()
        assertEquals(Proxy.NO_PROXY, t.proxyFor("https://mac-rex.tail1234.ts.net/"))
        Thread.sleep(50)
        assertEquals(TailnetState.Off, t.state.value)
        assertTrue(nodes.isEmpty())
    }

    @Test
    fun signingInOpensItsPageOnceAndComesBackWhenDone() = runBlocking<Unit> {
        val t = tailnet()
        t.signIn()
        until("a node") { nodes.isNotEmpty() }
        nodes[0].page("https://login.tailscale.com/a/1")
        assertEquals("https://login.tailscale.com/a/1", withTimeout(5_000) { t.pages.first() })
        // The node says it again, as it does for any change: no second tab.
        nodes[0].page("https://login.tailscale.com/a/1")
        assertNull(withTimeoutOrNull(200) { t.pages.first() })
        assertTrue(t.signingIn.value)
        assertFalse(t.joined)

        // Asked for again, the same page opens, from the same node.
        t.signIn()
        assertEquals("https://login.tailscale.com/a/1", withTimeout(5_000) { t.pages.first() })
        assertEquals(1, nodes.size)

        nodes[0].running()
        withTimeout(5_000) { t.arrivals.first() }
        t.await(TailnetState.On("100.64.0.9"))
        assertFalse(t.signingIn.value)
        assertTrue(t.joined)
        nodes[0].running()
        assertNull(withTimeoutOrNull(200) { t.arrivals.first() })
    }

    @Test
    fun onlyTailnetAddressesGoThroughTheNode() {
        val t = joined()
        for (url in listOf("https://mac-rex.tail1234.ts.net/", "http://100.64.0.1:7297/", "http://[fd7a:115c:a1e0::1]:7297/")) {
            val proxy = t.proxyFor(url)
            assertEquals(url, Proxy.Type.SOCKS, proxy.type())
            assertEquals(url, 41000, (proxy.address() as InetSocketAddress).port)
            assertTrue((proxy.address() as InetSocketAddress).address.isLoopbackAddress)
        }
        for (url in listOf("https://api.github.com/", "http://192.168.1.4:8080/", "http://100.128.0.1/")) {
            assertEquals(url, Proxy.NO_PROXY, t.proxyFor(url))
        }
    }

    @Test
    fun itStopsWhileAwayAndAConnectionStartsItAgain() {
        val t = joined()
        t.stop()
        until("closed") { nodes[0].closed }
        assertTrue(t.joined)
        // As Notify when away's connection does, with the app closed: it waits for the node to be up.
        val up = Thread { until("a second node") { nodes.size == 2 }; Thread.sleep(100); nodes[1].running() }.apply { start() }
        assertEquals(41001, (t.proxyFor("https://mac-rex.tail1234.ts.net/").address() as InetSocketAddress).port)
        assertEquals(TailnetState.On("100.64.0.9"), t.state.value)
        up.join()
        assertEquals(2, nodes.size)
    }

    @Test
    fun leavingForTheBrowserDoesntStopASignIn() {
        val t = tailnet()
        t.signIn()
        until("a node") { nodes.isNotEmpty() }
        nodes[0].page("https://login.tailscale.com/a/1")
        t.await(TailnetState.SignIn("https://login.tailscale.com/a/1"))
        t.stop()
        Thread.sleep(100)
        assertFalse(nodes[0].closed)
    }

    @Test
    fun cancellingAFirstSignInLeavesNothingBehind() {
        val t = tailnet()
        t.signIn()
        until("a node") { nodes.isNotEmpty() }
        t.cancelSignIn()
        t.await(TailnetState.Off)
        until("closed") { nodes[0].closed }
        assertFalse(t.joined)
        assertFalse(tailnet().joined)
    }

    @Test
    fun aKeyThatRanOutAsksToSignInAgainAndLetsTheTailscaleAppCarryOn() {
        val t = joined()
        nodes[0].say("""{"state":"NeedsLogin","ips":[],"health":[]}""")
        t.await(TailnetState.SignIn(null))
        assertEquals(Proxy.NO_PROXY, t.proxyFor("https://mac-rex.tail1234.ts.net/"))
        // A page to sign in at comes only to a node that starts.
        t.signIn()
        until("a second node") { nodes.size == 2 }
        assertTrue(nodes[0].closed)
    }

    @Test
    fun waitingForAnAdminComesBackToTheAppOnce() = runBlocking<Unit> {
        val t = tailnet()
        t.signIn()
        until("a node") { nodes.isNotEmpty() }
        nodes[0].page("https://login.tailscale.com/a/1")
        withTimeout(5_000) { t.pages.first() }
        nodes[0].say("""{"state":"NeedsMachineAuth","ips":[],"health":[]}""")
        withTimeout(5_000) { t.arrivals.first() }
        assertEquals(TailnetState.NeedsApproval, t.state.value)
        nodes[0].say("""{"state":"NeedsMachineAuth","ips":[],"health":["x"]}""")
        assertNull(withTimeoutOrNull(200) { t.arrivals.first() })
        nodes[0].running()
        t.await(TailnetState.On("100.64.0.9"))
    }

    @Test
    fun aNodeThatCantStartSaysWhyAndCanBeTriedAgain() {
        val t = joined()
        t.stop()
        until("closed") { nodes[0].closed }
        refuse = "tsnet: starting the node: disk full"
        t.start()
        runBlocking { withTimeout(5_000) { t.state.first { it is TailnetState.Failed } } }
        refuse = null
        t.retry()
        until("a second node") { nodes.size == 2 }
        nodes[1].running()
        t.await(TailnetState.On("100.64.0.9"))
    }

    @Test
    fun signingOutLeavesTheTailnetForGood() {
        val t = joined()
        t.signOut()
        until("logged out") { nodes[0].loggedOut }
        t.await(TailnetState.Off)
        assertFalse(tailnet().joined)
        assertEquals(Proxy.NO_PROXY, t.proxyFor("https://mac-rex.tail1234.ts.net/"))
    }

    @Test
    fun anOlderAndroidHasNoneOfItsOwn() {
        val t = Tailnet(context, starter, supported = false)
        t.signIn()
        Thread.sleep(50)
        assertEquals(TailnetState.Off, t.state.value)
        assertTrue(nodes.isEmpty())
    }

    @Test
    fun theDeviceIsNamedAfterThePhone() {
        assertEquals("chompy-pixel-9-pro", Tailnet.deviceName("Pixel 9 Pro"))
        assertEquals("chompy", Tailnet.deviceName("—"))
    }
}
