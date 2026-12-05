/// Pure network classification helper so both Flutter runtime and pure-Dart
/// contract tests share the exact same unmetered high-speed policy.
///
/// Zeekr SA8295 exposes vehicle 5G as Android `TRANSPORT_ETHERNET` while
/// reporting `wifi = false` and `cellular = false`.
bool isUnmeteredHighSpeedNetworkNames(Iterable<String> transportNames) {
  for (final name in transportNames) {
    if (name == 'wifi' || name == 'ethernet') {
      return true;
    }
  }
  return false;
}
