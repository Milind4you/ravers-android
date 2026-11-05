package com.ravers.app.walletcore

import com.ravers.app.core.wallet.PayerAuthMode
import com.ravers.app.core.wallet.PayerAuthPolicy
import com.ravers.app.core.wallet.PayerAuthPolicy.BIOMETRIC_STRONG
import com.ravers.app.core.wallet.PayerAuthPolicy.BIOMETRIC_WEAK
import com.ravers.app.core.wallet.PayerAuthPolicy.DEVICE_CREDENTIAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review findings 1 and 2: every prompt the payer key asks for must be one androidx.biometric 1.1.0 accepts. */
class PayerAuthPolicyTest {
    private val apis = 26..35

    @Test fun constantsMatchAndroidxBiometric() {
        assertEquals(15, BIOMETRIC_STRONG)
        assertEquals(255, BIOMETRIC_WEAK)
        assertEquals(32768, DEVICE_CREDENTIAL)
    }

    @Test fun everyKeyThisAppCreatesHasASupportedPromptOnEveryLaterApiLevel() {
        for (created in apis) for (strongBiometric in listOf(true, false)) {
            val spec = PayerAuthPolicy.keySpecFor(created, strongBiometric)
            // Keystore keys survive OS upgrades: check the creation level and every later one.
            for (running in created..35) {
                val types = if (running >= 30) spec.keyAuthTypes else null
                val mode = PayerAuthPolicy.mode(running, spec.validitySeconds, types)
                assertTrue("key from API $created (biometric=$strongBiometric) on API $running → $mode", PayerAuthPolicy.isSupported(mode, running))
                if (mode is PayerAuthMode.CryptoObject) {
                    if (running < 30) {
                        assertEquals(BIOMETRIC_STRONG, mode.authenticators)
                    } else {
                        assertTrue(mode.authenticators and BIOMETRIC_WEAK != BIOMETRIC_WEAK)
                    }
                }
            }
        }
    }

    @Test fun windowModeOnApi26To29IsNotDeviceCredentialAlone() {
        for (api in 26..29) {
            val mode = PayerAuthPolicy.mode(api, 10, null)
            assertTrue(mode is PayerAuthMode.DeviceCredentialWindow)
            assertEquals(BIOMETRIC_WEAK or DEVICE_CREDENTIAL, mode.authenticators)
            // The value the old code exposed is rejected by PromptInfo.Builder.build() there.
            assertFalse(PayerAuthPolicy.isSupported(PayerAuthMode.DeviceCredentialWindow(10, DEVICE_CREDENTIAL), api))
        }
        assertTrue(PayerAuthPolicy.isSupported(PayerAuthMode.DeviceCredentialWindow(10, DEVICE_CREDENTIAL), 30))
    }

    @Test fun aWindowKeyStaysAWindowKeyAfterAnUpgradeToApi30() {
        val spec = PayerAuthPolicy.keySpecFor(28, strongBiometric = false)
        assertEquals(10, spec.validitySeconds)
        val mode = PayerAuthPolicy.mode(31, spec.validitySeconds, spec.keyAuthTypes)
        // The old code returned a CryptoObject here, whose initSign throws UserNotAuthenticatedException.
        assertEquals(PayerAuthMode.DeviceCredentialWindow(10, BIOMETRIC_STRONG or DEVICE_CREDENTIAL), mode)
    }

    @Test fun cryptoModeFollowsTheKeysAuthTypesOnApi30() {
        val biometricOnly = PayerAuthPolicy.mode(30, -1, PayerAuthPolicy.KEY_AUTH_BIOMETRIC_STRONG)
        assertEquals(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG), biometricOnly) // pre-30 per-use biometric key
        assertEquals(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG or DEVICE_CREDENTIAL), PayerAuthPolicy.mode(30, 0, 3))
        assertEquals(PayerAuthMode.CryptoObject(DEVICE_CREDENTIAL), PayerAuthPolicy.mode(30, 0, PayerAuthPolicy.KEY_AUTH_DEVICE_CREDENTIAL))
        assertEquals(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG), PayerAuthPolicy.mode(29, -1, null))
    }

    @Test fun cryptoRulesOfBiometricPrompt() {
        assertFalse(PayerAuthPolicy.isSupported(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG or DEVICE_CREDENTIAL), 29))
        assertFalse(PayerAuthPolicy.isSupported(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG or DEVICE_CREDENTIAL), 27)) // credential + crypto < 30
        assertFalse(PayerAuthPolicy.isSupported(PayerAuthMode.CryptoObject(BIOMETRIC_WEAK), 33))
        assertTrue(PayerAuthPolicy.isSupported(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG or DEVICE_CREDENTIAL), 30))
        assertFalse(PayerAuthPolicy.isSupported(PayerAuthMode.DeviceCredentialWindow(10, BIOMETRIC_STRONG or DEVICE_CREDENTIAL), 28))
    }

    @Test fun onlyAPerUseBiometricKeyWithoutBiometricsIsUnsatisfiable() {
        val noneEnrolled = androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
        val busy = androidx.biometric.BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
        assertTrue(PayerAuthPolicy.isUnsatisfiable(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG), noneEnrolled))
        assertFalse(PayerAuthPolicy.isUnsatisfiable(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG), busy))
        assertFalse(PayerAuthPolicy.isUnsatisfiable(PayerAuthMode.CryptoObject(BIOMETRIC_STRONG or DEVICE_CREDENTIAL), noneEnrolled))
        assertFalse(PayerAuthPolicy.isUnsatisfiable(PayerAuthMode.DeviceCredentialWindow(10, BIOMETRIC_WEAK or DEVICE_CREDENTIAL), noneEnrolled))
    }
}
