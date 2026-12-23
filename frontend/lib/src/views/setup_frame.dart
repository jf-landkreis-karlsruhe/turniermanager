import 'package:flutter/material.dart';

/// Ersatz für Plattformen ohne Browser, zum Beispiel in Tests.
Widget createSetupFrame(String path) {
  return const Center(child: Text('Nur im Browser verfügbar.'));
}
