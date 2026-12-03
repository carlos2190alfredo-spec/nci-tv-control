package com.nciautomation.tvcontrol.integration

import com.nciautomation.tvcontrol.core.DeviceSecrets
import com.nciautomation.tvcontrol.core.TvAdapter
import com.nciautomation.tvcontrol.core.TvProtocol
import com.nciautomation.tvcontrol.integration.lg.LgCredentials
import com.nciautomation.tvcontrol.integration.lg.LgWebOsClient
import okhttp3.OkHttpClient
import javax.net.SocketFactory

/** Crea el adaptador adecuado para el protocolo de un dispositivo. null = sin control implementado. */
object AdapterFactory {
    class Deps(
        val http: OkHttpClient,
        val socketFactory: SocketFactory,
        val secrets: DeviceSecrets,
        val lgCredentials: LgCredentials,
        val clientName: String = "NCI TV Control",
        val log: (String) -> Unit = {},
    )

    fun create(protocol: TvProtocol, ip: String, port: Int, d: Deps): TvAdapter? = when (protocol) {
        TvProtocol.LG_SSAP -> LgWebOsClient(ip, d.lgCredentials, d.http, log = d.log)
        else -> null
    }
}
