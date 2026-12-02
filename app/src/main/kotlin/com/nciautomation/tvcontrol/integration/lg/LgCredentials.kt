package com.nciautomation.tvcontrol.integration.lg

/** Credenciales por televisor. La implementación Android las protege con Keystore. */
interface LgCredentials {
    var clientKey: String?
    /** Huella SHA-256 (hex) del certificado TLS del televisor, fijada en el primer contacto (TOFU). */
    var certPin: String?
}

class InMemoryLgCredentials(override var clientKey: String? = null, override var certPin: String? = null) : LgCredentials
