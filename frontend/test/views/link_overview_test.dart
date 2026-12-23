import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:tournament_manager/src/link_overview.dart';
import 'package:tournament_manager/src/views/setup_view.dart';

import '../support/test_di.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  for (final size in const [Size(1920, 1080), Size(1024, 768)]) {
    testWidgets('opens the setup page and returns at ${size.width}px',
        (tester) async {
      await resetAndRegisterTestDi();
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp.router(
        routerConfig: GoRouter(routes: [
          GoRoute(
            path: LinkOverview.routeName,
            builder: (_, __) => const LinkOverview(),
            routes: [
              GoRoute(
                path: SetupView.routeName,
                builder: (_, __) => const SetupView(),
              ),
            ],
          ),
        ]),
      ));
      await tester.pumpAndSettle();
      expect(find.text('Spielleiter'), findsOneWidget);
      expect(find.text('Admin'), findsOneWidget);

      await tester.tap(find.descendant(
        of: find.widgetWithText(LinkView, 'Turnier einrichten'),
        matching: find.byType(ElevatedButton),
      ));
      await tester.pumpAndSettle();
      expect(find.byType(SetupView), findsOneWidget);

      await tester.tap(find.byTooltip('Zurück'));
      await tester.pumpAndSettle();
      expect(find.byType(LinkOverview), findsOneWidget);
    });
  }
}
