/// Standard Android focus changes for vehicle video playback.
///
/// Navigation's MAY_DUCK (-3) is independent of competing media's permanent
/// focus loss (-1); head units with headrest-only navigation can ignore -3,
/// while full-cabin navigation routing can duck internal player volume.
enum CarAudioFocusAction {
  ignore,
  duckVolume,
  pauseTemporarily,
  pauseUntilUserPlay,
  resume,
}

CarAudioFocusAction carAudioFocusAction(
  int focus, {
  bool duckOnNavigation = false,
}) => switch (focus) {
  -3 => duckOnNavigation
      ? CarAudioFocusAction.duckVolume
      : CarAudioFocusAction.ignore,
  -2 => CarAudioFocusAction.pauseTemporarily,
  -1 => CarAudioFocusAction.pauseUntilUserPlay,
  1 => CarAudioFocusAction.resume,
  _ => CarAudioFocusAction.ignore,
};
