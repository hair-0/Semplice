package app.semplice.player

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.library.FileTags
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.library.TrackTags
import app.semplice.player.sources.AudioType
import com.kyant.taglib.TagLib
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** All inputs are local synthetic tones. No original-file backup directory is granted. */
class TagRoundTripDeviceTest : PlaybackDeviceFixture() {
    private fun image(color: Int): ByteArray {
        val pixels = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        return try {
            pixels.eraseColor(color)
            ByteArrayOutputStream().use {
                check(pixels.compress(Bitmap.CompressFormat.JPEG, 94, it))
                it.toByteArray()
            }
        } finally { pixels.recycle() }
    }

    private fun roundTrip(type: AudioType): Unit = runBlocking(Dispatchers.IO) {
        val uri = fixture("qa." + type.extension, type.mime)
        val writer = FileTags(context, backup = { _, _, _ -> error("Ordinary saves must not request a backup") })
        val track = requireNotNull(graph.library.track(trackId(uri)))
        val other = uri.buildUpon().appendPath("123").build()
        assertFalse(writer.sameFile(track, other))
        assertTrue(writer.writeAccess(track, null).writable)
        assertTrue(writer.info(track).canWriteFormat)
        fun descriptor() = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")).detachFd()
        val before = requireNotNull(writer.pictureStamp(track))
        val red = image(0xffee1122.toInt())
        val blue = image(0xff1555ef.toInt())
        val tags = TrackTags("测试 $type", "QA", "Lab")
        writer.write(track, uri, tags) {}
        writer.write(track, uri, tags, cover = red, textFields = emptySet(), replaceArtwork = before) {}
        val updated = requireNotNull(writer.pictureStamp(track))
        assertNotEquals(before, updated)
        val conflict = runCatching {
            writer.write(track, uri, tags, cover = blue, textFields = emptySet(), replaceArtwork = before) {}
        }.exceptionOrNull()
        assertEquals(TagWriteFailure.FILE_CHANGED, (conflict as? TagWriteException)?.failure)
        assertArrayEquals(red, requireNotNull(TagLib.getPictures(descriptor())).first().data)
        writer.write(track, uri, tags, cover = blue, textFields = emptySet(), replaceArtwork = updated) {}
        assertArrayEquals(blue, requireNotNull(TagLib.getPictures(descriptor())).first().data)
        val props = requireNotNull(TagLib.getMetadata(descriptor(), false)).propertyMap
        assertEquals(tags.title, props["TITLE"]?.firstOrNull())
        assertEquals(tags.artist, props["ARTIST"]?.firstOrNull())
        assertEquals(tags.album, props["ALBUM"]?.firstOrNull())
        assertFalse(writer.info(track).recovery)
        // Opt in for an independent desktop reader. Only the synthetic fixtures are exported.
        if (InstrumentationRegistry.getArguments().getString("qaExport") == "1") {
            val directory = context.cacheDir.resolve("qa-tags")
            check(directory.isDirectory || directory.mkdirs())
            val output = directory.resolve("verified." + type.extension)
            requireNotNull(context.contentResolver.openInputStream(uri)).use { src ->
                output.outputStream().use { src.copyTo(it) }
            }
            directory.resolve("cover.jpg").writeBytes(blue)
        }
    }

    @Test fun mp3() = roundTrip(AudioType.MP3)
    @Test fun flac() = roundTrip(AudioType.FLAC)
    @Test fun m4a() = roundTrip(AudioType.M4A)
    @Test fun oggVorbis() = roundTrip(AudioType.OGG)
    @Test fun opus() = roundTrip(AudioType.OPUS)
    @Test fun wave() = roundTrip(AudioType.WAV)
}
