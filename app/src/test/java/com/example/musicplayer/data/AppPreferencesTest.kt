package com.example.musicplayer.data

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito
import org.mockito.Mockito.`when`

class AppPreferencesTest {

    private lateinit var mockContext: Context
    private lateinit var mockPrefs: SharedPreferences
    private lateinit var mockEditor: SharedPreferences.Editor

    @Before
    fun setUp() {
        mockContext = Mockito.mock(Context::class.java)
        mockPrefs = Mockito.mock(SharedPreferences::class.java)
        mockEditor = Mockito.mock(SharedPreferences.Editor::class.java)

        `when`(mockContext.getSharedPreferences(eq("music_player_settings"), anyInt())).thenReturn(mockPrefs)
        `when`(mockPrefs.edit()).thenReturn(mockEditor)
        `when`(mockEditor.putBoolean(anyString(), anyBoolean())).thenReturn(mockEditor)
        `when`(mockEditor.putString(anyString(), anyString())).thenReturn(mockEditor)
    }

    @Test
    fun testThemeModeEnumLabels() {
        assertEquals("Segui il sistema", ThemeMode.SYSTEM.label)
        assertEquals("Tema chiaro", ThemeMode.LIGHT.label)
        assertEquals("Tema scuro", ThemeMode.DARK.label)
    }

    @Test
    fun testDefaultValuesWhenPrefsAreEmpty() {
        `when`(mockPrefs.getBoolean(eq("autoplay_enabled"), eq(true))).thenReturn(true)
        `when`(mockPrefs.getBoolean(eq("gapless_playback_enabled"), eq(false))).thenReturn(false)
        `when`(mockPrefs.getBoolean(eq("dynamic_color"), eq(false))).thenReturn(false)
        `when`(mockPrefs.getString(eq("theme_mode"), eq(ThemeMode.SYSTEM.name))).thenReturn(ThemeMode.SYSTEM.name)
        `when`(mockPrefs.getString(eq("audio_source_mode"), eq(AudioSourceMode.INTELLIGENT.name))).thenReturn(AudioSourceMode.INTELLIGENT.name)
        `when`(mockPrefs.getStringSet(eq("custom_folders"), eq(emptySet()))).thenReturn(emptySet())

        val appPrefs = AppPreferences(mockContext)

        assertTrue("L'autoplay deve essere abilitato di default", appPrefs.isAutoplayEnabled())
        assertFalse("La riproduzione senza pause deve essere disabilitata di default", appPrefs.isGaplessPlaybackEnabled())
        assertFalse("Il colore dinamico deve essere disabilitato di default per preservare l'identità cromatica dell'icona", appPrefs.isDynamicColorEnabled())
        assertEquals("Il tema deve essere SYSTEM di default", ThemeMode.SYSTEM, appPrefs.getThemeMode())
        assertEquals("La modalità sorgente deve essere INTELLIGENT di default", AudioSourceMode.INTELLIGENT, appPrefs.getAudioSourceMode())
        assertTrue("Le cartelle personalizzate devono essere vuote di default", appPrefs.getCustomFolders().isEmpty())
    }

    @Test
    fun testAudioSourceModeFallbackOnInvalidString() {
        `when`(mockPrefs.getString(eq("audio_source_mode"), anyString())).thenReturn("INVALID_UNKNOWN_MODE")

        val appPrefs = AppPreferences(mockContext)
        assertEquals("Un valore sconosciuto deve ricadere su INTELLIGENT di default", AudioSourceMode.INTELLIGENT, appPrefs.getAudioSourceMode())
    }

    @Test
    fun testThemeModeFallbackOnInvalidString() {
        `when`(mockPrefs.getString(eq("theme_mode"), anyString())).thenReturn("INVALID_UNKNOWN_THEME")

        val appPrefs = AppPreferences(mockContext)
        assertEquals("Un valore sconosciuto deve ricadere sul tema SYSTEM di default", ThemeMode.SYSTEM, appPrefs.getThemeMode())
    }

