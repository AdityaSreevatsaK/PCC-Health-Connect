package org.pcc.health;

import org.junit.Test;

/** Discover the existing synthetic JVM regressions in the normal Android unit-test task.
 *  No app, SDK provider, network, permission or real device record is used by these suites.
 */
public final class NativeRegressionTest {
    @Test public void activityCanonicalCodec() { ActivityCanonicalChecksKt.main(); }
    @Test public void activitySync() { ActivitySyncChecksKt.activitySyncChecks(); }
    @Test public void encryptedActivityJournal() { JournalChecksKt.main(); }
    @Test public void foregroundPreviewConsent() { ForegroundPreviewConsentChecksKt.main(); }
    @Test public void foregroundPreviewWindow() { ForegroundPreviewWindowChecksKt.main(); }
    @Test public void foregroundPermissionAwait() { ForegroundPreviewAwaitChecksKt.main(); }
}
