# Changelog

All notable changes to **Anyfy** are documented in this file.

## [1.1.0] - 2026-12-10

### New Features
- **Redesigned Personal Library**: Clean, compact Spotify-inspired collection layout in Anyfy's monochrome grey palette with Search, Add (`+` Create/Import), `Playlists` / `Albums` / `Artists` filters, and `Recently Added` / `A–Z` / `Most Played` sorting.
- **Dedicated Liked Songs Playlist**: Saved Liked Songs row in Library showing real track counts and opening directly in `PlaylistDetailScreen` with two-way YouTube Music sync preserved.
- **Monthly & Yearly Recap Hub**: Dedicated Recap Hub accessible from the top of Library featuring Yearly Wrapped, Monthly Recap, historical month/year archives, all-time listening statistics, listening trends, top artists/songs/albums, and recently discovered tracks from persisted playback telemetry.
- **Persistent Room Search History**: `search_history` table (Room DB v9 with `MIGRATION_8_9`) storing search queries and categories (`All`, `Songs`, `Videos`, `Artists`, `Albums`, `Playlists`) across restarts with consecutive-duplicate suppression, individual delete, and Clear History.
- **Lightweight First-Time Onboarding & Settings Guide**: Animated welcome sequence (`Your Music. Your World.`), interactive feature tour, and Settings guide.
- **Room-Code-Only Together Listening**: Simplified room creation and joining using backend-validated room codes (`FM-XXXX`) without invitation URLs.

### Improvements & Fixes
- **Removed User-Facing Radio Feature**: Removed Radio Builder, Radio shortcuts, and Start Radio actions across Library, Artist, Album, Track Options, and Onboarding while preserving search, playlists, queue, and personalized autoplay.
- **Audio Output Routing & Player UI**: Deduplicated Bluetooth/speaker routes, enabled MediaRouter2 output switching, compacted the EQ/DSP button, and fixed Together Listening banner scroll blocking.
- **Jio & Cellular Network Streaming Resilience**: Improved DNS/IPv4/IPv6 fallback, on-device yt-dlp stream extraction recovery, and Media3 dynamic range buffering stability.
- **Playlist Sync & Import Polish**: Preserved real YouTube Music playlist titles, prevented public playlist playback from auto-saving to Library, and moved Import Playlist action to the top-right header.

## [1.0.1] - 2026-11-20
- YouTube Music two-way playlist synchronization & remote write-back.
- Fixed Together Listening playlist import overlay navigation bug.
- Optimized APK size (~50% reduction) with R8 shrinking.
- Fixed notification timeline scrubber freezing & automatic in-app update detection.

## [1.0.0] - 2026-11-19
- First official production Android release of Anyfy.
