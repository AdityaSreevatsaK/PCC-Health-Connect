package org.pcc.health

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.WeakHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Inactive JVM adapter, not Android Keystore or production anti-rollback proof.
// Caller supplies a private, exclusively controlled directory and protected AES key.
// All journal writers must obey the same lock protocol. Never initialise on load failure.
class EncryptedActivityJournal(private val directory: Path, private val key: SecretKey) : ActivityJournal {
    private data class Stamp(val scopeKey: String, val generation: String)
    private data class Stored(val generation: String, val checkpoint: ActivityCheckpoint)
    // ActivityCheckpoint has identity equality; weak keys do not retain abandoned snapshots.
    private val stamps = WeakHashMap<ActivityCheckpoint, Stamp>()
    private val random = SecureRandom()
    private val limit = 100_000

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private fun digest(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun scopeKey(scope: ActivityScope): String {
        // Scope components cannot contain this separator; no profile/device names in paths.
        return digest(listOf("pcc-activity-journal-v1", scope.profile, scope.device, scope.epoch.toString(),
            scope.metric.name, scope.zone.id, scope.firstDay.toString(), scope.lastDay.toString())
            .joinToString("|").toByteArray(Charsets.UTF_8))
    }
    private fun dataPath(id: String) = directory.resolve("$id.journal")
    private fun <T> locked(id: String, action: () -> T): T? = try {
        require(Files.isDirectory(directory, NOFOLLOW_LINKS))
        val lockPath = directory.resolve("$id.lock")
        FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock = channel.tryLock() ?: return null
            lock.use { action() }
        }
    } catch (_: Exception) { null }

    private fun validPending(scope: ActivityScope, pending: PendingActivity): Boolean =
        pending.upload.scope == scope && digest(pending.upload.body.toByteArray(Charsets.UTF_8)) == pending.upload.digest

    private fun encode(scope: ActivityScope, stored: Stored): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeUTF(stored.generation)
            val cp = stored.checkpoint
            out.writeBoolean(cp.cursor != null)
            cp.cursor?.let { out.writeUTF(it.opaque) }
            out.writeBoolean(cp.pending != null)
            cp.pending?.let { pending ->
                require(validPending(scope, pending))
                out.writeUTF(pending.upload.batchId)
                out.writeUTF(pending.upload.digest)
                val body = pending.upload.body.toByteArray(Charsets.UTF_8)
                out.writeInt(body.size)
                out.write(body)
                out.writeUTF(pending.next.opaque)
            }
        }
        return buffer.toByteArray().also { require(it.size <= limit - 28) }
    }
    private fun decode(scope: ActivityScope, plaintext: ByteArray): Stored {
        DataInputStream(ByteArrayInputStream(plaintext)).use { input ->
            val generation = input.readUTF()
            require(UUID.fromString(generation).toString() == generation)
            val cursor = if (input.readBoolean()) Cursor(input.readUTF()) else null
            val pending = if (input.readBoolean()) {
                val batch = input.readUTF()
                val digest = input.readUTF()
                val n = input.readInt()
                require(n in 1..65536 && n <= input.available())
                val body = ByteArray(n).also { input.readFully(it) }
                val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString()
                PendingActivity(ActivityUpload(scope, batch, digest, text), Cursor(input.readUTF())).also {
                    require(validPending(scope, it))
                }
            } else null
            require(input.available() == 0)
            return Stored(generation, ActivityCheckpoint(cursor, pending))
        }
    }
    private fun read(scope: ActivityScope, id: String): Stored {
        val path = dataPath(id)
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val encrypted = FileChannel.open(path, READ, NOFOLLOW_LINKS).use { channel ->
            val n = channel.size()
            require(n in 29L..limit.toLong())
            val b = ByteBuffer.allocate(n.toInt())
            while (b.hasRemaining()) require(channel.read(b) > 0)
            require(channel.read(ByteBuffer.allocate(1)) == -1)
            b.array()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
        cipher.updateAAD(id.toByteArray(Charsets.US_ASCII))
        return decode(scope, cipher.doFinal(encrypted, 12, encrypted.size - 12))
    }
    private fun write(scope: ActivityScope, id: String, value: Stored) {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(id.toByteArray(Charsets.US_ASCII))
        val bytes = nonce + cipher.doFinal(encode(scope, value))
        require(bytes.size <= limit)
        val target = dataPath(id)
        require(!Files.exists(target, NOFOLLOW_LINKS) || Files.isRegularFile(target, NOFOLLOW_LINKS))
        val tmp = Files.createTempFile(directory, "$id-", ".tmp")
        try {
            FileChannel.open(tmp, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS).use { channel ->
                val b = ByteBuffer.wrap(bytes)
                while (b.hasRemaining()) require(channel.write(b) > 0)
                channel.force(true)
            }
            // No non-atomic fallback. Directory force failure is reported as uncertain.
            Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            FileChannel.open(directory, READ).use { it.force(true) }
        } finally { Files.deleteIfExists(tmp) }
    }
    // ONLY trusted enrolment for a provably never-used scope/epoch may call this.
    // Absence alone is NOT authorisation: restored/deleted state must never be rearmed.
    fun initialiseFresh(scope: ActivityScope, authorisedNewScope: () -> Boolean): Boolean {
        val id = scopeKey(scope)
        return locked(id) {
            if (!authorisedNewScope() || Files.exists(dataPath(id), NOFOLLOW_LINKS)) false
            else { write(scope, id, Stored(UUID.randomUUID().toString(), ActivityCheckpoint(null))); true }
        } ?: false
    }
    override fun load(scope: ActivityScope): ActivityCheckpoint? {
        val id = scopeKey(scope)
        return locked(id) {
            val value = read(scope, id)
            synchronized(stamps) { stamps[value.checkpoint] = Stamp(id, value.generation) }
            value.checkpoint
        }
    }
    override fun replace(scope: ActivityScope, expected: ActivityCheckpoint, next: ActivityCheckpoint): Boolean {
        val id = scopeKey(scope)
        val stamp = synchronized(stamps) { stamps[expected] } ?: return false
        if (stamp.scopeKey != id) return false
        return locked(id) {
            val old = read(scope, id)
            if (old.generation != stamp.generation) return@locked false
            // Stage immutable pending state, or advance exactly to its next cursor.
            // ActivitySync is the trusted receipt-verifying caller for the latter.
            val pending = old.checkpoint.pending
            val valid = if (pending == null) {
                next.cursor == old.checkpoint.cursor && next.pending?.let { validPending(scope, it) } == true
            } else next.pending == null && next.cursor == pending.next
            if (!valid) return@locked false
            val generation = UUID.randomUUID().toString()
            write(scope, id, Stored(generation, next))
            synchronized(stamps) { stamps.remove(expected); stamps[next] = Stamp(id, generation) }
            true
        } ?: false
    }
}
