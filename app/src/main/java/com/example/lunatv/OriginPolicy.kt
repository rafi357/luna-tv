package com.example.lunatv

/** Navigation is separate from device permissions: CloudFront is a shared CDN. */
internal object OriginPolicy {
    fun canUseProtectedMedia(scheme: String?, host: String?): Boolean =
        scheme.equals("https", ignoreCase = true) && isHostOrSubdomain(host, "amazon.com")

    fun canCapture(scheme: String?, host: String?): Boolean =
        scheme.equals("https", ignoreCase = true) && isHostOrSubdomain(host, "luna.amazon.com")

    private fun isHostOrSubdomain(host: String?, domain: String): Boolean {
        val normalized = host?.lowercase() ?: return false
        return normalized == domain || normalized.endsWith(".$domain")
    }
}
