package org.localsend.android

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.localsend.android.data.FileStorageHelper
import org.localsend.android.protocol.DeviceType
import org.localsend.android.protocol.FileDto
import org.localsend.android.protocol.MulticastDto
import org.localsend.android.protocol.PeerDevice
import org.localsend.android.protocol.PrepareUploadRequestDto
import org.localsend.android.protocol.PrepareUploadResponseDto
import org.localsend.android.protocol.RegisterDto

class ProtocolSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun multicastDtoRoundTripMatchesLocalSendV2() {
        val dto = MulticastDto(
            alias = "Swift Mango",
            version = "2.0",
            deviceModel = "Pixel 8",
            deviceType = DeviceType.mobile,
            fingerprint = "abc123",
            port = 53317,
            protocol = "https",
            download = false,
            announce = true
        )
        val encoded = json.encodeToString(dto)
        assertTrue(encoded.contains("\"version\":\"2.0\""))
        assertTrue(encoded.contains("\"announce\":true"))
        val decoded = json.decodeFromString<MulticastDto>(encoded)
        assertEquals(dto, decoded)
    }

    @Test
    fun prepareUploadRequestAndResponseRoundTrip() {
        val req = PrepareUploadRequestDto(
            info = RegisterDto(
                alias = "MacBook Pro",
                version = "2.0",
                deviceModel = "macOS",
                deviceType = DeviceType.desktop,
                fingerprint = "mac-fp-1",
                port = 53317,
                protocol = "https"
            ),
            files = mapOf(
                "file1" to FileDto(
                    id = "file1",
                    fileName = "photo.jpg",
                    size = 1048576L,
                    fileType = "image/jpeg"
                ),
                "text1" to FileDto(
                    id = "text1",
                    fileName = "message.txt",
                    size = 11L,
                    fileType = "text/plain",
                    preview = "Hello World"
                )
            )
        )
        val rawReq = json.encodeToString(req)
        val parsedReq = json.decodeFromString<PrepareUploadRequestDto>(rawReq)
        assertEquals("MacBook Pro", parsedReq.info.alias)
        assertEquals("Hello World", parsedReq.files["text1"]?.preview)

        val resp = PrepareUploadResponseDto(
            sessionId = "sess-42",
            files = mapOf("file1" to "tok-1", "text1" to "tok-2")
        )
        val parsedResp = json.decodeFromString<PrepareUploadResponseDto>(json.encodeToString(resp))
        assertEquals("sess-42", parsedResp.sessionId)
        assertEquals("tok-1", parsedResp.files["file1"])
    }

    @Test
    fun peerShortIdUsesLastOctet() {
        val peer = PeerDevice(
            ip = "192.168.1.42",
            port = 53317,
            protocol = "https",
            alias = "Test",
            deviceModel = "iPhone",
            deviceType = DeviceType.mobile,
            fingerprint = "fp"
        )
        assertEquals("#42", peer.shortId)
    }

    @Test
    fun formatBytesFormatsReadableUnits() {
        assertEquals("512 B", FileStorageHelper.formatBytes(512))
        assertEquals("1.5 KB", FileStorageHelper.formatBytes(1536))
        assertEquals("2.0 MB", FileStorageHelper.formatBytes(2L * 1024 * 1024))
    }
}
