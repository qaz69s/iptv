# liberika engine (beta)

Settings → 播放内核 → liberika switches live HTTP(S) channels to [liberika](https://github.com/AimesSoft/liberika),
a Rust playback engine (FFmpeg demuxing, MediaCodec decoding, wgpu rendering, AAudio output).

- Used for live HTTP(S) channels on Android 8+ arm devices (arm64-v8a, armeabi-v7a). Everything else
  (catch-up, VOD, UDP/RTP/RTSP, x86, Android 7 and older) stays on ExoPlayer.
- If liberika reports an error, or shows no picture within 8 s, that stream is reopened on ExoPlayer and stays there
  for the rest of the session.
- While liberika plays, ExoPlayer-only features are unavailable: track menus, speed, the media notification and
  external subtitles.
- The runtime is the upstream prebuilt `erika-flutter-android-<abi>.zip` of release v0.3.9, downloaded by
  `:core:player:fetchErikaRuntime` and checked against its published SHA-256. `dev.aimesoft.erika_flutter.ErikaNative`
  must keep its package and name: the native library binds its JNI methods to it.

Licences: liberika is MPL-2.0; its bundled FFmpeg build is LGPL (see the licence files in the release archive).
