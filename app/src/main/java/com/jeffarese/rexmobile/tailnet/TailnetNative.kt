package com.jeffarese.rexmobile.tailnet

/**
 * libtailnet.so: Tailscale's own tsnet, behind the few functions of tailnet/node.go. Loaded when first used. Chompy
 * and Flock carry the same library, so this class has the same name in both.
 */
internal object TailnetNative {
    init { System.loadLibrary("tailnet") }

    /** JSON with the node's id, its proxy's port and password, or an error. */
    external fun start(dir: String, name: String): String
    /** Waits for the status to have changed. False once the node is closed. */
    external fun awaitChange(id: Long): Boolean
    external fun status(id: Long): String
    external fun networkChanged(id: Long, interfaceName: String, gateway: String)
    external fun close(id: Long)
    /** What went wrong, or nothing. The node is closed either way. */
    external fun logout(id: Long): String
}
