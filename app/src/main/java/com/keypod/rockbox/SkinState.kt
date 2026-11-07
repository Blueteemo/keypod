package com.keypod.rockbox

import android.graphics.Bitmap

/** Everything a theme can ask about, filled in by the app every frame. */
class SkinState {
    var title = ""
    var artist = ""
    var album = ""
    var albumArtist = ""
    var genre = ""
    var year = ""
    var trackNumber = ""
    var fileName = ""
    var path = ""
    var codec = ""
    var bitrate = ""
    var nextTitle = ""
    var nextArtist = ""
    var nextAlbum = ""
    var elapsedMs = 0L
    var lengthMs = 0L
    /** 0 stopped, 1 playing, 2 paused */
    var status = 0
    var shuffle = false
    /** Rockbox numbering: 0 off, 1 all, 2 one */
    var repeat = 0
    var volume = 0
    var volumeMax = 15
    var volumeChangedAt = 0L
    var battery = 100
    var charging = false
    var plugged = false
    var playlistPos = 0
    var playlistSize = 0
    var art: Bitmap? = null
    var listTitle = ""
    /** Rockbox's current_activity: 1 main menu, 2 Now Playing, 6 settings, 8 database browser ... */
    var activity = 1
    /** something is loading (Rockbox's disk activity light) */
    var busy = false
    var trackStartedAt = 0L
    var is24h = true
    var radio = false
}
