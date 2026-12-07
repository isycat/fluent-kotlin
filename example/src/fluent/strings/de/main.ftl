-game = Weltraumkatzen

title = { -game }
welcome = Willkommen zurück, { $player }!
lives = { $count ->
    [0] Spiel vorbei
    [one] Ein Leben übrig
   *[other] { $count } Leben übrig
}
score = Punkte: { NUMBER($points, useGrouping: "false") }
menu-start = Starten
    .tooltip = Ein neues Spiel { -game } starten
