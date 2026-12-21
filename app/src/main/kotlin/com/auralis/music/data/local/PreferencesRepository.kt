package com.auralis.music.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.LyricStyle
import com.auralis.music.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.auralisDataStore: DataStore<Preferences> by preferencesDataStore(name = "auralis_prefs")

data class UserPreferences(
    val isLoaded: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val userName: String = "",
    val profilePicPath: String = "",
    val memberNumber: String = "",
    val joinedDateText: String = "",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val blurStyle: BlurStyle = BlurStyle.LIQUID_MESH,
    val lyricStyle: LyricStyle = LyricStyle.LUMINOUS,
    val dynamicAlbumColors: Boolean = true,
    val animatedBannerEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val squigglySeekBar: Boolean = true,
    val audioQuality: AudioQualityPref = AudioQualityPref.HIGH,
    val eqPreset: EqPreset = EqPreset.AURORA_WIDE,
    val bassBoostStrength: Int = 250,
    val playbackSpeed: Float = 1.0f,
    val crossfadeEnabled: Boolean = false,
    val crossfadeDurationSec: Int = 5,
    val recentSearches: List<String> = emptyList()
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val USER_NAME = stringPreferencesKey("user_name")
        val PROFILE_PIC_PATH = stringPreferencesKey("profile_pic_path")
        val MEMBER_NUMBER = stringPreferencesKey("member_number")
        val JOINED_DATE_TEXT = stringPreferencesKey("joined_date_text")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BLUR_STYLE = stringPreferencesKey("blur_style")
        val LYRIC_STYLE = stringPreferencesKey("lyric_style")
        val DYNAMIC_ALBUM_COLORS = booleanPreferencesKey("dynamic_album_colors")
        val ANIMATED_BANNER_ENABLED = booleanPreferencesKey("animated_banner_enabled")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val SQUIGGLY_SEEKBAR = booleanPreferencesKey("squiggly_seekbar")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val EQ_PRESET = stringPreferencesKey("eq_preset")
        val BASS_BOOST = intPreferencesKey("bass_boost")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION_SEC = intPreferencesKey("crossfade_duration_sec")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
    }

    private val defaultMemberNum: String by lazy {
        val seed = kotlin.math.abs(context.packageName.hashCode().toLong() * 31L + System.currentTimeMillis() % 899999999L)
        String.format(java.util.Locale.US, "%010d", 1000000000L + (seed % 8999999999L))
    }

    private fun todayVi(): String {
        val cal = java.util.Calendar.getInstance()
        val d = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val m = cal.get(java.util.Calendar.MONTH) + 1
        val y = cal.get(java.util.Calendar.YEAR)
        return "$d Thg $m, $y"
    }

    val preferencesFlow: Flow<UserPreferences> = context.auralisDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
        UserPreferences(
            isLoaded = true,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            userName = prefs[Keys.USER_NAME].orEmpty(),
            profilePicPath = prefs[Keys.PROFILE_PIC_PATH].orEmpty(),
            memberNumber = prefs[Keys.MEMBER_NUMBER]?.takeIf { it.isNotBlank() } ?: defaultMemberNum,
            joinedDateText = prefs[Keys.JOINED_DATE_TEXT]?.takeIf { it.isNotBlank() } ?: todayVi(),
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.DARK,
            blurStyle = prefs[Keys.BLUR_STYLE]?.let { runCatching { BlurStyle.valueOf(it) }.getOrNull() }
                ?: BlurStyle.LIQUID_MESH,
            lyricStyle = prefs[Keys.LYRIC_STYLE]?.let { runCatching { LyricStyle.valueOf(it) }.getOrNull() }
                ?: LyricStyle.LUMINOUS,
            dynamicAlbumColors = prefs[Keys.DYNAMIC_ALBUM_COLORS] ?: true,
            animatedBannerEnabled = prefs[Keys.ANIMATED_BANNER_ENABLED] ?: true,
            hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
            squigglySeekBar = prefs[Keys.SQUIGGLY_SEEKBAR] ?: true,
            audioQuality = prefs[Keys.AUDIO_QUALITY]?.let { runCatching { AudioQualityPref.valueOf(it) }.getOrNull() }
                ?: AudioQualityPref.HIGH,
            eqPreset = prefs[Keys.EQ_PRESET]?.let { runCatching { EqPreset.valueOf(it) }.getOrNull() }
                ?: EqPreset.AURORA_WIDE,
            bassBoostStrength = (prefs[Keys.BASS_BOOST] ?: 250).coerceIn(0, 1000),
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.5f, 2.0f),
            crossfadeEnabled = prefs[Keys.CROSSFADE_ENABLED] ?: false,
            crossfadeDurationSec = (prefs[Keys.CROSSFADE_DURATION_SEC] ?: 5).coerceIn(1, 12),
            recentSearches = prefs[Keys.RECENT_SEARCHES]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() }
                .orEmpty()
        )
    }

    suspend fun completeOnboarding(userName: String, profilePicPath: String? = null) {
        context.auralisDataStore.edit {
            it[Keys.ONBOARDING_COMPLETED] = true
            if (userName.isNotBlank()) it[Keys.USER_NAME] = userName.trim()
            if (!profilePicPath.isNullOrBlank()) it[Keys.PROFILE_PIC_PATH] = profilePicPath
            if (it[Keys.MEMBER_NUMBER].isNullOrBlank()) it[Keys.MEMBER_NUMBER] = defaultMemberNum
            if (it[Keys.JOINED_DATE_TEXT].isNullOrBlank()) it[Keys.JOINED_DATE_TEXT] = todayVi()
        }
    }

    suspend fun setProfilePicPath(path: String) {
        context.auralisDataStore.edit { it[Keys.PROFILE_PIC_PATH] = path }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.auralisDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setUserName(name: String) {
        context.auralisDataStore.edit { it[Keys.USER_NAME] = name.trim() }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.auralisDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setBlurStyle(style: BlurStyle) {
        context.auralisDataStore.edit { it[Keys.BLUR_STYLE] = style.name }
    }

    suspend fun setLyricStyle(style: LyricStyle) {
        context.auralisDataStore.edit { it[Keys.LYRIC_STYLE] = style.name }
    }

    suspend fun setDynamicAlbumColors(enabled: Boolean) {
        context.auralisDataStore.edit { it[Keys.DYNAMIC_ALBUM_COLORS] = enabled }
    }

    suspend fun setAnimatedBannerEnabled(enabled: Boolean) {
        context.auralisDataStore.edit { it[Keys.ANIMATED_BANNER_ENABLED] = enabled }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.auralisDataStore.edit { it[Keys.HAPTICS_ENABLED] = enabled }
    }

    suspend fun setSquigglySeekBar(enabled: Boolean) {
        context.auralisDataStore.edit { it[Keys.SQUIGGLY_SEEKBAR] = enabled }
    }

    suspend fun setAudioQuality(quality: AudioQualityPref) {
        context.auralisDataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setEqPreset(preset: EqPreset) {
        context.auralisDataStore.edit { it[Keys.EQ_PRESET] = preset.name }
    }

    suspend fun setBassBoost(strength: Int) {
        context.auralisDataStore.edit { it[Keys.BASS_BOOST] = strength.coerceIn(0, 1000) }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.auralisDataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setCrossfadeEnabled(enabled: Boolean) {
        context.auralisDataStore.edit { it[Keys.CROSSFADE_ENABLED] = enabled }
    }

    suspend fun setCrossfadeDurationSec(seconds: Int) {
        context.auralisDataStore.edit { it[Keys.CROSSFADE_DURATION_SEC] = seconds.coerceIn(1, 12) }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        context.auralisDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() && !it.equals(trimmed, ignoreCase = true) }
                .orEmpty()
            val updated = (listOf(trimmed) + current).take(12)
            prefs[Keys.RECENT_SEARCHES] = updated.joinToString("\u001F")
        }
    }

    suspend fun clearRecentSearches() {
        context.auralisDataStore.edit { it.remove(Keys.RECENT_SEARCHES) }
    }
}
