import 'package:flutter/material.dart';
import 'package:tournament_manager/src/constants.dart';
import 'package:tournament_manager/src/views/setup_frame.dart'
    if (dart.library.html) 'package:tournament_manager/src/views/setup_frame_web.dart';

/// Bettet die Admin-Oberfläche (Verzeichnis `admin/`) in den Turniermanager ein.
class SetupView extends StatelessWidget {
  const SetupView({super.key});

  static const routeName = '/setup';

  /// Wird vom Webserver an die Admin-Oberfläche weitergeleitet, siehe Caddyfile.
  static const adminPath = '/verwaltung/';

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        leading: IconButton(
          icon: const Icon(Icons.arrow_back),
          tooltip: 'Zurück',
          onPressed: () => Navigator.of(context).pop(),
        ),
        title: const Text(
          'Turnier einrichten',
          style: Constants.largeHeaderTextStyle,
        ),
      ),
      body: createSetupFrame(adminPath),
    );
  }
}
