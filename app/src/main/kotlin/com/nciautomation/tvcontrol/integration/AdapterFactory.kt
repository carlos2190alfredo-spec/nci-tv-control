package com.nciautomation.tvcontrol.integration

import com.nciautomation.tvcontrol.core.DeviceSecrets
import com.nciautomation.tvcontrol.core.TvAdapter
import com.nciautomation.tvcontrol.core.TvProtocol
import com.nciautomation.tvcontrol.integration.lg.LgCredentials
import com.nciautomation.tvcontrol.integration.androidtv.AndroidTvRemoteClient
import com.nciautomation.tvcontrol.integration.cast.CastClient
import com.nciautomation.tvcontrol.integration.firetv.FireTvClient
import com.nciautomation.tvcontrol.integration.lg.LgWebOsClient
import com.nciautomation.tvcontrol.integration.roku.RokuEcpClient
import com.nciautomation.tvcontrol.integration.samsung.SamsungTizenClient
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
        TvProtocol.ROKU_ECP -> RokuEcpClient(ip, port, d.http, d.log)
        // 8002 (wss + token); el adaptador recurre solo a 8001 en modelos antiguos.
        TvProtocol.SAMSUNG_WS -> SamsungTizenClient(ip, 8002, d.secrets, d.http, d.clientName, d.log)
        TvProtocol.FIRE_TV_REST -> FireTvClient(ip, port, d.secrets, d.http, d.clientName, d.log)
        TvProtocol.ANDROID_TV_REMOTE -> AndroidTvRemoteClient(ip, port, d.secrets, d.socketFactory, d.clientName, log = d.log)
        TvProtocol.CAST_V2 -> CastClient(ip, port, d.secrets, d.socketFactory, d.log)
        else -> null
    }
}