    @Test
    fun testSettersInvokeEditor() {
        `when`(mockEditor.putStringSet(anyString(), Mockito.anySet())).thenReturn(mockEditor)
        val appPrefs = AppPreferences(mockContext)

        appPrefs.setAutoplayEnabled(false)
        Mockito.verify(mockEditor).putBoolean("autoplay_enabled", false)

        appPrefs.setGaplessPlaybackEnabled(true)
        Mockito.verify(mockEditor).putBoolean("gapless_playback_enabled", true)

        appPrefs.setThemeMode(ThemeMode.DARK)
        Mockito.verify(mockEditor).putString("theme_mode", ThemeMode.DARK.name)

        appPrefs.setDynamicColorEnabled(false)
        Mockito.verify(mockEditor).putBoolean("dynamic_color", false)

        appPrefs.setAudioSourceMode(AudioSourceMode.MUSIC_ONLY)
        Mockito.verify(mockEditor).putString("audio_source_mode", AudioSourceMode.MUSIC_ONLY.name)

        appPrefs.setCustomFolders(setOf("Download/"))
        Mockito.verify(mockEditor).putStringSet("custom_folders", setOf("Download/"))
    }

    @Test
    fun testAppLanguageDefaultAndFallback() {
        `when`(mockPrefs.getString(eq("app_language"), eq(AppLanguage.SYSTEM.name))).thenReturn(AppLanguage.SYSTEM.name)
        val appPrefs = AppPreferences(mockContext)
        assertEquals("La lingua deve essere SYSTEM di default", AppLanguage.SYSTEM, appPrefs.getAppLanguage())

        `when`(mockPrefs.getString(eq("app_language"), anyString())).thenReturn("INVALID_LANG")
        assertEquals("Un valore sconosciuto deve ricadere su SYSTEM", AppLanguage.SYSTEM, appPrefs.getAppLanguage())
    }

    @Test
    fun testSetAppLanguage() {
        val appPrefs = AppPreferences(mockContext)
        appPrefs.setAppLanguage(AppLanguage.ENGLISH)
        Mockito.verify(mockEditor).putString("app_language", AppLanguage.ENGLISH.name)

        appPrefs.setAppLanguage(AppLanguage.ITALIAN)
        Mockito.verify(mockEditor).putString("app_language", AppLanguage.ITALIAN.name)
    }

    @Test
    fun testIgnoredDuplicateKeys() {
        `when`(mockEditor.putStringSet(anyString(), Mockito.anySet())).thenReturn(mockEditor)
        `when`(mockEditor.remove(anyString())).thenReturn(mockEditor)
        `when`(mockPrefs.getStringSet(eq("ignored_duplicate_keys"), eq(emptySet()))).thenReturn(setOf("1:2"))

        val appPrefs = AppPreferences(mockContext)
        assertEquals(setOf("1:2"), appPrefs.getIgnoredDuplicateKeys())

        appPrefs.addIgnoredDuplicateKeys(listOf("3:4"))
        Mockito.verify(mockEditor).putStringSet("ignored_duplicate_keys", setOf("1:2", "3:4"))

        appPrefs.removeIgnoredDuplicateKeys(listOf("1:2"))
        Mockito.verify(mockEditor).putStringSet("ignored_duplicate_keys", emptySet())

        appPrefs.clearIgnoredDuplicateKeys()
        Mockito.verify(mockEditor).remove("ignored_duplicate_keys")
    }

    @Test
    fun testIndependentSectionViewModesDefaultsAndPersistence() {
        val appPrefs = AppPreferences(mockContext)
        assertEquals(SectionViewMode.LIST, appPrefs.getTracksViewMode())
        assertEquals(SectionViewMode.GRID_2, appPrefs.getAlbumsViewMode())
        assertEquals(SectionViewMode.LIST, appPrefs.getPlaylistsViewMode())

        appPrefs.setTracksViewMode(SectionViewMode.GRID_3)
        Mockito.verify(mockEditor).putString("tracks_view_mode", SectionViewMode.GRID_3.name)

        appPrefs.setAlbumsViewMode(SectionViewMode.LIST)
        Mockito.verify(mockEditor).putString("albums_view_mode", SectionViewMode.LIST.name)

        appPrefs.setPlaylistsViewMode(SectionViewMode.GRID_4)
        Mockito.verify(mockEditor).putString("playlists_view_mode", SectionViewMode.GRID_4.name)

        `when`(mockPrefs.getString(eq("tracks_view_mode"), anyString())).thenReturn("INVALID")
        assertEquals(SectionViewMode.LIST, appPrefs.getTracksViewMode())
    }
}
