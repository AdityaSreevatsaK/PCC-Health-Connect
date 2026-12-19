package org.pcc.health

import java.time.Clock
import java.time.Instant

// Local preview permission is intentionally separate from ActivityConsent for upload.
// The grant is supplied by the trusted enrolment/consent store, never by an Activity
// intent, form, or provider read result. Missing or unverified state denies access.
class PreviewGrant(val scope: ActivityScope, val notBefore: Instant, val expiresAt: Instant,
                   val previewAllowed: Boolean, val revoked: Boolean) {
    override fun toString() = "PreviewGrant(redacted)"
}
fun interface PreviewGrantSource {
    // Must read the current independently authenticated enrolment, current epoch,
    // explicit local-preview consent and revocation; no cached affirmative fallback.
    fun current(scope: ActivityScope): PreviewGrant?
}
class ForegroundPreviewConsent(private val source: PreviewGrantSource, private val clock: Clock) {
    fun allowed(scope: ActivityScope): Boolean = try {
        val grant = source.current(scope)
        val now = clock.instant()
        grant != null && grant.scope == scope && grant.previewAllowed && !grant.revoked &&
            grant.notBefore < grant.expiresAt && now >= grant.notBefore && now < grant.expiresAt
    } catch (_: Exception) { false }

    // Provider permission lookup suspends. Recheck independent consent and
    // foreground status after it returns, before dispatching or releasing data.
    // Cancellation from the provider is deliberately propagated to the reader.
    internal suspend fun allowedWithPermission(scope: ActivityScope, isForeground: () -> Boolean,
                                               hasPermission: suspend () -> Boolean): Boolean {
        if (!isForeground() || !allowed(scope) || !isForeground()) return false
        if (!hasPermission()) return false
        return isForeground() && allowed(scope) && isForeground()
    }
}
