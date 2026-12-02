package com.nciautomation.tvcontrol.security

import com.nciautomation.tvcontrol.integration.lg.LgCredentials

class KeystoreLgCredentials(private val store: SecretStore, private val deviceId: String) : LgCredentials {
    override var clientKey: String?
        get() = store.get("ck_$deviceId")
        set(v) = store.put("ck_$deviceId", v)
    override var certPin: String?
        get() = store.get("pin_$deviceId")
        set(v) = store.put("pin_$deviceId", v)
}
