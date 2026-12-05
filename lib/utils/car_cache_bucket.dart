const List<int> carCacheBuckets = [120, 240, 360, 480, 640, 960, 1280];

/// Quantize decoded thumbnail pixel sizes so full-screen <-> split-screen
/// transitions reuse the same in-memory decoded image texture.
int bucketCarCacheSize(int rawPx) {
  if (rawPx <= 0) return rawPx;
  for (final bucket in carCacheBuckets) {
    if (rawPx <= bucket) return bucket;
  }
  return ((rawPx + 255) ~/ 256) * 256;
}
