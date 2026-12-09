package com.example.musicplayer.data.tagger

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.datatype.BooleanByte
import org.jaudiotagger.tag.datatype.ByteArraySizeTerminated
import org.jaudiotagger.tag.datatype.DataTypes
import org.jaudiotagger.tag.datatype.NumberFixedLength
import org.jaudiotagger.tag.datatype.NumberHashMap
import org.jaudiotagger.tag.datatype.PartOfSet
import org.jaudiotagger.tag.datatype.TextEncodedStringNullTerminated
import org.jaudiotagger.tag.datatype.TextEncodedStringSizeTerminated
import org.jaudiotagger.tag.id3.ID3Tags
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyTIT2
import org.jaudiotagger.tag.images.AndroidArtwork
import org.jaudiotagger.tag.images.Artwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Test

class AudioTagWriterTest {

    @Test
    fun testJaudiotaggerClassesAvailable() {
        val artwork: Artwork = AndroidArtwork()
        assertNotNull(artwork)
        artwork.binaryData = byteArrayOf(1, 2, 3)
        artwork.mimeType = "image/jpeg"
        assertNotNull(artwork.binaryData)
        assertNotNull(FieldKey.TITLE)
        assertNotNull(FieldKey.ARTIST)
        assertNotNull(FieldKey.ALBUM)
        assertNotNull(FieldKey.ALBUM_ARTIST)
        assertNotNull(FieldKey.YEAR)
        assertNotNull(FieldKey.TRACK)
        assertNotNull(FieldKey.DISC_NO)
        assertNotNull(FieldKey.GENRE)
        assertNotNull(FieldKey.LYRICS)
    }

    @Test
    fun testId3TagsCopyObjectSupportsCoreDatatypesAndV23ToV24Conversion() {
        val dummyBody = FrameBodyTIT2()
        val datatypes = listOf(
            NumberHashMap(DataTypes.OBJ_TEXT_ENCODING, dummyBody, 1),
            TextEncodedStringSizeTerminated(DataTypes.OBJ_TEXT, dummyBody),
            TextEncodedStringNullTerminated(DataTypes.OBJ_DESCRIPTION, dummyBody),
            ByteArraySizeTerminated(DataTypes.OBJ_PICTURE_DATA, dummyBody),
            PartOfSet(DataTypes.OBJ_TEXT, dummyBody),
            BooleanByte(DataTypes.OBJ_TEXT, dummyBody, 0),
            NumberFixedLength(DataTypes.OBJ_NUMBER, dummyBody, 1)
        )
        datatypes.forEach { original ->
            val copied = ID3Tags.copyObject(original)
            assertNotNull("ID3Tags.copyObject deve clonare ${original.javaClass.simpleName}", copied)
            assertNotSame(original, copied)
            assertEquals(original.javaClass, copied.javaClass)
        }

        val v23 = ID3v23Tag().apply {
            setField(FieldKey.TITLE, "Track Title")
            setField(FieldKey.ARTIST, "Artist Name")
            setField(FieldKey.ALBUM, "Album Title")
            setField(FieldKey.TRACK, "3")
        }
        val convertedV24 = ID3v24Tag(v23)
        assertEquals("Track Title", convertedV24.getFirst(FieldKey.TITLE))
        assertEquals("Artist Name", convertedV24.getFirst(FieldKey.ARTIST))
        assertEquals("Album Title", convertedV24.getFirst(FieldKey.ALBUM))
    }
}
