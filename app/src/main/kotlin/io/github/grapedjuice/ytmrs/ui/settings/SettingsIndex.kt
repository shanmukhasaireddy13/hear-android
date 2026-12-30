package io.github.grapedjuice.ytmrs.ui.settings

import androidx.annotation.StringRes
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.SettingsPage

/** One setting, for the search in Settings to find. */
internal class SettingEntry(
    /** The page to open for it. */
    val page: SettingsPage,
    /** What its row there is called, which is also how the page knows the row to ring. */
    @StringRes val title: Int,
    /** What else people may call it: lowercase words. */
    val words: String = "",
    /** The heading it is under, said after the page when its title alone does not say enough. */
    @StringRes val under: Int? = null,
    /** The page it is said to be on, when [page] is what its row opens. */
    val on: SettingsPage = page,
    /** The row to ring when its own is not there right now. */
    @StringRes val or: Int? = null,
    /** False while the phone or the account has no such setting. */
    val shown: (AppModel) -> Boolean = { true },
) {
    /** Whether this goes by the name of [section], which has a row of its own in the list. */
    fun isFor(section: SettingsSection): Boolean = section.group != null && page == section.page && title == section.title
}

private fun signedOut(model: AppModel) = model.account.state.value is AccountState.SignedOut

private fun severalChannels(model: AppModel) = ((model.account.state.value as? AccountState.SignedIn)?.channels?.size ?: 0) > 1

/** Hear Link is not there on an Android that can't do it. */
internal fun hasLink(model: AppModel) = model.services.link.available

/**
 * Every setting there is, in the order of the pages. A new row on a page of Settings goes in
 * here too (SettingsIndexTest reads the pages and says which one is missing).
 */
