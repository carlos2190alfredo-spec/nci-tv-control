package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.update.ApkVerifier
import com.nciautomation.tvcontrol.update.ApkVerifier.Verdict
import org.junit.Assert.*
import org.junit.Test

class ApkVerifierTest {
    private val me = "com.nciautomation.tvcontrol"
    private val key = setOf("aa11")

    @Test fun accepts_samePackage_newerVersion_sameSigner() =
        assertEquals(Verdict.Ok, ApkVerifier.decide(me, me, 5, 6, key, key))

    @Test fun rejects_otherPackage() =
        assertTrue(ApkVerifier.decide(me, "com.evil.app", 5, 6, key, key) is Verdict.Rejected)

    @Test fun rejects_downgradeOrSameVersion() {
        assertTrue(ApkVerifier.decide(me, me, 5, 5, key, key) is Verdict.Rejected)
        assertTrue(ApkVerifier.decide(me, me, 5, 4, key, key) is Verdict.Rejected)
    }

    @Test fun rejects_differentOrMissingSigner() {
        assertTrue(ApkVerifier.decide(me, me, 5, 6, key, setOf("bb22")) is Verdict.Rejected)
        assertTrue(ApkVerifier.decide(me, me, 5, 6, key, emptySet()) is Verdict.Rejected)
        assertTrue(ApkVerifier.decide(me, me, 5, 6, emptySet(), emptySet()) is Verdict.Rejected)
    }
}
