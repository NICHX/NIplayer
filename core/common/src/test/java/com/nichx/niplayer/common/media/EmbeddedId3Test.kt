package com.nichx.niplayer.common.media

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbeddedId3Test {

    @Test
    fun `解析 ID3v2_3 USLT 与 APIC`() {
        val image = byteArrayOf(1, 2, 3, 4, 5)
        val tag = id3Tag(
            version = 3,
            frames = id3Frame("USLT", 3, usltPayload("[00:01.00]Hello")) +
                id3Frame("APIC", 3, apicPayload(image)),
        )
        assertEquals("[00:01.00]Hello", EmbeddedId3.parseUslt(tag))
        assertArrayEquals(image, EmbeddedId3.parseFirstApic(tag))
        assertEquals(tag.size, EmbeddedId3.tagTotalSize(tag))
    }

    @Test
    fun `APIC 优先返回封面类型 3`() {
        val other = byteArrayOf(9, 9, 9)
        val front = byteArrayOf(7, 7, 7)
        val tag = id3Tag(
            version = 4,
            frames = id3Frame("APIC", 4, apicPayload(other, pictureType = 4)) +
                id3Frame("APIC", 4, apicPayload(front, pictureType = 3)),
        )
        assertArrayEquals(front, EmbeddedId3.parseFirstApic(tag))
    }

    @Test
    fun `非法标签返回 null`() {
        assertNull(EmbeddedId3.parseUslt(byteArrayOf(0, 1, 2)))
        assertNull(EmbeddedId3.parseFirstApic("ID3".toByteArray()))
        assertNull(EmbeddedId3.tagTotalSize(byteArrayOf(1, 2, 3, 4)))
    }

    @Test
    fun `识别冷门容器头`() {
        val aiff = "FORM????AIFF".toByteArray()
        assertEquals(EmbeddedAudioContainers.Kind.AIFF, EmbeddedAudioContainers.detect(aiff))
        val dsf = "DSD ".toByteArray() + ByteArray(32)
        assertEquals(EmbeddedAudioContainers.Kind.DSF, EmbeddedAudioContainers.detect(dsf))
        val dff = "FRM8".toByteArray() + ByteArray(8) + "DSD ".toByteArray()
        assertEquals(EmbeddedAudioContainers.Kind.DFF, EmbeddedAudioContainers.detect(dff))
        assertNull(EmbeddedAudioContainers.detect("fLaC".toByteArray() + ByteArray(16)))
    }

    private fun usltPayload(lyrics: String): ByteArray = ByteArrayOutputStream().apply {
        write(3) // UTF-8
        write("eng".toByteArray(Charsets.US_ASCII))
        write(0)
        write(lyrics.toByteArray(Charsets.UTF_8))
    }.toByteArray()

    private fun apicPayload(image: ByteArray, pictureType: Int = 3): ByteArray =
        ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("image/png".toByteArray(Charsets.US_ASCII))
            write(0)
            write(pictureType)
            write(0) // 空描述
            write(image)
        }.toByteArray()

    private fun id3Tag(version: Int, frames: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(version.toByte(), 0, 0))
            write(syncSafe(frames.size))
            write(frames)
        }.toByteArray()

    private fun id3Frame(id: String, version: Int, payload: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            write(id.toByteArray(Charsets.US_ASCII))
            write(if (version == 4) syncSafe(payload.size) else int32(payload.size))
            write(byteArrayOf(0, 0))
            write(payload)
        }.toByteArray()

    private fun syncSafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )

    private fun int32(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )
}
