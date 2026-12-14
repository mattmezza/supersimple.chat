package chat.supersimple.app.chat

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.SeekableMuxerOutput
import androidx.media3.muxer.WebmMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Browser recordings can omit the duration and index. Copy the encoded samples
// into a seekable container in the same temporary directory used for playback.
@OptIn(UnstableApi::class)
internal suspend fun seekableWebm(file: File): File = withContext(Dispatchers.IO) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val format = extractor.getTrackFormat(0)
        if (extractor.trackCount != 1 || format.getString(MediaFormat.KEY_MIME) !in listOf("audio/opus", "audio/vorbis") ||
            format.containsKey(MediaFormat.KEY_DURATION) && format.getLong(MediaFormat.KEY_DURATION) > 0) {
            return@withContext file
        }
        extractor.selectTrack(0)
        val output = File.createTempFile("seekable-", ".webm", file.parentFile)
        val buffer = ByteBuffer.allocateDirect(256 * 1024)
        val trackFormat = MediaFormatUtil.createFormatFromMediaFormat(format).buildUpon()
            .setLanguage(format.getString(MediaFormat.KEY_LANGUAGE) ?: "und").build()
        SeekableMuxerOutput.of(output.absolutePath).use { sink ->
            WebmMuxer.Builder(sink).build().use { muxer ->
                val track = muxer.addTrack(trackFormat)
                while (true) {
                    ensureActive()
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    buffer.position(0).limit(size)
                    val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(track, buffer, BufferInfo(extractor.sampleTime, size, flags))
                    extractor.advance()
                }
            }
        }
        output.takeIf { it.length() > 0 } ?: file
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        file
    } finally {
        extractor.release()
    }
}
