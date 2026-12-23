import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:scrollable_positioned_list/scrollable_positioned_list.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tournament_manager/src/constants.dart';
import 'package:tournament_manager/src/manager/settings_manager.dart';
import 'package:tournament_manager/src/model/schedule/league.dart';
import 'package:tournament_manager/src/model/schedule/match_schedule.dart';
import 'package:tournament_manager/src/views/schedule_view.dart';

import '../support/fake_game_manager.dart';
import '../support/fake_settings_manager.dart';
import '../support/sample_data.dart';
import '../support/test_di.dart';
import '../support/test_surface.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<FakeSettingsManager> pumpSchedule(
    WidgetTester tester, {
    required bool autoScroll,
  }) async {
    final settings = FakeSettingsManager(autoScroll: autoScroll);
    final schedule = MatchSchedule('Runde 1')
      ..leagueSchedules = [for (var i = 1; i <= 5; i++) League('Liga $i')];
    await resetAndRegisterTestDi(
      gameManager: FakeGameManager(
        ageGroups: [sampleAgeGroup()],
        schedule: schedule,
      ),
      settingsManager: settings,
    );
    bindLargeTestSurface(tester);
    await tester.pumpWidget(
      const MaterialApp(home: ScheduleView(testAgeGroupName)),
    );
    await tester.pumpAndSettle();
    return settings;
  }

  Future<double> firstLeagueOffsetAfterRefresh(WidgetTester tester) async {
    await tester.pump(
        const Duration(seconds: Constants.refreshDurationInSeconds));
    await tester.pump(const Duration(seconds: 3));
    final positions = tester
        .widget<ScrollablePositionedList>(find.byType(ScrollablePositionedList));
    expect(positions.itemCount, 5);
    return tester.any(find.text('Liga 1'))
        ? tester.getTopLeft(find.text('Liga 1')).dx
        : -1;
  }

  testWidgets('schedule scrolls to the next league by default',
      (tester) async {
    await pumpSchedule(tester, autoScroll: true);
    expect(await firstLeagueOffsetAfterRefresh(tester), lessThan(0));
  });

  testWidgets('schedule stays in place when auto scroll is off',
      (tester) async {
    await pumpSchedule(tester, autoScroll: false);
    expect(await firstLeagueOffsetAfterRefresh(tester), greaterThan(0));
  });

  testWidgets('dialog changes auto scroll and margin of the page',
      (tester) async {
    final settings = await pumpSchedule(tester, autoScroll: true);
    expect(tester.getTopLeft(find.byType(Scaffold)), Offset.zero);

    await tester.tap(find.byTooltip('Anzeige einstellen'));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(Switch));
    await tester.drag(find.byType(Slider), const Offset(500, 0));
    await tester.pumpAndSettle();
    await tester.tap(find.text('OK'));
    await tester.pumpAndSettle();

    expect(settings.autoScroll, isFalse);
    expect(settings.displayMargin, 100);
    expect(tester.getTopLeft(find.byType(Scaffold)), const Offset(100, 100));
  });

  test('display settings are stored in the browser', () async {
    SharedPreferences.setMockInitialValues({});
    final settings = SettingsManagerImplementation();
    settings.setAutoScrollCommand(false);
    settings.setDisplayMarginCommand(35);
    await pumpEventQueue();

    final reloaded = SettingsManagerImplementation();
    expect(reloaded.autoScroll, isTrue);
    await reloaded.getDisplaySettingsCommand.executeWithFuture();

    expect(reloaded.autoScroll, isFalse);
    expect(reloaded.displayMargin, 35);
  });
}
