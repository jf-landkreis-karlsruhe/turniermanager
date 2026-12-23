import 'package:flutter/material.dart';
import 'package:tournament_manager/src/manager/settings_manager.dart';
import 'package:watch_it/watch_it.dart';

/// Rahmen für Anzeigeseiten (Beamer, Fernseher) mit einstellbarem Rand.
class DisplayFrame extends StatelessWidget with WatchItMixin {
  const DisplayFrame({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) {
    final margin =
        watchPropertyValue((SettingsManager manager) => manager.displayMargin);
    return ColoredBox(
      color: Colors.black,
      child: Padding(
        padding: EdgeInsets.all(margin),
        child: child,
      ),
    );
  }
}

class DisplaySettingsButton extends StatelessWidget {
  const DisplaySettingsButton({super.key});

  @override
  Widget build(BuildContext context) {
    return IconButton(
      icon: const Icon(Icons.tune),
      tooltip: 'Anzeige einstellen',
      onPressed: () => showDialog(
        context: context,
        builder: (_) => const DisplaySettingsDialog(),
      ),
    );
  }
}

class DisplaySettingsDialog extends StatelessWidget with WatchItMixin {
  const DisplaySettingsDialog({super.key});

  static const double maxMargin = 100;

  @override
  Widget build(BuildContext context) {
    final settings = di<SettingsManager>();
    final autoScroll =
        watchPropertyValue((SettingsManager manager) => manager.autoScroll);
    final margin =
        watchPropertyValue((SettingsManager manager) => manager.displayMargin);

    return AlertDialog(
      title: const Text('Anzeige'),
      content: SizedBox(
        width: 360,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Automatisch scrollen'),
              value: autoScroll,
              onChanged: settings.setAutoScrollCommand.call,
            ),
            const SizedBox(height: 10),
            Text('Abstand zum Rand: ${margin.round()} px'),
            Slider(
              max: maxMargin,
              divisions: 20,
              value: margin.clamp(0, maxMargin),
              onChanged: settings.setDisplayMarginCommand.call,
            ),
            const Text('Gilt nur für diesen Browser.'),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('OK'),
        ),
      ],
    );
  }
}