internal val settingEntries: List<SettingEntry> = listOf(
    // Account
    SettingEntry(SettingsPage.Account, R.string.sign_in, "log in login google account youtube", shown = ::signedOut),
    SettingEntry(SettingsPage.Account, R.string.sign_in_phone_account, "log in login google account email address device pick choose", or = R.string.sign_in, shown = ::signedOut),
    SettingEntry(SettingsPage.Account, R.string.sign_out, "log out logout google account", shown = { !signedOut(it) }),
    SettingEntry(SettingsPage.Account, R.string.grp_channels, "channel brand account switch", shown = ::severalChannels),

    // Audio quality
    SettingEntry(SettingsPage.AudioQuality, R.string.audio_quality, "sound bitrate kbps 256 128 high standard premium data saver streaming"),
    SettingEntry(SettingsPage.AudioQuality, R.string.music_premium, "youtube account subscription 256 high not detected", shown = { !signedOut(it) }),
    SettingEntry(SettingsPage.AudioQuality, R.string.audio_quality_mobile, "wifi sound bitrate cellular lte 5g data saver streaming"),
    SettingEntry(SettingsPage.AudioQuality, R.string.normalization, "volume loudness even level normal quiet"),

    // Playback
    SettingEntry(SettingsPage.Playback, R.string.skip_silence, "quiet gaps silent parts trim"),
    SettingEntry(SettingsPage.Playback, R.string.fade_when_pausing, "pause resume soft volume"),
    SettingEntry(SettingsPage.Playback, R.string.between_songs, "crossfade transition mix blend"),
    SettingEntry(SettingsPage.Playback, R.string.fade_length, "seconds duration crossfade fade", under = R.string.grp_between_songs, or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.fade_style, "linear smooth curve crossfade fade", under = R.string.grp_between_songs, or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.crossfade_skips, "next previous fade", or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.gapless, "gap pause silence between songs albums"),
    SettingEntry(SettingsPage.Playback, R.string.skip_parts, "sponsorblock talking intro outro music videos"),
    SettingEntry(SettingsPage.Playback, R.string.pause_unplugged, "headphones bluetooth disconnect earbuds car"),
    SettingEntry(SettingsPage.Playback, R.string.resume_plugged, "headphones bluetooth connect earbuds car play"),
    SettingEntry(SettingsPage.Playback, R.string.autoplay, "endless radio similar songs queue ends keep playing"),
    SettingEntry(SettingsPage.Playback, R.string.pick_up_queue, "sync continue other devices handoff"),
    SettingEntry(SettingsPage.Playback, R.string.resume_on_open, "start launch autostart continue"),
    SettingEntry(SettingsPage.Playback, R.string.background_play, "background play battery saver audio only recent apps clear"),
    SettingEntry(SettingsPage.Playback, R.string.stop_when_closed, "swipe away recent apps quit exit kill background"),
    SettingEntry(SettingsPage.Playback, R.string.skip_on_dislike, "thumbs down next track"),
    SettingEntry(SettingsPage.Playback, R.string.shuffle_unplayed_albums, "random heard"),
    SettingEntry(SettingsPage.Playback, R.string.smart_shuffle, "random spread artists"),
    SettingEntry(SettingsPage.Playback, R.string.notification_buttons, "lock screen like repeat radio close media controls"),
    SettingEntry(SettingsPage.Playback, R.string.played_songs, "cache data clear delete again"),
    SettingEntry(SettingsPage.Playback, R.string.played_songs_space, "cache size limit storage mb gb"),

    // Sources
    SettingEntry(SettingsPage.Sources, R.string.sources, "audio source add-on address server own files lossless flac alac hi-res order"),
    SettingEntry(SettingsPage.Sources, R.string.sources_add, "add-on address url server own files"),
    SettingEntry(SettingsPage.Sources, R.string.sources_download, "downloads own files lossless flac"),
    SettingEntry(SettingsPage.Sources, R.string.sources_mobile, "cellular data saver"),

    // Equalizer
    SettingEntry(SettingsPage.Equalizer, R.string.equalizer, "eq bands bass mids treble frequency tone sound"),
    SettingEntry(SettingsPage.Equalizer, R.string.eq_preset, "equalizer eq bass boost treble vocal rock pop electronic acoustic classical flat"),
    SettingEntry(SettingsPage.Equalizer, R.string.prevent_clipping, "distortion crackle loud limiter equalizer"),
    SettingEntry(SettingsPage.Equalizer, R.string.save_preset, "own equalizer eq bands"),
    SettingEntry(SettingsPage.Equalizer, R.string.paste_preset, "import own preset equalizer eq autoeq text"),
    SettingEntry(SettingsPage.Equalizer, R.string.keep_for_output, "speaker bluetooth wired car headphones equalizer device", or = R.string.equalizer),
    SettingEntry(SettingsPage.Headphones, R.string.headphone_presets, "headphone earbuds model autoeq correction equalizer eq", on = SettingsPage.Equalizer),
    SettingEntry(SettingsPage.Equalizer, R.string.night, "sound quiet compressor late sleeping loud volume bass"),
    SettingEntry(SettingsPage.Equalizer, R.string.crossfeed, "headphones sound stereo speakers light medium strong"),
    SettingEntry(SettingsPage.Equalizer, R.string.mono_audio, "headphones sound one ear earbud stereo hearing"),
    SettingEntry(SettingsPage.Equalizer, R.string.balance, "headphones sound left right ear hearing"),

    // Speed and effects
    SettingEntry(SettingsPage.Speed, R.string.speed_and_effects, "sound nightcore slowed tempo pitch reverb"),
    SettingEntry(SettingsPage.Speed, R.string.speed, "tempo faster slower playback rate"),
    SettingEntry(SettingsPage.Speed, R.string.transpose, "pitch semitones key higher lower"),
    SettingEntry(SettingsPage.Speed, R.string.keep_pitch, "speed tempo voice chipmunk"),
    SettingEntry(SettingsPage.Speed, R.string.reverb, "room hall echo slowed"),
    SettingEntry(SettingsPage.SongSounds, R.string.remembered_songs, "own speed pitch equalizer per song", on = SettingsPage.Speed),

    // Lyrics
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_text_size, "font bigger smaller lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_weight, "bold font thickness lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.alignment_label, "left center right lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_spacing, "gap height lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_motion, "animation spring scroll lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_dim_far, "fade blur other lines lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_hide_controls, "buttons full screen lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.word_sync, "karaoke syllable word by word lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.global_timing_offset, "delay early late sync lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.keep_screen_on, "awake sleep display lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_np_line, "player current lyric karaoke"),
    SettingEntry(SettingsPage.Lyrics, R.string.translation, "translate language lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.translate_into, "translation language lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_fallback_lang, "translation second language lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_leave_langs, "translation skip keep original language lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.romanization, "romaji pinyin latin letters pronunciation japanese korean chinese lyrics"),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_romanized_only, "romanization romaji hide original lyrics"),
    SettingEntry(SettingsPage.LyricsSources, R.string.lyrics_sources, "provider order lrclib netease unison better lyrics", on = SettingsPage.Lyrics),

    // Home sections, and what is hidden
    SettingEntry(SettingsPage.HomeSections, R.string.home_sections, "arrange order move hide shelves rows layout"),
    SettingEntry(SettingsPage.HomeSections, R.string.sections_reset, "default order shelves home"),
    SettingEntry(SettingsPage.Hidden, R.string.set_hidden, "block blocked unhide banned songs artists"),

    // Filters and language
    SettingEntry(SettingsPage.Content, R.string.hide_explicit, "clean swearing curse kids parental filter"),
    SettingEntry(SettingsPage.Content, R.string.restricted_mode, "mature safe kids parental filter"),
    SettingEntry(SettingsPage.Content, R.string.play_songs, "official audio video version"),
    SettingEntry(SettingsPage.Content, R.string.hide_videos, "filter clips lists"),
    SettingEntry(SettingsPage.Content, R.string.hide_shorts, "filter clips lists tiktok"),
    SettingEntry(SettingsPage.Content, R.string.dim_disliked, "gray thumbs down"),
    SettingEntry(SettingsPage.Content, R.string.show_podcasts, "episodes shows hide"),
    SettingEntry(SettingsPage.Content, R.string.tell_releases, "notification alert follow followed subscribed artists album single"),
    SettingEntry(SettingsPage.Content, R.string.found_lately, "new releases followed artists albums", or = R.string.tell_releases),
    SettingEntry(SettingsPage.Content, R.string.content_language, "region locale youtube music"),
    SettingEntry(SettingsPage.Content, R.string.content_country, "region location charts youtube music"),
    SettingEntry(SettingsPage.Content, R.string.youtube_links, "share url link music.youtube.com"),

    // Theme
    SettingEntry(SettingsPage.Theme, R.string.set_theme, "appearance"),
    SettingEntry(SettingsPage.Theme, R.string.look_mode, "dark light system black amoled night day", or = R.string.grp_look),
    SettingEntry(SettingsPage.Theme, R.string.color_source, "accent album art cover wallpaper material you dynamic colors"),
    SettingEntry(SettingsPage.Theme, R.string.color_wallpaper, "material you monet dynamic colors accent source", under = R.string.color_source, or = R.string.color_source),
    SettingEntry(SettingsPage.Theme, R.string.color_cover, "default hear accent cover dynamic colors source", under = R.string.color_source),
    SettingEntry(SettingsPage.Theme, R.string.color_fixed, "pick own red accent colors source", under = R.string.color_source),
    SettingEntry(SettingsPage.CommunityThemes, R.string.community_themes, "browse gallery store more", on = SettingsPage.Theme),
    SettingEntry(SettingsPage.Theme, R.string.corner_size, "appearance rounded square round shape"),
    SettingEntry(SettingsPage.Theme, R.string.text_size, "font bigger smaller scale"),
    SettingEntry(SettingsPage.Theme, R.string.grp_background, "appearance backdrop soft fade gradient lights blur cover plain wallpaper color"),
    SettingEntry(SettingsPage.Theme, R.string.theme_motion, "moving background blurred cover flowing animation"),
    SettingEntry(SettingsPage.Theme, R.string.dim_bright, "cover art darker white pictures"),
    SettingEntry(SettingsPage.Theme, R.string.hide_covers, "cover art pictures images text only"),
    SettingEntry(SettingsPage.Theme, R.string.animated_covers, "cover moving motion video clips album art"),
    SettingEntry(SettingsPage.Theme, R.string.clips_on_wifi, "animated covers clips video wifi mobile data cellular", under = R.string.animated_covers, or = R.string.animated_covers),

    // Motion
    SettingEntry(SettingsPage.Motion, R.string.animation_speed, "animations faster slower off"),
    SettingEntry(SettingsPage.Motion, R.string.reduce_motion, "animations accessibility less movement"),
    SettingEntry(SettingsPage.Motion, R.string.effects, "lite full battery performance lag"),

    // The computer, and scrobbling
    SettingEntry(SettingsPage.Connections, R.string.lastfm, "scrobble scrobbling lastfm"),
    SettingEntry(SettingsPage.Connections, R.string.listenbrainz, "scrobble scrobbling token"),
    SettingEntry(SettingsPage.Computer, R.string.link_page, "hear link desktop pc mac pair remote control sync forget unpair", shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.link_pair, "hear link desktop pc mac connect code address", shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_settings, "hear link desktop pc sync settings preferences crossfade gapless autoplay", or = R.string.link_pair, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_sources, "hear link desktop pc sync sources", or = R.string.link_pair, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_plays, "hear link desktop pc sync listening history plays", or = R.string.link_pair, shown = ::hasLink),

    // Storage
    SettingEntry(SettingsPage.Storage, R.string.downloads_storage, "remove delete all downloads space offline"),
    SettingEntry(SettingsPage.Storage, R.string.download_wifi_only, "wifi mobile data cellular offline downloads"),
    SettingEntry(SettingsPage.Storage, R.string.download_format, "aac opus codec offline downloads"),
    SettingEntry(SettingsPage.Storage, R.string.download_quality, "bitrate kbps high standard offline downloads"),
    SettingEntry(SettingsPage.Storage, R.string.download_liked, "automatic offline likes downloads"),
    SettingEntry(SettingsPage.Storage, R.string.smart_downloads, "automatic offline most played history downloads"),
    SettingEntry(SettingsPage.Storage, R.string.smart_downloads_count, "smart downloads number how many", or = R.string.smart_downloads),
    SettingEntry(SettingsPage.Storage, R.string.image_cache, "cache clear covers pictures space", under = R.string.grp_cache),
    SettingEntry(SettingsPage.Storage, R.string.lyrics_cache, "cache clear space", under = R.string.grp_cache),

    // History and stats, and backups
    SettingEntry(SettingsPage.History, R.string.keep_history, "listening private incognito plays track recent searches"),
    SettingEntry(SettingsPage.History, R.string.stats, "statistics minutes top songs artists recap"),
    SettingEntry(SettingsPage.History, R.string.history_data, "clear delete listening history"),
    SettingEntry(SettingsPage.Backup, R.string.backup_save, "export file settings zip"),
    SettingEntry(SettingsPage.Backup, R.string.backup_sign_ins, "accounts tokens passwords export file", or = R.string.backup_save),
    SettingEntry(SettingsPage.Backup, R.string.backup_restore, "import file settings zip"),
    SettingEntry(SettingsPage.Backup, R.string.backup_undo, "back previous settings", or = R.string.backup_restore),
    SettingEntry(SettingsPage.Backup, R.string.backup_auto, "weekly schedule folder"),
    SettingEntry(SettingsPage.Backup, R.string.backup_now, "weekly automatic folder", or = R.string.backup_auto),
    SettingEntry(SettingsPage.Backup, R.string.backup_change_folder, "automatic weekly location place", or = R.string.backup_auto),

    // Updates
    SettingEntry(SettingsPage.Updates, R.string.check_for_updates, "new version upgrade download install what's new skip"),
    SettingEntry(SettingsPage.Updates, R.string.automatic_updates, "new version upgrade download"),
    SettingEntry(SettingsPage.Updates, R.string.update_wifi_only, "wifi updates mobile data cellular"),
    SettingEntry(SettingsPage.Updates, R.string.update_channel, "beta nightly preview test builds channel stable alpha updates"),

    // About
    SettingEntry(SettingsPage.About, R.string.version, "app number build"),
    SettingEntry(SettingsPage.About, R.string.license, "gpl open source legal"),
    SettingEntry(SettingsPage.Licenses, R.string.licenses, "third party notices credits copyright gpl apache mit"),
)
