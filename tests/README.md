# Tests without a phone

| | Rules and calculations | Settings and triggers |
|---|---|---|
| Where | `tests/src/test` | `tests/app/java` |
| Loads | only the classes named in `tests/build.gradle` | the whole app, on [Robolectric](https://robolectric.org) |
| Run | `.\gradlew.bat -p tests test` | `.\gradlew.bat :TMessagesProj:testDebugUnitTest` |
| Needs | a JDK | the Android SDK, and compiles the app |
| In CI | every pull request | after each merge into `dev` |

The second set extends `AppTest`. Native code does nothing there, so sending, Telegram's
database and the server are out of reach. A store that caches preferences in statics goes
into `AppTest.STORES`, and a new per-chat setting into `ChatSettings`. Telegram's own unit
tests in `TMessagesProj/src/test` run along with it.

`NATIVE_TARGET=SKIP` disables every app task with "test" in its name and the build still ends
green. Leave it unset to run the second set.
