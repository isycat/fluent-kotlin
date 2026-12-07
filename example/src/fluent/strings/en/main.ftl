-game = Space Cats

title = { -game }
welcome = Welcome back, { $player }!
lives = { $count ->
    [0] Game over
    [one] One life left
   *[other] { $count } lives left
}
score = Score: { NUMBER($points, useGrouping: "false") }
rank = You finished { NUMBER($place, type: "ordinal") ->
    [one] { $place }st
    [two] { $place }nd
    [few] { $place }rd
   *[other] { $place }th
}
menu-start = Start
    .tooltip = Start a new game of { -game }
