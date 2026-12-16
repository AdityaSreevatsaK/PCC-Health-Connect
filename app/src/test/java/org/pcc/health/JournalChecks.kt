package org.pcc.health

import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import javax.crypto.KeyGenerator

fun main() {
    val root = Files.createTempDirectory("pcc-journal-fixture-")
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val date = LocalDate.parse("2026-03-08")
    val scope = ActivityScope("fixture-a", "fixture-device", 1, ActivityMetric.STEPS, ZoneId.of("America/New_York"), date, date.plusDays(1))
    val body = """{"version":1,"profileId":"fixture-a","deviceId":"fixture-device","authorityEpoch":1,"metric":"steps","zone":"America/New_York","firstDay":"2026-03-08","lastDay":"2026-03-09","batchId":"fixture-batch","sequence":1,"expectedPriorRevision":0,"days":[{"localDate":"2026-03-08","startUtcMs":1772946000000,"endUtcMs":1773028800000,"value":0},{"localDate":"2026-03-09","startUtcMs":1773028800000,"endUtcMs":1773115200000,"value":null}]}"""
    val hash = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
    check(hash == "3244f72fe1e0d3eecbaf92bbec11b0b30d20088fabedd955384627b7b6be503a")
    val upload = ActivityUpload(scope, "fixture-batch", hash, body)
    val cursor = Cursor("fixture-next-cursor")
    val pending = ActivityCheckpoint(null, PendingActivity(upload, cursor))
    val a = EncryptedActivityJournal(root, key)
    val b = EncryptedActivityJournal(root, key)
    fun test(name: String, action: () -> Unit) { action(); println("PASS $name") }
    try {
        test("missing state and denied enrolment fail closed") {
            check(a.load(scope) == null && !a.initialiseFresh(scope) { false })
            check(a.load(scope) == null)
        }
        test("fresh enrolment once, no overwrite") {
            check(a.initialiseFresh(scope) { true } && !b.initialiseFresh(scope) { true })
            check(a.load(scope)?.cursor == null)
        }
        val oldA = a.load(scope)!!
        val oldB = b.load(scope)!!
        test("stage encrypted pending; stale CAS and forged snapshot denied") {
            check(!a.replace(scope, ActivityCheckpoint(null), pending))
            check(!a.replace(scope, oldA, ActivityCheckpoint(cursor)))
            val invalid = ActivityUpload(scope, "fixture-batch", "b".repeat(64), body)
            check(!a.replace(scope, oldA, ActivityCheckpoint(null, PendingActivity(invalid, cursor))))
            check(a.replace(scope, oldA, pending))
            check(!b.replace(scope, oldB, pending))
            val path = Files.list(root).use { it.filter { p -> p.toString().endsWith(".journal") }.findFirst().get() }
            val raw = Files.readAllBytes(path).toString(Charsets.ISO_8859_1)
            check(!raw.contains(body) && !raw.contains(cursor.opaque))
        }
        test("reopened journal recovers canonical pending bytes without advancement") {
            val recovered = EncryptedActivityJournal(root, key).load(scope)!!
            val saved = recovered.pending ?: error("pending absent")
            check(recovered.cursor == null && saved.next == cursor)
            check(saved.upload.body == body && saved.upload.digest == hash)
        }
        test("wrong key, scope and arbitrary advance denied") {
            val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            check(EncryptedActivityJournal(root, otherKey).load(scope) == null)
            check(a.load(scope.copy(profile = "fixture-b")) == null)
            check(!a.replace(scope.copy(epoch = 2), pending, ActivityCheckpoint(cursor)))
            check(!a.replace(scope, pending, ActivityCheckpoint(Cursor("wrong"))))
        }
        test("uncertain upload after reopen cannot resend; wrong receipt cannot advance") {
            val journal = EncryptedActivityJournal(root, key)
            var sends = 0
            val service = ActivitySync(object : ActivityConsent { override fun allowed(scope: ActivityScope) = true },
                object : ActivityReader { override fun read(scope: ActivityScope, cursor: Cursor?) = error("unexpected read") },
                object : ActivityCodec { override fun encode(scope: ActivityScope, snapshots: List<DailySnapshot>) = error("unexpected encode") },
                journal, object : ActivityTransport { override fun send(upload: ActivityUpload): UploadOutcome { sends++; return UploadOutcome.Uncertain } })
            check(service.refresh(scope) == ActivitySyncResult.PENDING && sends == 0)
            check(service.reconcile(scope, object : ActivityReceiptLookup { override fun find(upload: ActivityUpload) = ActivityReceipt(scope, upload.batchId, "b".repeat(64)) }) == ActivitySyncResult.PENDING)
            check(journal.load(scope)?.cursor == null)
            check(service.reconcile(scope, object : ActivityReceiptLookup { override fun find(upload: ActivityUpload) = ActivityReceipt(scope, upload.batchId, upload.digest) }) == ActivitySyncResult.ACKNOWLEDGED)
            check(sends == 0 && EncryptedActivityJournal(root, key).load(scope)?.cursor == cursor)
            check(EncryptedActivityJournal(root, key).load(scope)?.pending == null)
        }
        test("old generation cannot overwrite acknowledged state") {
            check(!a.replace(scope, pending, ActivityCheckpoint(cursor)))
        }
        test("tampered ciphertext fails closed, never overwritten by initialise") {
            val path = Files.list(root).use { it.filter { p -> p.toString().endsWith(".journal") }.findFirst().get() }
            val bytes = Files.readAllBytes(path); bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte(); Files.write(path, bytes)
            check(a.load(scope) == null && !a.initialiseFresh(scope) { true })
            check(Files.readAllBytes(path).contentEquals(bytes))
        }
    } finally { root.toFile().deleteRecursively() }
}
