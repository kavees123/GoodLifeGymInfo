# GoodLife Finder

An independent Android app for comparing GoodLife Fitness clubs in Canada. Search by address, city, postal code, coordinates or club name. You can also use your phone’s location, save starting points and choose which one opens by default.

The nearby list sorts clubs by straight-line distance. Expand several clubs to compare their hours and Google Popular times. Chart checks pause during scrolling and resume when the list settles. The app gives priority to a visible club and starts one new chart lookup at a time.

## Build the app

Open the folder containing `settings.gradle` in Android Studio. Use a JDK such as 17 or 21 and install Android SDK Platform 36 and Build Tools 35.0.0. The app runs on Android 9 or later. The included Gradle wrapper downloads Gradle 8.13 and checks the distribution against its pinned SHA-256 digest.

From Git Bash, Linux or macOS, run

```sh
./gradlew testDebugUnitTest assembleDebug
```

From Windows PowerShell, run

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

The debug APK appears at `app/build/outputs/apk/debug/app-debug.apk`. Its application ID is `ca.clubcheck.finder.debug`, so it can run alongside an installed release and starts with its own empty saved locations.

The `assembleRelease` task builds an unsigned APK for `ca.clubcheck.finder`. Use your own signing setup outside this repository for distribution. The previous installation’s signing key is not included.

## How the data works

| Feature | Data flow |
| --- | --- |
| Club list | The bundled directory contains 191 club records from GoodLife Fitness Canada, dated December 24, 2026. It provides a fallback when a refresh fails. |
| Nearby hours | The app sends coordinates rounded to two decimal places to GoodLife. Individual schedule requests use a public club number. Hours appear in each club’s local time. Check holiday changes before a visit. |
| Starting point | Android’s address service processes submitted addresses. Location permission is optional. A saved GPS point stays fixed. Saved names and coordinates are stored in the app’s private preferences. |
| Charts | Android WebView opens Google Search with the public club name or address. The app displays the matching area of Google’s page in the card. Google receives the search request and can use normal website storage. |
| Saved images | A user can choose and crop a screenshot. The app saves the selected region locally and labels it as a historical image. Removing the saved chart keeps the original photo. |
| External links | Directions, the club page and Maps open only after a tap. The Maps search can include the selected starting address. |

Google may omit the chart, require verification or change its layout. The app checks for actual bars before displaying a chart. A typical visit length is separate from crowd activity. Only a reading Google marks **Live** describes current activity. The app requires no user account or developer API key.

## Source guide

The Java package is `app/src/main/java/ca/clubcheck/finder`.

| File | Responsibility |
| --- | --- |
| `MainActivity.java` | Screens, permissions, location search, club list and hours refresh |
| `Locations.java` | On-device saved places and default selection |
| `Directory.java` | Directory parsing, distance calculations, holidays and overnight hours |
| `ChartWork.java` | Scroll detection, visibility and scheduling |
| `GooglePanel.java` | WebView lifecycle, navigation checks and chart boundaries |
| `ChartPhoto.java` | User-selected screenshot cropping, replacement and removal |
| `app/src/main/assets/chart-focus.js` | Club matching, chart visibility and layout measurements |

The tests in `app/src/test` cover directory integrity, coordinate handling, hours, response size limits and chart boundaries. They run without live Google queries.

## Contributing safely

Keep signing keys, passwords and personal files outside the checkout. Put machine-specific settings in an ignored file such as `local.properties`. Before committing, review `git status --short` and `git diff --cached`. Use sample data when reporting an issue.

## Credits

This public edition was reconstructed from version 1.4.0 and its development notes. It ships without any preloaded personal charts. It is independent of GoodLife Fitness and Google. Club names and service marks belong to their respective owners.

The icon notices are in [Lucide-LICENSE.txt](app/src/main/assets/Lucide-LICENSE.txt). Gradle’s [license](gradle/wrapper/LICENSE) and [notice](gradle/wrapper/NOTICE) accompany its wrapper.
