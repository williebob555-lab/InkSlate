package com.inksheets.core

import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * Listen on [port], trying again for a moment if it is still taken.
 *
 * Stopping and starting again straight away can find the port not yet let go of: closing a
 * listening socket returns before the thread waiting on it has been woken, and until then the
 * system still counts the port as in use. Kept to about half a second, because this is called
 * from a button press and a port another program really holds should still be reported.
 */
internal fun listenOn(port: Int, attempts: Int = 6, pauseMs: Long = 100): ServerSocket {
    repeat(attempts - 1) {
        try { return bound(port) } catch (_: BindException) { Thread.sleep(pauseMs) }
    }
    return bound(port)
}

private fun bound(port: Int): ServerSocket {
    val socket = ServerSocket()
    try {
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(port))
        return socket
    } catch (e: Exception) {
        socket.close()
        throw e
    }
}
