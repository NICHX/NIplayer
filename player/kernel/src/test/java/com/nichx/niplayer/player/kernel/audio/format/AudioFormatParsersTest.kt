package com.nichx.niplayer.player.kernel.audio.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFormatParsersTest {

    @Test
    fun `解析 AIFF 头信息`() {
        val bytes = buildAiffBytes()
        val info = AiffParser.parse(bytes)
        assertNotNull(info)
        assertEquals(2, info!!.channels)
        assertEquals(44_100, info.sampleRateHz)
        assertEquals(16, info.bitsPerSample)
        assertEquals(100L, info.frameCount)
        assertEquals(400L, info.dataLength)
        assertFalse(info.littleEndian)
    }

    @Test
    fun `解析 DSF 头信息`() {
        val bytes = buildDsfBytes()
        val info = DsdParser.parseDsf(bytes)
        assertNotNull(info)
        assertEquals(2, info!!.channels)
        assertEquals(2_822_400, info.sampleRateHz)
        assertEquals(1_000L, info.sampleCount)
        assertEquals(4096, info.blockSizePerChannel)
        assertTrue(info.lsbFirst)
    }

    @Test
    fun `解析 DFF 头信息`() {
        val bytes = buildDffBytes()
        val info = DsdParser.parseDff(bytes)
        assertNotNull(info)
        assertEquals(2, info!!.channels)
        assertEquals(2_822_400, info.sampleRateHz)
        assertEquals(4096, info.blockSizePerChannel)
        assertFalse(info.lsbFirst)
    }

    @Test
    fun `解析 CUE 并展开多轨时间与标题`() {
        val cue = """
            REM GENRE Pop
            PERFORMER "Album Artist"
            TITLE "Album Title"
            FILE "album.flac" WAVE
              TRACK 01 AUDIO
                TITLE "First Song"
                PERFORMER "Singer A"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Second Song"
                INDEX 01 03:12:37
        """.trimIndent()
        val sheet = CueParser.parse(cue, fileDurationMs = 240_000L)
        assertEquals("Album Title", sheet.title)
        assertEquals("Album Artist", sheet.performer)
        assertEquals(2, sheet.tracks.size)
        assertEquals("First Song", sheet.tracks[0].title)
        assertEquals("Singer A", sheet.tracks[0].performer)
        assertEquals("album.flac", sheet.tracks[0].file)
        assertEquals(0L, sheet.tracks[0].startMs)
        assertEquals(192_493L, sheet.tracks[0].endMs)
        assertEquals(192_493L, sheet.tracks[1].startMs)
        assertEquals("Album Artist", sheet.tracks[1].performer)
        assertEquals(240_000L, sheet.tracks[1].endMs)
    }

    @Test
    fun `CUE 时间格式与音频文件选择`() {
        assertEquals(65_000L, CueParser.parseTimeMs("01:05:00"))
        assertEquals(192_493L, CueParser.parseTimeMs("03:12:37"))
        val picked = CueParser.chooseAudioFile(
            "album.cue",
            "Album.flac",
            listOf("cover.jpg", "album.flac", "album.cue"),
        )
        assertEquals("album.flac", picked)
    }

    private fun buildAiffBytes(): ByteArray {
        val commPayload = ByteArray(18)
        commPayload[0] = 0
        commPayload[1] = 2 // channels
        commPayload[2] = 0
        commPayload[3] = 0
        commPayload[4] = 0
        commPayload[5] = 100 // frames
        commPayload[6] = 0
        commPayload[7] = 16 // bits
        // 44100 Hz extended 80-bit: 40 0E AC 44 00 00 00 00 00 00
        val rateBytes = byteArrayOf(0x40, 0x0E, 0xAC.toByte(), 0x44, 0, 0, 0, 0, 0, 0)
        rateBytes.copyInto(commPayload, 8)
        val ssndPayload = ByteArray(8 + 400)
        val out = ArrayList<Byte>()
        fun ascii(s: String) { s.forEach { out.add(it.code.toByte()) } }
        fun u32(v: Long) {
            out.add((v shr 24 and 0xFF).toByte())
            out.add((v shr 16 and 0xFF).toByte())
            out.add((v shr 8 and 0xFF).toByte())
            out.add((v and 0xFF).toByte())
        }
        ascii("FORM")
        u32((4 + 8 + commPayload.size + 8 + ssndPayload.size).toLong())
        ascii("AIFF")
        ascii("COMM")
        u32(commPayload.size.toLong())
        commPayload.forEach(out::add)
        ascii("SSND")
        u32(ssndPayload.size.toLong())
        ssndPayload.forEach(out::add)
        return out.toByteArray()
    }

    private fun buildDsfBytes(): ByteArray {
        val out = ArrayList<Byte>()
        fun ascii(s: String) { s.forEach { out.add(it.code.toByte()) } }
        fun u32(v: Long) {
            out.add((v and 0xFF).toByte())
            out.add((v shr 8 and 0xFF).toByte())
            out.add((v shr 16 and 0xFF).toByte())
            out.add((v shr 24 and 0xFF).toByte())
        }
        fun u64(v: Long) {
            u32(v and 0xFFFFFFFFL)
            u32(v ushr 32)
        }
        ascii("DSD ")
        u64(28)
        u64(28L + 12 + 52 + 12 + 16 - 12) // file size（实际总字节数）
        u64(0) // metadata ptr
        ascii("fmt ")
        u64(52)
        u32(1) // version
        u32(0) // format id
        u32(2) // channel type stereo
        u32(2) // channel num
        u32(2_822_400) // sample rate
        u32(1) // bits per sample
        u64(1_000) // sample count
        u32(4096) // block size
        u32(0) // reserved
        ascii("data")
        u64(12 + 16) // data chunk size
        repeat(16) { out.add(0) }
        return out.toByteArray()
    }

    private fun buildDffBytes(): ByteArray {
        val out = ArrayList<Byte>()
        fun ascii(s: String) { s.forEach { out.add(it.code.toByte()) } }
        fun u32be(v: Long) {
            out.add((v shr 24 and 0xFF).toByte())
            out.add((v shr 16 and 0xFF).toByte())
            out.add((v shr 8 and 0xFF).toByte())
            out.add((v and 0xFF).toByte())
        }
        fun u64be(v: Long) { u32be(v ushr 32); u32be(v and 0xFFFFFFFFL) }
        fun chunk(id: String, payload: ByteArray) {
            ascii(id)
            u64be(payload.size.toLong())
            payload.forEach(out::add)
            if (payload.size % 2 == 1) out.add(0)
        }
        val fsPayload = ByteArray(4)
        val fs = 2_822_400L
        fsPayload[0] = (fs shr 24 and 0xFF).toByte()
        fsPayload[1] = (fs shr 16 and 0xFF).toByte()
        fsPayload[2] = (fs shr 8 and 0xFF).toByte()
        fsPayload[3] = (fs and 0xFF).toByte()
        val chnlPayload = byteArrayOf(0, 2, 'S'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 'T'.code.toByte())
        val propPayload = ArrayList<Byte>()
        "SND ".forEach { propPayload.add(it.code.toByte()) }
        fun addChunk(target: MutableList<Byte>, id: String, payload: ByteArray) {
            id.forEach { target.add(it.code.toByte()) }
            // 8 字节大端 size（12 字节块头 = 4 id + 8 size）
            for (shift in 56 downTo 0 step 8) {
                target.add((payload.size.toLong() ushr shift and 0xFF).toByte())
            }
            payload.forEach { target.add(it) }
            if (payload.size % 2 == 1) target.add(0)
        }
        addChunk(propPayload, "FS  ", fsPayload)
        addChunk(propPayload, "CHNL", chnlPayload)
        val body = ArrayList<Byte>()
        "DSD ".forEach { body.add(it.code.toByte()) }
        chunk("PROP", propPayload.toByteArray()).also { }
        // 重新构造输出：FRM8 + form type + PROP + DSD chunk
        out.clear()
        ascii("FRM8")
        u64be(0)
        ascii("DSD ")
        chunk("PROP", propPayload.toByteArray())
        chunk("DSD ", ByteArray(16))
        return out.toByteArray()
    }
}
