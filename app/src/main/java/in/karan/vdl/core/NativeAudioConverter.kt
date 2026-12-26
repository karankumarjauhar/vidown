package `in`.karan.vdl.core

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import `in`.karan.vdl.model.AudioFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

object NativeAudioConverter {

    fun convertFileToAudio(
        inputFile: File,
        outputFile: File,
        audioFormat: AudioFormat,
        bitrateKbps: Int,
        title: String? = null,
        cancelFlag: AtomicBoolean,
        onProgress: (phase: String, percent: Int) -> Unit
    ) {
        if (audioFormat == AudioFormat.M4A) {
            if (tryRemuxToM4a(inputFile, outputFile, cancelFlag, onProgress)) {
                return
            }
        }
        decodeAndEncodeMp3(
            inputFile = inputFile,
            outputFile = outputFile,
            bitrateKbps = bitrateKbps,
            title = title,
            cancelFlag = cancelFlag,
            onProgress = onProgress
        )
    }

    private fun tryRemuxToM4a(
        inputFile: File,
        outputFile: File,
        cancelFlag: AtomicBoolean,
        onProgress: (phase: String, percent: Int) -> Unit
    ): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            val audioTrack = findAudioTrack(extractor) ?: return false
            val format = extractor.getTrackFormat(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            if (!mime.startsWith("audio/mp4a")) return false

            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            extractor.selectTrack(audioTrack)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(format)
            muxer.start()

            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            var lastPct = -1

            while (true) {
                if (cancelFlag.get()) throw InterruptedException("Canceled")
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(outTrack, buffer, info)
                if (durationUs > 0) {
                    val pct = ((info.presentationTimeUs * 100L) / durationUs).toInt().coerceIn(0, 99)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress("M4A extract: $pct%", pct)
                    }
                }
                extractor.advance()
            }
            muxer.stop()
            outputFile.exists() && outputFile.length() > 0L
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Throwable) {
            outputFile.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeAndEncodeMp3(
        inputFile: File,
        outputFile: File,
        bitrateKbps: Int,
        title: String?,
        cancelFlag: AtomicBoolean,
        onProgress: (phase: String, percent: Int) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var nativeLame: AndroidLame? = null
        var javaLame: Lame? = null
        var javaGfp: de.sciss.jump3r.mp3.LameGlobalFlags? = null
        var outStream: BufferedOutputStream? = null

        try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackIndex = findAudioTrack(extractor)
                ?: error("Is file me audio track nahi mila")

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Audio format read nahi ho paaya")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            extractor.selectTrack(trackIndex)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            var channels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var encoderReady = false
            var useNative = false
            var lastPct = -1

            var interleavedBuf = ShortArray(16384)
            var leftBuf = IntArray(8192)
            var rightBuf = IntArray(8192)
            var mp3Buf = ByteArray(24576)

            outStream = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)

            fun ensureEncoder(sr: Int, ch: Int) {
                if (encoderReady) return
                sampleRate = sr.coerceIn(8000, 48000)
                channels = if (ch >= 2) 2 else 1

                // Primary: ultra-fast native C libmp3lame (~15x faster than pure Java)
                nativeLame = try {
                    LameBuilder()
                        .setInSampleRate(sampleRate)
                        .setOutSampleRate(sampleRate)
                        .setOutChannels(channels)
                        .setOutBitrate(bitrateKbps)
                        .setQuality(5)
                        .setMode(if (channels == 1) LameBuilder.Mode.MONO else LameBuilder.Mode.JSTEREO)
                        .setVbrMode(LameBuilder.VbrMode.VBR_OFF)
                        .apply {
                            if (!title.isNullOrBlank()) {
                                setId3tagTitle(title)
                                setId3tagArtist("vidown")
                            }
                        }
                        .build()
                } catch (_: Throwable) {
                    null
                }

                if (nativeLame != null) {
                    useNative = true
                } else {
                    // Fallback: pure-Java LAME (fast quality=7) for devices where legacy .so can't load
                    val pair = createJavaLame(sampleRate, channels, bitrateKbps, title)
                    javaLame = pair.first
                    javaGfp = pair.second
                    useNative = false
                }
                encoderReady = true
            }

            onProgress("MP3 ban raha hai...", 0)

            while (!outputDone) {
                if (cancelFlag.get()) throw InterruptedException("Canceled")

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        val sr = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else sampleRate
                        val ch = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else channels
                        ensureEncoder(sr, ch)
                    }
                    outIdx >= 0 -> {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        if (bufferInfo.size > 0) {
                            ensureEncoder(sampleRate, channels)
                            val outBuf = codec.getOutputBuffer(outIdx)!!
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)

                            val shortCount = bufferInfo.size / 2
                            val frames = shortCount / channels
                            if (frames > 0) {
                                val neededMp3 = (1.25 * frames + 7200).toInt()
                                if (mp3Buf.size < neededMp3) mp3Buf = ByteArray(neededMp3)

                                val encoded = if (useNative) {
                                    if (interleavedBuf.size < shortCount) {
                                        interleavedBuf = ShortArray(shortCount)
                                    }
                                    outBuf.asShortBuffer().get(interleavedBuf, 0, shortCount)
                                    if (channels == 1) {
                                        nativeLame!!.encode(interleavedBuf, interleavedBuf, frames, mp3Buf)
                                    } else {
                                        nativeLame!!.encodeBufferInterLeaved(interleavedBuf, frames, mp3Buf)
                                    }
                                } else {
                                    if (leftBuf.size < frames) {
                                        leftBuf = IntArray(frames)
                                        rightBuf = IntArray(frames)
                                    }
                                    for (i in 0 until frames) {
                                        val l = outBuf.short.toInt() shl 16
                                        leftBuf[i] = l
                                        rightBuf[i] = if (channels >= 2) (outBuf.short.toInt() shl 16) else l
                                    }
                                    javaLame!!.lame_encode_buffer_int(
                                        javaGfp, leftBuf, rightBuf, frames, mp3Buf, 0, mp3Buf.size
                                    )
                                }
                                if (encoded > 0) {
                                    outStream.write(mp3Buf, 0, encoded)
                                }
                            }

                            if (durationUs > 0) {
                                val pct = ((bufferInfo.presentationTimeUs * 100L) / durationUs).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(
                                        if (useNative) "Fast MP3: $pct%" else "MP3 convert: $pct%",
                                        pct
                                    )
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }

            if (encoderReady) {
                val flushed = if (useNative) {
                    nativeLame!!.flush(mp3Buf)
                } else {
                    javaLame!!.lame_encode_flush(javaGfp, mp3Buf, 0, mp3Buf.size)
                }
                if (flushed > 0) outStream.write(mp3Buf, 0, flushed)
            }
            outStream.flush()
            check(outputFile.exists() && outputFile.length() > 0L) { "MP3 output khaali hai" }
        } catch (t: Throwable) {
            outputFile.delete()
            throw t
        } finally {
            runCatching { outStream?.close() }
            nativeLame?.let { runCatching { it.close() } }
            val jl = javaLame
            val jg = javaGfp
            if (jl != null && jg != null) runCatching { jl.lame_close(jg) }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun createJavaLame(
        sampleRate: Int,
        channels: Int,
        bitrateKbps: Int,
        title: String?
    ): Pair<Lame, de.sciss.jump3r.mp3.LameGlobalFlags> {
        val lame = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()
        val rv = Reservoir()
        val tak = Takehiro()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        gfp.num_channels = channels
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = sampleRate
        gfp.brate = bitrateKbps
        gfp.quality = 7 // fast mode for fallback pure-Java encoding
        gfp.VBR = VbrMode.vbr_off
        gfp.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO

        if (!title.isNullOrBlank()) {
            id3.id3tag_init(gfp)
            id3.id3tag_add_v2(gfp)
            id3.id3tag_set_title(gfp, title)
            id3.id3tag_set_artist(gfp, "vidown")
        }

        val rc = lame.lame_init_params(gfp)
        check(rc >= 0) { "MP3 encoder init failed ($rc)" }
        return lame to gfp
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }
}
