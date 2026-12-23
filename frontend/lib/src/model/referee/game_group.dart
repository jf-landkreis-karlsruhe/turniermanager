import 'package:tournament_manager/src/model/referee/game.dart';

class GameGroup {
  GameGroup(
    this.startTime,
    this.playTimeInSeconds,
  );

  DateTime startTime;
  int playTimeInSeconds;
  List<Game> games = [];

  /// The backend knows these games as started, even after a page reload.
  bool running = false;
}
