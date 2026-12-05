import 'dart:io' show Platform;

import 'package:PiliPlus/utils/car_network_policy.dart';
import 'package:PiliPlus/utils/platform_utils.dart';
import 'package:connectivity_plus/connectivity_plus.dart';
import 'package:nm/nm.dart';

bool isUnmeteredHighSpeedResults(Iterable<ConnectivityResult> results) =>
    isUnmeteredHighSpeedNetworkNames(results.map((e) => e.name));

abstract final class ConnectivityUtils {
  static Future<bool> get isWiFi async {
    try {
      if (Platform.isLinux) {
        final client = NetworkManagerClient();
        try {
          await client.connect();
          return switch (client.metered) {
            NetworkManagerMetered.yes ||
            NetworkManagerMetered.guessYes => false,
            _ => true,
          };
        } finally {
          await client.close();
        }
      }
      return PlatformUtils.isMobile &&
          isUnmeteredHighSpeedResults(
            await Connectivity().checkConnectivity(),
          );
    } catch (_) {
      return true;
    }
  }
}
