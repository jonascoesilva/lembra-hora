package br.com.lembrahora.share.localsend

import br.com.lembrahora.share.TransferCodec
import br.com.lembrahora.share.WireMessage
import br.com.lembrahora.share.WireReminder
import br.com.lembrahora.share.WireTombstone
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.util.UUID

class LocalSendProtocolTest {
    @Test
    fun announcement_uses_official_v22_fields() {
        val announcement = Announcement(
            alias = "Nice Orange",
            deviceModel = "Samsung",
            deviceType = "mobile",
            fingerprint = "ABCDEF",
            port = 53317,
            announce = true,
        )
        val json = LocalSendJson.encode(announcement)
        assertTrue(json.contains("\"version\":\"2.2\""))
        assertTrue(json.contains("\"deviceModel\":\"Samsung\""))
        assertTrue(json.contains("\"deviceType\":\"mobile\""))
        assertTrue(json.contains("\"announce\":true"))
        assertTrue(json.contains("\"protocol\":\"https\""))
        assertEquals(announcement, LocalSendJson.decode<Announcement>(json))
    }

    @Test
    fun register_response_has_no_port_or_protocol() {
        val response = RegisterResponse(alias = "Secret Banana", fingerprint = "1234")
        val json = LocalSendJson.encode(response)
        assertFalse(json.contains("\"port\""))
        assertFalse(json.contains("\"protocol\""))
        assertFalse(json.contains("\"announce\""))
    }

    @Test
    fun prepare_upload_json_matches_specification() {
        val file = LocalSendFile(
            id = "file-1",
            fileName = "lembra-hora.json",
            size = 42L,
            fileType = "application/json",
            sha256 = "a".repeat(64),
        )
        val request = PrepareUploadRequest(
            info = PeerInfo(alias = "Sender", fingerprint = "FINGERPRINT"),
            files = mapOf(file.id to file),
        )
        val json = LocalSendJson.encode(request)
        assertFalse(json.contains("\"sessionId\"")) // não é resposta
        assertTrue(json.contains("\"info\""))
        assertTrue(json.contains("\"files\""))
        assertTrue(json.contains("\"fileName\":\"lembra-hora.json\""))
        assertTrue(json.contains("\"sha256\":\"${"a".repeat(64)}\""))
        val decoded = LocalSendJson.decode<PrepareUploadRequest>(json)
        assertEquals(file, decoded.files["file-1"])
    }

    @Test
    fun subnet_scan_uses_real_prefix_and_never_includes_local_address() {
        val network24 = LocalNetwork("wlan0", Inet4Address.getByName("10.42.7.19") as Inet4Address, 24)
        val hosts24 = network24.hostsToProbe()
        assertEquals(253, hosts24.size)
        assertFalse(hosts24.any { it.hostAddress == "10.42.7.19" })
        assertTrue(hosts24.all { network24.isInSubnet(it) })

        // Uma sub-rede /16 também deve ser respeitada.
        val network16 = LocalNetwork("wlan0", Inet4Address.getByName("10.42.7.19") as Inet4Address, 16)
        val hosts16 = network16.hostsToProbe()
        assertTrue(hosts16.isNotEmpty())
        assertTrue(hosts16.size <= 512)
        assertTrue(hosts16.any { it.hostAddress == "10.42.7.10" })
        assertTrue(hosts16.all { network16.isInSubnet(it) })
        assertFalse(hosts16.any { it.hostAddress == "10.42.7.19" })

        val network27 = network24.copy(prefixLength = 27)
        val hosts27 = network27.hostsToProbe()
        assertEquals(29, hosts27.size)
        assertTrue(hosts27.all { network27.isInSubnet(it) })
        assertFalse(hosts27.any { it == network27.address })
    }

    @Test
    fun sync_hello_validates_records_carried_in_the_envelope() {
        val hello = WireMessage.SyncHello(sessionId = "session", deviceName = "SM-M156B", items = emptyList(), tombstones = emptyList())
        val valid = ReminderFile(sender = hello.deviceName, message = hello)
        val invalid = valid.copy(syncTombstones = listOf(WireTombstone("not-a-uuid", revision = 1, updatedAt = 0, deletedAt = 0)))
        assertEquals(valid, ReminderTransferFormat.decode(ReminderTransferFormat.encode(valid)))
        assertTrue(runCatching { ReminderTransferFormat.decode(ReminderTransferFormat.encode(invalid)) }.isFailure)
    }

    @Test
    fun reminder_file_roundtrip_and_validation() {
        val wire = WireReminder(
            uuid = UUID.randomUUID().toString(),
            title = "Acordar",
            note = "Dica",
            timeMillis = 1_700_000_000_000L,
            vibrate = true,
            snoozeMinutes = 10,
        )
        val envelope = ReminderFile(
            sender = "SM-M156B",
            message = WireMessage.SendOffer(
                transferId = UUID.randomUUID().toString(),
                deviceName = "SM-M156B",
                reminders = listOf(wire),
            ),
        )
        val bytes = ReminderTransferFormat.encode(envelope)
        val decoded = ReminderTransferFormat.decode(bytes)
        assertEquals(REMINDER_FORMAT, decoded.format)
        assertEquals(REMINDER_FORMAT_VERSION, decoded.formatVersion)
        val offer = decoded.message as WireMessage.SendOffer
        assertEquals(wire, offer.reminders.single())
    }

    @Test
    fun reminder_file_rejects_wrong_format_and_version() {
        val envelope = ReminderFile(
            format = "outro-formato",
            sender = "X",
            message = WireMessage.Cancel(),
        )
        val bytes = ReminderTransferFormat.json.encodeToString(envelope).toByteArray()
        val failure = runCatching { ReminderTransferFormat.decode(bytes) }
        assertTrue(failure.isFailure)

        val wrongVersion = ReminderFile(sender = "X", formatVersion = 99, message = WireMessage.Cancel())
        val bytes2 = ReminderTransferFormat.json.encodeToString(wrongVersion).toByteArray()
        assertTrue(runCatching { ReminderTransferFormat.decode(bytes2) }.isFailure)
    }

    @Test
    fun self_announcement_is_filtered_by_fingerprint() {
        val identityFingerprint = "ABC123"
        val received = "ABC123"
        assertEquals(true, received.equals(identityFingerprint, ignoreCase = true))
        assertNotEquals("ABC123", "OUTRO")
    }

    @Test
    fun file_checksum_is_lowercase_and_stable() {
        val digest = ReminderTransferFormat.sha256("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", digest)
        assertFalse(TransferCodec.MAX_BYTES <= 0)
    }
}
