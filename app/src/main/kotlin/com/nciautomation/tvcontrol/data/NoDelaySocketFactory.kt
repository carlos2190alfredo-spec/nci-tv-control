package com.nciautomation.tvcontrol.data

import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Desactiva el algoritmo de Nagle (TCP_NODELAY) en todos los sockets hacia la TV.
 * Los comandos del control son mensajes diminutos; con Nagle + ACK retardado del televisor
 * cada movimiento del puntero podía esperar 40–200 ms antes de salir: el «lag» del touchpad.
 */
class NoDelaySocketFactory(private val base: SocketFactory) : SocketFactory() {
    private fun Socket.tune(): Socket = apply { runCatching { tcpNoDelay = true } }
    override fun createSocket(): Socket = base.createSocket().tune()
    override fun createSocket(host: String?, port: Int): Socket = base.createSocket(host, port).tune()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        base.createSocket(host, port, localHost, localPort).tune()
    override fun createSocket(host: InetAddress?, port: Int): Socket = base.createSocket(host, port).tune()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        base.createSocket(address, port, localAddress, localPort).tune()
}
