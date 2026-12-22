# Echo 1.8

You can now build a Navidrome playlist as you listen. Open a song’s menu, choose **Add to Navidrome playlist** and start a new list or pick an existing one. You can rename playlists, move songs by track number and remove individual copies of repeated songs.

## Browsing

- Switch between an album grid and a compact list. See the artist, year and song count when supplied by the server.
- Albums, artists and playlists use server artwork with local caching and fallback icons. Albums, songs and search results load more as you scroll.

## Playback and controls

- The mini-player follows the drag directly and settles on release. Tabs, filter pills, switches and sliders respond to selection and touch.
- Lyrics sit closer to the timing controls. The seek bar and EQ use compact round grips with larger touch targets. Audio FX and lyric controls reserve space for system bars.
- Dark, AMOLED and light themes still support artwork accents and reduced motion.

## Before updating

Back up your library and check the [signing details](../GUIDE.md#updating-to-18). Echo 1.8 keeps the 1.7 database schema. Downloaded playlists keep their saved order until you download them again.

Server tests use simulated Subsonic responses. Check your server’s permissions before editing shared playlists. Subsonic has no atomic check-and-write operation, so avoid simultaneous edits from multiple clients.
