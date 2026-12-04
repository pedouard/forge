# Building and running

Requirements: JDK 17 and Maven 3.9. `tools/dev/env.ps1` puts them on PATH when they are installed in the usual
places (Eclipse Adoptium JDK 17; an `apache-maven-*` folder in `<workspace>\tools`).

```powershell
. tools\dev\env.ps1
mvn -B -q -pl forge-gui-desktop,forge-gui-mobile-dev -am package -DskipTests
```

This builds `forge-gui-mobile-dev/target/forge-gui-mobile-dev-*-jar-with-dependencies.jar` (the Adventure client)
and `forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar` (desktop client and command-line modes).

## Workspace layout
The dev tools assume the checkout sits in a workspace folder:

```
<workspace>\
  <checkout>\          this repository (or several worktrees side by side)
  test-data\Forge\     a COPY of the user data the dev build plays with
  screenshots\         output of tour.ps1 and measure.ps1
```

Override with `FORGE_WORKSPACE` and `FORGE_TEST_DATA`. The dev build never uses the real `%APPDATA%\Forge`:
`run-dev.ps1` writes a gitignored `forge-gui/forge.profile.properties` pointing at `<test-data>\Forge`.

## Dev tools (`tools/dev`)
All take `-Repo <checkout>` and default to the checkout they live in. Only processes started from that checkout are stopped.

| Script | What it does |
|---|---|
| `run-dev.ps1` | Starts the mobile-dev jar off-screen (`FORGE_DEV_WINDOW`), screenshots and command file in `<test-data>\autoshots` |
| `game-cmd.ps1` | Sends commands to the running dev game (`click X Y`, `press X Y MS`, `key`, `type`, `console CMD`, `gamestate FILE`, `shot`) |
| `dev-to-duel.ps1` | From the start screen into an adventure duel against an enemy |
| `smoke-test.ps1` | Fresh copy of the test data, world map, a duel, a few turns, then scans the log for exceptions (`smoke-allow.txt` lists harmless lines). Exit 0 = pass |
| `tour.ps1` | Runs a list of steps and saves named screenshots |
| `measure.ps1` | Frame timing on the start menu, overworld and a busy duel (`states/busy.txt`) |
| `deck-audit.ps1` | Lists cards in `.dck` files that the AI won't play (`AI:RemoveDeck:All`) or that this build doesn't know |
| `focus-keeper.ps1` | Gives focus back to your window if the off-screen game takes it |

`tour.ps1` and `measure.ps1` refresh the test copy of the saves from `-SaveFrom` (default `%APPDATA%\Forge`, read only).

## Tests
```powershell
mvn -B -pl forge-gui-desktop -am test "-Dtest=forge.ai.**.*Test" "-Dsurefire.failIfNoSpecifiedTests=false"
```
