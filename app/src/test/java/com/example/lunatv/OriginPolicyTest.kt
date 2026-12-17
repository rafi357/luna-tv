package com.example.lunatv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginPolicyTest {
    @Test fun protectedMediaRequiresHttpsAmazonOrigin() {
        assertTrue(OriginPolicy.canUseProtectedMedia("https", "luna.amazon.com"))
        assertTrue(OriginPolicy.canUseProtectedMedia("HTTPS", "www.AMAZON.com"))
        assertFalse(OriginPolicy.canUseProtectedMedia("http", "luna.amazon.com"))
        assertFalse(OriginPolicy.canUseProtectedMedia("https", "amazon.com.attacker.test"))
        assertFalse(OriginPolicy.canUseProtectedMedia("https", "fakeamazon.com"))
        assertFalse(OriginPolicy.canUseProtectedMedia("https", "tenant.cloudfront.net"))
        assertFalse(OriginPolicy.canUseProtectedMedia("file", null))
    }

    @Test fun captureIsLimitedToLuna() {
        assertTrue(OriginPolicy.canCapture("https", "luna.amazon.com"))
        assertTrue(OriginPolicy.canCapture("https", "stream.luna.amazon.com"))
        assertFalse(OriginPolicy.canCapture("https", "www.amazon.com"))
        assertFalse(OriginPolicy.canCapture("https", "luna.amazon.com.attacker.test"))
        assertFalse(OriginPolicy.canCapture("https", "evilluna.amazon.com"))
        assertFalse(OriginPolicy.canCapture("http", "luna.amazon.com"))
        assertFalse(OriginPolicy.canCapture(null, null))
    }
}
