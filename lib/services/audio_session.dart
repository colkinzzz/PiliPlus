import 'dart:io' show Platform;

import 'package:PiliPlus/plugin/pl_player/controller.dart';
import 'package:PiliPlus/services/service_locator.dart';
import 'package:PiliPlus/utils/car_audio_focus_policy.dart';
import 'package:PiliPlus/utils/storage_pref.dart';
import 'package:audio_session/audio_session.dart';

class AudioSessionHandler {
  late AudioSession _session;
  late final Future<void> _ready = initSession();
  PlPlayerController? _interruptedPlayer;
  PlPlayerController? _duckedPlayer;
  double? _volumeBeforeDuck;
  bool _shouldResumeAudio = false;
  bool interrupted = false;
  bool _usingCarFocus = false;

  Future<void> _restoreDuck() async {
    final saved = _volumeBeforeDuck;
    final owner = _duckedPlayer;
    _volumeBeforeDuck = null;
    _duckedPlayer = null;
    if (saved != null && identical(owner, PlPlayerController.instance)) {
      final output = owner?.videoPlayerController;
      if (output != null && (output.state.volume - saved * 0.35).abs() < 0.05) {
        await output.setVolume(saved);
      }
    }
  }

  AudioSessionHandler() {
    _ready.catchError((Object _) {});
  }

  Future<bool> _activation = Future.value(false);

  Future<bool> setActive(bool active) {
    return _activation = _activation.then((_) => _applyActive(active));
  }

  Future<bool> _applyActive(bool active) async {
    try {
      await _ready;
      if (!active) await _restoreDuck();
      final useCarFocus =
          active ? Platform.isAndroid && Pref.carMode : _usingCarFocus;
      _usingCarFocus = useCarFocus;
      final bool granted;
      if (useCarFocus) {
        final manager = AndroidAudioManager();
        granted = active
            ? await manager.requestAudioFocus(
                AndroidAudioFocusRequest(
                  gainType: AndroidAudioFocusGainType.gain,
                  audioAttributes: const AndroidAudioAttributes(
                    usage: AndroidAudioUsage.media,
                    contentType: AndroidAudioContentType.movie,
                  ),
                  // Deliver raw MAY_DUCK callbacks instead of platform-level
                  // attenuation so headrest vs full-cabin policy stays explicit.
                  willPauseWhenDucked: true,
                  onAudioFocusChanged: (focus) {
                    _onCarFocus(focus.index);
                  },
                ),
              )
            : await manager.abandonAudioFocus();
      } else {
        granted = await _session.setActive(active);
      }
      if (active && granted) interrupted = false;
      return granted;
    } catch (_) {
      return false;
    }
  }

  void cancelResume() {
    _interruptedPlayer = null;
    _shouldResumeAudio = false;
  }

  Future<void> _onCarFocus(int focus) async {
    if (!_usingCarFocus) return;
    final player = PlPlayerController.instance;
    switch (carAudioFocusAction(
      focus,
      duckOnNavigation: Pref.carDuckOnNavigation,
    )) {
      case CarAudioFocusAction.ignore:
        return;
      case CarAudioFocusAction.duckVolume:
        final output = player?.videoPlayerController;
        if (output == null ||
            !output.state.playing ||
            _volumeBeforeDuck != null) {
          return;
        }
        _duckedPlayer = player;
        final saved = output.state.volume;
        _volumeBeforeDuck = saved;
        await output.setVolume(saved * 0.35);
        return;
      case CarAudioFocusAction.pauseUntilUserPlay:
        _interruptedPlayer = null;
        _shouldResumeAudio = false;
        interrupted = true;
        await _restoreDuck();
        videoPlayerServiceHandler?.onPause?.call();
        await player?.pause();
        return;
      case CarAudioFocusAction.pauseTemporarily:
        interrupted = true;
        await _restoreDuck();
        final isAudioPlaying = videoPlayerServiceHandler?.isPlaying;
        if (isAudioPlaying != null && isAudioPlaying()) {
          _shouldResumeAudio = true;
          videoPlayerServiceHandler?.onPause?.call();
        } else if (player != null && player.carWantsPlayback) {
          _interruptedPlayer = player;
          await player.pause(isInterrupt: true);
        }
        return;
      case CarAudioFocusAction.resume:
        interrupted = false;
        await _restoreDuck();
        if (_shouldResumeAudio) {
          _shouldResumeAudio = false;
          await videoPlayerServiceHandler?.onPlay?.call();
          return;
        }
        final owner = _interruptedPlayer;
        _interruptedPlayer = null;
        if (owner != null && identical(owner, player) && owner.canCarResume) {
          await owner.play(systemResume: true);
        }
        return;
    }
  }

  Future<void> initSession() async {
    _session = await AudioSession.instance;
    await _session.configure(const AudioSessionConfiguration.music());

    _session.interruptionEventStream.listen(_onInterrupted);

    // 耳机拔出暂停
    _session.becomingNoisyEventStream.listen((_) {
      cancelResume();
      videoPlayerServiceHandler?.onPause?.call() ??
          PlPlayerController.pauseIfExists();
    });
  }

  void _onInterrupted(AudioInterruptionEvent event) {
    if (_usingCarFocus) return;
    if (event.begin) {
      final player = PlPlayerController.instance;
      switch (event.type) {
        case .duck:
          if (player != null && player.playerStatus.isPlaying) {
            player.setVolume(player.volume.value * 0.5, showIndicator: false);
          }
        case .pause:
        case .unknown:
          interrupted = true;
          final isAudioPlaying = videoPlayerServiceHandler?.isPlaying;
          if (isAudioPlaying != null) {
            if (isAudioPlaying()) {
              _shouldResumeAudio = true;
              videoPlayerServiceHandler?.onPause?.call();
            }
          } else if (player != null && player.playerStatus.isPlaying) {
            _interruptedPlayer = player;
            player.pause(isInterrupt: true);
          }
      }
    } else {
      switch (event.type) {
        case .duck:
          final player = PlPlayerController.instance;
          player?.setVolume(player.volume.value * 2, showIndicator: false);
        case .pause:
          interrupted = false;
          if (_shouldResumeAudio) {
            _shouldResumeAudio = false;
            videoPlayerServiceHandler?.onPlay?.call() ??
                PlPlayerController.instance?.play(systemResume: true);
          } else {
            final owner = _interruptedPlayer;
            _interruptedPlayer = null;
            if (owner != null &&
                identical(owner, PlPlayerController.instance) &&
                owner.canCarResume) {
              owner.play(systemResume: true);
            }
          }
        case .unknown:
          interrupted = false;
      }
    }
  }
}
