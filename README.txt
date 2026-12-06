STREAM TV 1.0 — Android / Android TV / compatible Formuler

Source project, not an APK. Android 6+ (API 23), device codecs determine 4K/HDR/HEVC support. No channels or subscriptions included; use only authorized sources. HTTP is allowed for legacy providers but HTTPS is recommended. Playlist URL may contain credentials and is stored privately in app preferences (not encrypted). No cloud server.

BUILD (computer): install Android Studio and SDK 35, open this folder, sync Gradle, select Build > Build APK(s). Alternatively use Gradle 8.11.1 and JDK 17: gradle assembleDebug. APK path app/build/outputs/apk/debug/app-debug.apk.
BUILD (GitHub): create a private repository; upload the contents of this folder including .github/workflows/build.yml. Open Actions > Build APK > Run workflow; download STREAM-TV-APK artifact after successful build. Extract APK from artifact.

INSTALL: transfer APK to Android phone or TV / Formuler and enable installation from trusted file manager if required. Formuler must run Android and permit third-party APKs. This is not a MAC/Stalker portal client. Test on your devices.

Implemented: M3U/M3U8, Xtream playlist endpoint, direct stream, search/groups, live/movie/series filters based on URL, favorites (long press list item or star in player), ExoPlayer playback HLS/DASH/progressive, quality caps, audio/subtitle tracks, bounded error retries, previous/next, TV launcher and focus navigation.
Not implemented: full Xtream VOD/series API, EPG, catch-up, multiple stored profiles, parental controls, recording, resume history, persistent playlist cache, DRM credentials. Build and playback have not been tested in this environment.
