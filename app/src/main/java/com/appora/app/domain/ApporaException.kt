package com.appora.app.domain

/** User-facing category of a failure. UI maps these to localized, meaningful messages. */
enum class ErrorKind {
    NETWORK,
    AUTH,
    RATE_LIMIT,
    STOREFRONT,
    VERSION_UNAVAILABLE,
    STORAGE,
    CORRUPT,
    ENGINE,
    ACCOUNT,
    LICENSE_REQUIRED,
    CANCELLED,
    UNKNOWN
}

/** A categorized failure that keeps the raw technical detail for diagnostics. */
class ApporaException(
    val kind: ErrorKind,
    override val message: String,
    val technical: String? = null
) : Exception(message) {

    companion object {
        fun fromEngine(raw: String): ApporaException {
            val lower = raw.lowercase()
            val kind = when {
                "2fa code is required" in lower -> ErrorKind.AUTH
                "license is required" in lower ||
                    "haven't purchased" in lower ||
                    "have not purchased" in lower ||
                    "not purchased" in lower -> ErrorKind.LICENSE_REQUIRED

                // Apple's Store AMD proof (an anti-fraud attestation the
                // engine generates while negotiating a purchase or download)
                // fails transiently — its nested cause text can be anything
                // from "eof" to "timeout", so it must be recognized BEFORE
                // those, as the retryable transport failure it is. This is
                // the exact failure behind failed YouTube Music downloads.
                "store amd" in lower ||
                    "failed to send http request" in lower -> ErrorKind.NETWORK

                "passwordtoken" in lower ||
                    "password token" in lower ||
                    "not logged in" in lower ||
                    "keyring" in lower ||
                    "sign-in required" in lower ||
                    "signin" in lower -> ErrorKind.AUTH

                "too many requests" in lower ||
                    "rate limit" in lower ||
                    "rate-limit" in lower ||
                    "status 429" in lower -> ErrorKind.RATE_LIMIT

                "storefront" in lower ||
                    "not available in your" in lower ||
                    "country" in lower && "not" in lower -> ErrorKind.STOREFRONT

                "external version" in lower ||
                    "version identifier" in lower ||
                    "no versions" in lower ||
                    "version is not" in lower -> ErrorKind.VERSION_UNAVAILABLE

                "no space" in lower ||
                    "disk full" in lower ||
                    "enospc" in lower ||
                    "storage" in lower && "insufficient" in lower -> ErrorKind.STORAGE

                "unexpected eof" in lower ||
                    "zip" in lower && ("corrupt" in lower || "invalid" in lower) ||
                    "checksum" in lower ||
                    "incomplete" in lower -> ErrorKind.CORRUPT

                "account is disabled" in lower ||
                    "locked" in lower -> ErrorKind.ACCOUNT

                "dial tcp" in lower ||
                    "connection refused" in lower ||
                    "connection reset" in lower ||
                    "timeout" in lower ||
                    "no such host" in lower ||
                    "network is unreachable" in lower ||
                    "eof" in lower -> ErrorKind.NETWORK

                else -> ErrorKind.ENGINE
            }
            return ApporaException(kind, raw.trim())
        }

        fun network(throwable: Throwable): ApporaException =
            ApporaException(
                ErrorKind.NETWORK,
                throwable.message ?: "Network request failed",
                throwable::class.java.simpleName
            )

        fun storage(): ApporaException =
            ApporaException(ErrorKind.STORAGE, "Not enough storage space")

        fun cancelled(): ApporaException =
            ApporaException(ErrorKind.CANCELLED, "Operation cancelled")

        fun engine(message: String): ApporaException =
            ApporaException(ErrorKind.ENGINE, message)
    }
}
