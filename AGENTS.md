# Notes for coding agents

Ready for Android is the native companion to **Ready**, a self-hosted emergency-preparedness planner (repo
`tristandostaler/shtf-planner`, called **the Hub** here and in the code). Kotlin, Jetpack Compose, Room and OkHttp;
one module, `app`. It has to stay useful with **no internet and no Hub**: every screen reads from the phone's
database, and a Hub, when one is set up, is only synced with. The app also works standalone with no Hub at all.

The project started in Google AI Studio, which is why the package is `com.example` and many classes are named
`Fieldstead*`. Those names are historical; the app is "Ready". Do not rename the `applicationId`
(`com.aistudio.fieldstead.kpxmvr`) or the database file (`fieldstead_offline.db`): installed apps would lose their data.

## Branches and pushing

- **Never push a new branch to GitHub** unless the user says otherwise. Local branches are fine.
- **Push finished work to `main`** unless the user says otherwise: `git push origin HEAD:main`. No need to ask first.
  If the push is rejected, merge `origin/main` and push again; never force-push `main`.

## Shipping a change

1. Bump **both** `versionCode` (+1) and `versionName` (`"1.<versionCode>"`, e.g. 35 and `"1.35"`) in `app/build.gradle.kts` for every change
   that reaches users. Documentation-only and test-only changes need no bump. Several changes in one session can share one.
2. Run the tests (below), commit, then push to `main` (see above).
3. `.github/workflows/release-apk.yml` then builds the APK and publishes it on a new GitHub release `v<versionName>`; do
   not create tags or releases by hand. It signs with the repository secrets `KEYSTORE_BASE64`, `STORE_PASSWORD` and
   `KEY_PASSWORD` (key alias `upload`), or with a throwaway key, noted on the release, when they are not set.
4. The app is no longer published through Google AI Studio; the APK comes from that workflow. Leave the `signingConfigs`, the build
   types' `signingConfig` lines and the secrets plugin in `app/build.gradle.kts` alone: the release build needs them, and an
   APK signed with another key cannot update installed apps.

### Always delete branches once everything is on `main`

When work is finished and all of it is on `main`, delete its branch, on GitHub and locally. `main` should be the only
branch left between tasks. Check first that nothing would be lost:

```bash
git fetch --prune origin
git log --oneline origin/main..origin/<branch>   # must print nothing
git push origin --delete <branch>
git branch -d <branch>
```

- If the log prints commits, `git cherry -v origin/main origin/<branch>` marks with `+` the ones whose change is not on
  `main` (`-` means the same change is there under another commit). Do not delete a branch with `+` commits: say what is
  on it and ask.
- If a session is not allowed to delete branches (HTTP 403), say so and list the ones left to delete. Do not report
  them as deleted.

## Build and test

Needs JDK 17 or later and the Android SDK (platform 36.1), with `ANDROID_HOME` set.

```bash
bash gradlew :app:testDebugUnitTest                            # all unit tests
bash gradlew :app:testDebugUnitTest --tests '*MapMathTest'     # one class
bash gradlew :app:compileDebugKotlin                           # compile only
```

- Unit tests run on the JVM; those needing Android or Compose use Robolectric (`@Config(sdk = [36])`).
  Set `READY_SHOTS=<folder>` to have tests that call `saveScreen` write pictures of their screens there (needs
  `@GraphicsMode(NATIVE)`). `OfflineMapZoomTest` shows how to test a whole screen. It draws the view into a bitmap, because `captureToImage()`
  times out under Robolectric.
- `assembleDebug` needs a `debug.keystore` at the repo root and a release build needs the upload key. Neither is in git.
- In a cloud session the network must allow `dl.google.com` (SDK and Android Gradle plugin). If Maven Central answers
  429, use Google's mirror, `https://maven-central.storage-download.googleapis.com/maven2/`, from an init script kept
  outside the repo; for Robolectric's own download pass `-Drobolectric.dependency.repo.url=<mirror>` to the test JVM.

## Layout

Everything is under `app/src/main/java/com/example/`.

| Path | What |
|---|---|
| `MainActivity.kt` | Builds the database, preferences, repository and view model by hand (no DI framework); opens the route a notification asks for |
| `ui/FieldsteadApp.kt` | Navigation: the `ROUTE_*` constants, the nav host that wires each screen to the view model, phone top/bottom bars and tablet sidebar |
| `ui/ReadyMenu.kt` | The menu: one list of pages, drawn by both the phone's More page and the tablet sidebar. Add or rename a page here only |
| `ui/FieldsteadViewModel.kt` | The one view model: turns repository flows into screen state and holds the actions |
| `ui/screens/` | One file per page or group of pages. `ReadyModulesScreens.kt`: tasks, comms, household, documents and cash. `ReadyExtraScreens.kt`: power, skills, shopping, field tools. `HubScreen.kt`: the More page |
| `ui/screens/PowerPlan.kt` | Power & batteries: the "How long it lasts" tab (stored power, generator plan, fuel, what runs on what) and the editors of stations, generators and loads. The figures come from `ReadyNeeds.kt` |
| `ui/components/`, `ui/theme/` | Shared pieces (cards, badges, gauges), colours and fonts |
| `data/repository/FieldsteadRepository.kt` | All data access: offline-first writes, sync, conflicts, undo, AI chats and tools, manuals, maps, backup |
| `data/repository/ReadyNeeds.kt`, `ReadyReadinessCalculator.kt` | Supply needs, readiness scores and alerts, ported from the Hub's `server/calc.mjs` |
| `data/model/HubAlerts.kt`, `ui/screens/AlertsScreen.kt` | Official alerts and Home Assistant sensors: what is kept of the answers, when they stop being shown, what notifies (`HubAlertWorker`) |
| `data/remote/OfficialAlertClient.kt`, `data/local/PhonePosition.kt` | Official alerts the phone asks for itself (`refreshPlaceAlerts`): for where it is ("Alerts where I am", off by default), and for home when no Hub has told for 30 minutes. The parsers are ported from the Hub's `server/official-alerts.mjs`: change both |
| `data/repository/HubPhotos.kt`, `ui/components/RecordPhoto.kt` | Photos of supplies and household members: files on the phone, upload and download with the sync, and how screens show and choose them |
| `ui/screens/HubFileViewer.kt`, `ui/components/ZoomPicture.kt` | The full-screen viewer of PDFs, pictures and texts, used for manuals, receipts, attachments, the vault, the library and PDF maps. Anything zoomable goes through `ZoomPicture` (two fingers, double tap, buttons); a zoomed PDF page has its visible part drawn again, so small print is sharp |
| `data/repository/PhoneTransfer.kt`, `data/local/PhoneDataFile.kt` | "Phone data" export and import (Settings → Data & Offline Backup): what the Hub does not have, for moving to another install. Encrypted and streamed; `ui/screens/PhoneTransferUi.kt` is its screen |
| `data/repository/HubVault.kt`, `data/local/VaultFiles.kt` | The Hub's document vault: opened with the vault password, online or from the encrypted copies kept on the phone; `ui/screens/VaultScreen.kt` is its page |
| `data/repository/ReadySyncConflictHelper.kt` | Comparing records and finding the fields that differ |
| `data/remote/ReadyApiClient.kt` | The Hub's REST API, public map tiles and geocoding |
| `data/remote/HomeAssistantAuthClient.kt` | Signing in to a Hub that runs behind Home Assistant ingress |
| `data/remote/ReadyAiService.kt` | The assistant: through the Hub, or directly to an OpenAI-compatible server (Ollama, LM Studio, DeepSeek) |
| `data/model/` | Typed views of records, parsed from their JSON. `ReadyModels.kt` has `ReadyCollections`, the list of synced collections |
| `data/repository/PhoneLibrary.kt` | The library: files in `noBackupFilesDir/library` with their list in `index.json` (not Room), resumable downloads, archives read where they are, the Hub's shelf (`/api/library`), search, and the queue of what goes to the Hub (`send`, resumable, beside the downloads). `relink` keeps `hubId` right after each look at the shelf: it drops links to copies deleted there and recognises the same file on both. `notifications/LibraryWorker.kt` runs its queue in the background |
| `data/repository/LibrarySources.kt`, `ui/screens/LibraryReader.kt`, `ui/screens/LibraryScreen.kt` | What the reader shows page by page (archive, book, file, or read from the Hub), the reader (a WebView that gets everything from `libraryResponse`), and the Library page |
| `data/local/ZimFile.kt`, `EpubBook.kt`, `LibraryCatalog.kt` | Readers of Kiwix archives, EPUBs and the Kiwix catalogue. Ported from the Hub's `server/zim.mjs`, `server/epub.mjs` and `shared/library-catalog.mjs`: change both. The test archives come from the Hub's `test/lib/archives.mjs` |
| `data/local/TileFile.kt` | Map files of the library that are not Kiwix archives (MBTiles, PMTiles). PMTiles is ported from the Hub's `server/maps.mjs`: change both |
| `data/local/ZimMap.kt`, `VectorTile.kt`, `VectorTilePainter.kt` | Maps in the library (Kiwix `maps_…` archives): `ZimMap` reads them (ported from the Hub's `server/zim-map.mjs`: change both), `VectorTilePainter` draws vector tiles as pictures with names. `LibraryItem.map`/`mapKey` say an item is a map; the Library opens it on the map screen (`MapFocus.source`) |
| `data/local/Textbook.kt` | Pages of LibreTexts archives, made from their JSON (`ZimFile.html`), and TeX formulas as text. Ported from the Hub's `server/textbooks.mjs`: change both, and keep `resources/library/formulas.json` the same as the Hub's `test/lib/formulas.json` |
| `data/local/RemoteFile.kt` | A file read where it is on a web site, piece by piece (HTTP ranges): what a library preview (`PhoneLibrary.preview`) puts under `ZimFile` and `EpubBook`. The Hub's is `server/library-preview.mjs` |
| `data/local/PdfText.kt`, `DocumentText.kt` | Text of PDFs (PdfBox, page by page) and of saved emails, web pages and text files, for the search. They follow the Hub's `server/manual-worker.mjs` and `server/textfiles.mjs` |
| `data/repository/ManualTexts.kt` | Search index of the manuals, receipts and warranties saved in `hub_files`, made from the files whenever one is new or changed; `searchManuals` in the repository adds what only the Hub has |
| `data/local/LibraryIndex.kt` | Full-text search of the library: FTS4 (Android has no FTS5 on every version), `texts.db` for books, a contentless `<id>.idx` for each archive |
| `ui/screens/RecoveryScreen.kt` | Recovery & claims (from the crisis log), its entry form, and the stay-or-go plan |
| `data/local/PictureRouter.kt` | Offline route planner: finds roads by colour in a picture of the map and searches a route over them; the saved format of a route's `shape`; GPX. Ported from the Hub's `shared/pictureroute.mjs`: change both, and keep both test files the same |
| `ui/screens/MapRoutes.kt` | The planner on the map: draws the part of the map around a leg into a picture (tiles or GeoPDF), works out legs one by one, touch editing, the panel and the list of saved routes |
| `data/local/ReadyCalc.kt` | Field calculators, and `parsePosition`: reads a typed position (lat/lon in any common form, MGRS, UTM). Ported from the Hub's `shared/calculators.mjs`: change both, and keep `PositionParsingTest.kt` and the Hub's `test/positions.test.mjs` the same |
| `data/local/` | Room database and DAOs, DataStore preferences (`ThemePreferences.kt`: Hub connection, AI, household and look), built-in templates and guides, calculators, map files, exports |
| `data/repository/PeoplePositions.kt`, `notifications/PositionShareService.kt`, `ui/screens/MapPeople.kt` | People on the map: when to send a position and which one is better (ported from the Hub's `shared/peoplepositions.mjs`: change both, and keep both test files the same), the foreground service that shares it, and the People sheet |
| `mesh/` | The MeshCore client: `MeshLink.kt` (Bluetooth or TCP, and `linkTo`, which chooses), `MeshUsb.kt` (USB cable: the serial chips, Android's permission; `UsbRadioPlugged` in the manifest is on only while a USB radio is chosen), `MeshWifi.kt` (finding radios on the Wi-Fi, and using it when Android prefers mobile data), `MeshProtocol.kt` (frames of the companion firmware), `MeshSession.kt` (one connected radio), `Mcmp.kt` (MCMP v3 compression; model in `assets/mesh`), `MeshFiles.kt` (Ready's own packets: pieces of files, hello, stop sharing). Ported from HDDen/meshcore-open: `scripts/meshcore-upstream.json` lists the files and the versions used. Tests talk to `FakeRadio` |
| `packet/`, `data/repository/HandheldMessages.kt`, `notifications/HandheldService.kt`, `ui/screens/HandheldSheet.kt` | Handheld radios with a KISS modem over Bluetooth (Baofeng UV-5R Mini with Open-UV5R-Mini: its apps APRS KISS, SOFT TNC, TNC BLE). `Packet.kt`: KISS, AX.25 and APRS. `FamilyPackets.kt`: the family's messages, confirmations and positions, signed with its key. `Frs.kt`: the limits on FRS and GMRS channels. `KissRadio.kt`: the Bluetooth service, over `BleLink`. `HandheldMessages`: one connected radio, which sends, confirms and repeats. Written from the public specifications: the firmware's licence does not allow copying its code. `HandheldTest` has phones on a lossy air |
| `nearby/` (but for `Share…` and `StandIn…`), `data/repository/NearbyMessages.kt`, `notifications/NearbyService.kt` | Messages and positions from phone to phone, without Google's services. `Parcel.kt`: what phones hand to each other, sealed once and carried as it is, and the store of what this phone carries. `Nearby.kt`: the encrypted connection and the exchange (who has what, who lacks what), whatever the way. `NearBluetooth.kt` (LE adverts, L2CAP channels) and `NearWifi.kt` (Wi-Fi Direct, network name and password made from the family's key) only give it connections. `NearbyMessages.kt` packs and unpacks messages and positions. `NearbyTest` links phones with sockets; the two ways themselves can only be tried on real phones |
| `bitchat/`, `data/repository/BitchatMessages.kt`, `notifications/BitchatService.kt`, `ui/screens/BitchatSheet.kt` | Messages over the Bluetooth mesh of the Bitchat apps (permissionlesstech/bitchat and bitchat-android), which must stay compatible. `BitPacket.kt`: the wire format, as bytes. `BitNoise.kt`: keys, signatures and Noise XX, with Tink. `BitMesh.kt`: who is there, passing on, lines to one person, filling gaps, whatever the way. `BitBluetooth.kt` only gives it connections. `BitchatMessages.kt`: the family and strangers, and what goes to whom. `resources/bitchat/*.json` come from the upstream's own tests: never change them to make a test pass. `BitMeshTest` and `BitchatMessagesTest` link phones in memory; Bluetooth itself can only be tried on real phones |
| `data/repository/NearSources.kt`, `NearShelf.kt`, `NearTiles.kt`, `Swarm.kt`, `RemotePieces.kt` | Nearby phones as a source of maps and documents. `NearSources`: what phones ask each other (over `Nearby.call`, answers go after messages), relaying, tiles from several phones. `NearShelf`: what this phone gives and fetches for others. `NearTiles`: the list of tiles a phone has saved of an online map, which `copySavedTiles` copies together with the Hub's. `Swarm`: one file from several `Pieces` (Hub, web, phones) at once, written in order; `Print` tells whether it is the same file. Used by `PhoneLibrary.fetchOnce`, `savedTile`, `saveMapTiles` and `getHubFile`. Tests: `NearSourcesTest` |
| `data/repository/NearbyShare.kt`, `ShareContents.kt`, `nearby/ShareLink.kt`, `ShareServer.kt`, `ShareNetwork.kt`, `ui/screens/ShareScreen.kt` | Share nearby: the app's own APK on a web page, and what the user ticked over an encrypted connection. `ShareContents` says what can be given and adds what came; `ShareServer`/`ShareClient` are the two sides; `ShareNetwork` makes and joins Wi-Fi networks |
| `data/repository/HubTiles.kt` | What the Hub has of the online maps (tiles saved in browsers; the Hub's `server/tilecache.mjs`): the list, and the packed form of tiles, also used by Share nearby. `hubTiles`, `tileFromHub` and `copySavedTiles` in the repository use it |
| `data/repository/AppUpdater.kt`, `notifications/AppUpdateWorker.kt`, `ui/screens/AppUpdateScreen.kt` | Updates of the app from its GitHub releases: the daily look, one notification for each version, the resumable download (checked by SHA-256, package, version and signer) and Android's installer. A phone nearby with a newer version is a source too (`lookNearby`, name `app:<version>:<sha256>`): the same checks apply, never skip the signer's. It depends on what `release-apk.yml` publishes: tag `v<versionName>`, one `.apk`, and the words `**Test build:**` in the notes of an APK that cannot update an installed app |
| `data/repository/RecordLinks.kt` | Which fields of records and settings point at other records, in one place: used by the sync, Share nearby and the stand-in |
| `data/repository/StandIn.kt`, `StandInPhones.kt`, `nearby/StandInMessage.kt`, `notifications/StandInService.kt`, `ui/screens/StandInScreen.kt` | A phone in place of a Hub that is away. `StandIn` compares and joins changes; `StandInPhones` is how phones reach each other (local network, `Nearby.call`) and when they look. `StandInTest` runs several phones in random order; with `READY_HUB_DIR=../shtf-planner` against the real server, and `READY_SEED`/`READY_SEEDS` choose the runs |
| `data/repository/Messenger.kt`, `MessageRules.kt`, `data/local/MessageStore.kt` | Messages by the Hub and by radio, what goes which way, and passing the family's radio messages on to the Hub. The Hub's side is `server/messages.mjs`; `MessageIds.uid` must be the same there (cases in `MessengerTest.kt` and the Hub's `test/messages.test.mjs`). Messages are in their own SQLite file, not Room |
| `data/repository/RichMessages.kt`, `ui/screens/MessageExtras.kt` | Reactions and places in messages: ordinary texts in the forms of MeshCore Open (`r:<hash>:<emoji>`, `m:<lat>,<lon>\|<name>\|poi`), so every way carries them unchanged. The order of the emojis is part of the form. Ported from the Hub's `shared/richmessages.mjs`: change both, and keep the cases in `RichMessagesTest.kt` and the Hub's `test/richmessages.test.mjs` the same. `MessageExtras.kt` has the emoji grid and the place sheet |
| `notifications/MeshService.kt`, `MessageNotifier.kt`, `ui/screens/MessagesScreen.kt` | The foreground service that keeps the radio connected, notifications of messages, and the page |
| `data/repository/GeneratorRuns.kt` | When a generator is due for a test run: its own `run_every_days`, else the household's recurring task, else 30 days. Ported from the Hub's `shared/generatorruns.mjs`: change both, and keep both test files the same |
| `notifications/`, `widget/`, `security/` | Reminders (WorkManager; they notify from the dashboard's list, `ReadyReadinessCalculator.planAlerts`), instant alerts (`HubAlertService`: a foreground service on the Hub's `/api/alerts/stream`), home-screen readiness widget, app lock and backup encryption |

## How data works

- **Records are JSON.** Every plan item is a row of `ready_records`, keyed by collection and id, with the Hub's fields in
  `payloadJson`. Collection and field names must match the Hub's `server/schema.mjs`. A new field needs no database
  change: add it to the model that parses the JSON and to its editor. A new collection also goes in
  `ReadyCollections.ALL_SYNCED`.
- **Write only through the repository's** `createRecordOfflineFirst`, `patchRecordOfflineFirst` and
  `deleteRecordOfflineFirst`. They save locally at once, record history for undo, and queue the change for the Hub.
  Writing to the DAO directly skips all three.
- **Ids:** records created on the phone get negative ids until the Hub gives them a real one; sync then rewrites the
  references of child records. A new field that points at another record must be added to `RecordLinks`.
- **Sync (`syncNow`)** pulls the Hub's data first, pushes the queue, then stores the Hub's copy. A change is pushed only
  if the Hub's record still matches `basePayloadJson` (the last version both agreed on); otherwise it becomes a conflict
  the user resolves. Never overwrite either side silently.
- **Following the Hub (`followHub`)**: while the app is on screen it asks `/api/changes` for the plan revision every 10
  seconds and syncs when it differs from the one of the last bootstrap.
- **Hub alerts are not part of the plan revision**: `followHub` asks for them every minute, each sync and `HubAlertWorker` (15 min) too.
  They are a cached snapshot, never records. `hubAlerts` in the repository adds what the phone asked itself (`place_alerts`). Do not store Home Assistant addresses or entity ids.
  "Mark as read" (`readAlerts` in the preferences) is shared through the Hub (`/api/alerts/read`) and forgotten once a check no longer finds the alert.
  Never send the Hub the mark of an alert of only where the phone is, and never send a sensor's late.
- **The phone's position** for alerts goes only to the weather services, rounded to 2 decimals (about 1 km), and is stored rounded. Never log or export it.
  The one thing that sends it to the Hub, exact, is "Share my position" (`PositionShareService`), off until the user turns it on. Turning it off deletes it
  from the Hub, retried until the Hub answers. The choice and the device id are not in `PhoneTransfer`, so a new phone never starts sharing by itself.
  A MeshCore radio is the other way out, also only while sharing is on; `Route` says which is used. `r0` in a position sent by radio means that it must not be passed on to the Hub.
  Nearby phones are the third (`NearBody.Position`, with `forHub` for the same purpose). Phones carry only the last one of each person, for a day; stopping sends one without a place, which replaces it.
  Positions from the Hub (`fromHub`) and the radio are passed on there too, under an id made from the name. One from the Hub ends once a newer answer of the Hub lacks that person; `forHub` stays as the sender chose.
  A handheld radio is the fourth, with a switch of its own (`handheldPositions`), as everyone can hear it. `Route` does not say anything about it.
  "Where I am" in a message is separate: it is sent once, only when the user taps it and sends the message, as an ordinary place by the way chosen for messages.
  Never send a position by a way the user did not choose, also when the chosen one is not there (`Route.canShare`).
- **One notification for all foreground services** (`BackgroundNotice`): they share its number, so never call `startForeground` or `notify` for one of them elsewhere, and start them through `BackgroundNotice.launch`. A new service gets a `Kind` there.
  Android shows the notification again on every `startForeground` and `notify`, also after the user swiped it away: that is why a service that runs already does not repeat it.
- **Family sharing off** (`FamilySharing`, `setFamilySharing` in the repository) is one switch over the position, both kinds of radio, nearby phones and Bitchat. The choices stay stored; `messaging` and `positionSharing` only hide them, so whatever
  connects or sends sees none. Show and plan with `MessagingSettings.chosen`, never connect with it. The radio and nearby phones stay a few seconds more (`LEAVING`) to tell that the position is no longer shared. Something new that shares with the family in the background belongs under this switch.
- **From nearby phones to the radio** (`AirRelay`): under the name and time of who wrote it, so that it is the same message everywhere. Only what the writer allows (`NearBody.Position.radio`), after a random wait, and not when another radio was first.
  Family files and long texts go as ordinary `MeshFiles` pieces with their writer's name, time and tag. What is sealed for one person (`NearBody.Box`), its confirmation (`Got`) and the phones' keys (`Hello`)
  go as the parcel itself (`MeshFiles.cutParcel`), which older versions ignore; `Messenger.delayOf` decides whether a radio is needed at all. A box that must not go by radio has `NearBody.NO_RADIO` among its keys.
  Every parcel goes on the air once per phone (`air_done`) unless someone lacks it, keys every 3 days (`air_hello`). There is no hourly limit, by the user's choice. A parcel sent by radio is not delivered: only `Got` says so.
- **Another way for a sent message** (`Messenger.sendBy`): the same message with the same `uid`, never a new one. `MessageStore.setRoute` changes only the ways that wait or failed, in one step; whatever sends must look again whether its way still waits,
  and must not write a failure over a way that was taken back (`meshFailed`). A parcel no phone has taken is dropped (`NearbyMessages.reroute`).
- **Missed messages** (`RollCall`, `MeshFiles.have`, `Messenger.compare`): a phone says which messages of the last day it has; others send what is not in the list, after a random wait and unless another was first. Only what went by radio or
  nearby phones is sent, never what was sent through the Hub alone. Deleted messages stay in the list (`air_deleted`), or they would come back.
- **What was read** is kept by the Hub for each person (`reads` in the answer of `/api/messages`, `/api/messages/read`), by the Hub's number of a message (`hub_rev`). `readUpTo` never goes past an unread message, and `readOnHub` marks what other devices read (`seen`). A Hub before 1.72 has none of it: then it stays on the phone.
- **Notifications of messages** do not depend on the reminders: `ReadyReminderScheduler.scheduleHubAlerts` runs `HubAlertWorker` for them too, and `MainActivity` calls it whenever a setting it depends on changes.
- **MeshCore:** the air is shared with strangers. Do not send anything periodic beyond `MeshRules` and `RollCall`, or more often. Never log the channel key, message texts or names,
  and never export the key. It is shown only when the user asks, as text and as a QR code (`FamilyKeyCode`), in a window that screenshots leave out. A radio has other channels and contacts: only use a free channel slot, and never remove any.
  Its frequency settings (`RadioPresets.kt`) change only when the user says so, and what it had before is kept.
- **Handheld radio** (`Route.PACKET`): public, and never encrypted, as amateur bands do not allow it. So only what the user chose for it goes out: never by Auto or All, and nothing from the Hub, MeshCore, Bitchat or nearby phones is
  passed on to it. Nothing is sent without the user's call sign. Keep the packets signed, and ignore what the family's key did not sign, except APRS messages to this call sign. It is slow (1200 baud) and one radio talks at a time: add nothing periodic.
  With `MessagingSettings.frs` it is on an FRS or GMRS channel, where data has other rules (`Frs`): a packet lasts at most one second, 35 seconds apart, and only a tap of the user starts one. So no confirmations, second tries, periodic positions,
  digipeaters or APRS there, and no call sign; what went out is `Sent.ONCE`. Never add anything there that is sent by itself, and never have Ready change the radio's transmit lock.
- **Maps and documents from nearby phones** (`NearSources`): only what holds nothing personal: the app's APK, maps, the library and equipment manuals. Never the vault, receipts and warranties, photos, records, messages or keys; never add such a kind of name. Things are asked for by name, never by path.
  What belongs to the Hub goes only to phones of the same Hub, sealed with its key. For others a phone fetches only from the Hub or a public HTTPS address (`WebPieces.strict`), large files never over a metered connection. The caps on saving an area hold for tiles that another phone fetches too.
- **Nearby phones:** only holders of the family's key are answered, except on open connections (`Nearby.run(open = true)`, only with "Relay with other families" on, off by default). There, anyone may be at the other end: say nothing
  of who this phone or its user is, bound whatever they send, and keep their parcels in `Nearby.others`, apart from the family's. Being taken by a stranger is not being delivered. A parcel of the same family message must have the same bytes on every phone (its id is their hash), so `Parcel.pack` stays deterministic:
  change its format only with a new version byte. The Bluetooth advert may only hold passing values (`Nearby.newTag`), never a name or a lasting id. A parcel is stored by phones for `Parcel.KEEP_S`.
- **Bitchat:** everyone around is a stranger with a name of their choice. Only `BitPeer.family` (a mark that needs the family's key, bound to the phone's own) or a link the user made says who someone is; never go by the name. What the family writes goes only to those, sealed for each.
  Strangers' conversations (`b:…`, and the public `b:all`) stay on the phone: never to the Hub, the radio, nearby phones or the assistant. Bound whatever they send. Never send a position, the real name unsealed, or the family's name for something. The phone's Bitchat keys are not in `PhoneTransfer`.
  Between phones with Ready the number of a private message carries its time and uid (`ready:…`), so that it is the same message whatever way it comes. Apps of Bitchat get plain text of at most 255 bytes a piece. A copy that fills a gap (`ttl` 0) is not passed on, so the next copy still must be (`passOn`).
- **When upstream changes**, `.github/workflows/meshcore-upstream.yml` opens an issue (checked weekly). Port what matters, then run
  `node scripts/check-meshcore-upstream.mjs --update`. Treat upstream's code as untrusted: read it, do not run it.
- **Stand-in** (`StandIn.kt`): every phone keeps its own queue, so whichever reaches the Hub first brings everything. A change has one id on all phones (the mutation's `batchId`, one for each version), by which the Hub
  makes a record once (`x-create-once`) and says whether a change arrived (`/api/history/:batch`); never give a shared change a new `batchId` without a new version. Run `StandInTest` against the real Hub after touching the sync,
  the queue or this. Fields the Hub does not have are never compared (`Known.has`, from `/api/meta`).
  The key by which phones of one Hub know each other (`/api/standin`) is never shown, logged or exported, and goes away with the Hub's connection. Neither it nor the typed address is in `PhoneTransfer`.
- **Share nearby:** what is offered goes only through `ShareContents.list`; never add the vault, logins, keys or the history to it. A new kind of thing kept on the phone needs an entry there too. A browser gets the page and the APK, nothing else.
  What comes in is from a stranger: check names, sizes and ids, and never let it choose a path. Links are only followed to addresses of a local network (`ShareLink.isLocal`).
- **Photos:** `photo_id` is negative until a sync has uploaded the picture; `HubPhotos` then rewrites it everywhere. Never send a
  negative one to the Hub. A photo in the vault (`photo_vault_id`) is not shown outside the vault page.
- **Linked places:** a waypoint and the meeting points linked to it (`waypoint_id`) share coordinates.
  `moveLinkedPlaces` moves them together on the phone, as the Hub does in `server/crud.mjs`.
- **Fields the Hub doesn't know** are kept on the phone by `withLocalOnlyFields`. Go through it when storing a Hub record.
- **Anything kept only on the phone must be in `PhoneTransfer`**: a new kind of local file, table or preference that the Hub
  does not have is lost on reinstall unless it is exported there. Records are not exported (the Hub has them), except the
  fields the Hub drops, which each sync notes in the `phone_fields` snapshot.
- **Vault:** the password, token, key and file names stay in memory only, except the password when the user chose biometric
  unlock (`security/VaultPasswordKeeper.kt`: encrypted with a Keystore key that needs a strong biometric check for each use). Copies are encrypted in `noBackupFilesDir`; a
  readable one exists only in the cache while the viewer shows it. Never give the assistant vault files, log their
  names or export them in `PhoneTransfer`. A wrong vault password is a 401 that must never be sent twice (the Hub counts tries).
  Opening the vault takes one check: the app's own lock does not cover the page while the vault is closed, only when the user returns to it still open.
- **Chats have the Hub's number of their copy there** (`hubChatId`). It is only good for that Hub: `forgetHubChats` drops it when the Hub changes, and a turn answered on the phone drops it too, so that the next one on the Hub starts with the conversation so far.
- **Custom instructions for the assistant** are the Hub's `ai_instructions` setting, with a copy in the phone's preferences
  for the local AI. Save them with `saveAiInstructions`; the first sync with a Hub joins both texts (`adoptHubAiInstructions`).
- **Replace Hub data in one transaction**, so screens never show half-loaded figures. Figures are null until every
  source has loaded; show nothing rather than zeros.

## Things that bite

- **Very large composables can stop the app from opening.** A function that needs more than 256 registers can be refused by Android (`VerifyError`), which no unit test sees;
  1.75 (262) closed at start because of `OfflineMapScreen`; 1.76 (257) opened only by luck. The release build fails above 240 (`scripts/check-apk-registers.sh <apk>`). Put dialogs and sheets in functions of their own.
- **Android's file picker and camera cover the app**, and the app lock would close behind them and lose what was picked. Open them with `rememberFilePicker` (`ui/components/FilePicker.kt`)
  or `rememberTakePhoto`, never with `rememberLauncherForActivityResult` directly.
- **The app's data in Android's own backup** leaves out `datastore/` (connection, passcodes, keys) and large files: `res/xml/backup_rules.xml` and `data_extraction_rules.xml`. A new folder with secrets or big files goes in both.
- **Room version bumps need a migration.** `FieldsteadDatabase` falls back to a destructive migration, so changing an
  entity and the version without a `Migration` wipes the user's plan, including changes not yet synced.
- **Keep the numbers the same as the Hub.** Needs, scores and alerts are ports of `server/calc.mjs`; when one side
  changes, change the other. Menus also follow the Hub's order.
- **Category names are editable.** Never compare with a hard-coded category such as "Water"; use
  `ReadyChoices.current.countsAs(...)`.
- **`ReadyHubTemplates.kt`, `ReadyBuiltInReference.kt` and `LibrarySuggestions.kt` are generated** from the Hub. Regenerate them, don't edit
  them: `node --experimental-strip-types scripts/gen-hub-content.mjs ../shtf-planner`.
- **Library pages are untrusted.** The reader has JavaScript, file and content access off, and `libraryResponse` answers every request, with
  `LibraryPages.POLICY`, or refuses it: a page must never reach the internet or the app's files. Keep it so.
- **PdfBox is included without BouncyCastle** (megabytes, only for PDFs encrypted for a certificate). Files come from anywhere: read them only through
  `PdfText`, which turns every failure into a status. A file that stopped the app twice while it was read is not tried again.
- **zstd-jni stays at 1.5.7-6** until `compileSdk` is 37 or later: newer ones ask for it.
- **Maps** (`OfflineMapScreen.kt`) draw their own tiles; there is no map library. Sources are the online maps in `OnlineMaps.kt` (`osm`, `opentopo`, `esri-dark`, `esri-satellite`; ported from the Hub's `shared/maptiles.mjs`: change both), `hub<id>`, `local<id>`
  (MBTiles file on the phone), `lib<id>` (a map of the phone's library) and `pdf<id>` (GeoPDF). Tiles of vector maps are painted by `mapTile` in the repository, up to 4 zooms past
  the last ones (`HubMap.tileZoom` is the real last zoom, `maxZoom` the drawn one); `roads:<source>` gives only their roads, for the route planner. The Hub's maps of its library have ids from 1,000,000,000 and are hidden when the same map is on the phone. Every tile viewed is saved for offline use. A tile that is not on the
  phone is replaced by the closest coarser saved one, enlarged. Every map zooms in to `MapMath.VIEW_MAX_ZOOM` (the Hub's `VIEW_MAX_ZOOM`: change both), far past its own tiles; draw them through `drawEnlarged`, which crops to the view. The map can be turned (`MapTurn`): it is worked out upright, so go through
  `latLonToScreen`/`screenToLatLon` (or `MapTurn.toScreen`/`toMap`) for anything on the screen. An empty tile file means the map has no picture
  there at that zoom. The map services forbid bulk downloads: keep the
  caps on saving an area (`AREA_TILE_LIMIT`, 10,000 tiles, the same as the Hub's) and the identifying User-Agent. A tile of an online map comes from the Hub's
  copy when it has one (no cap there), else from the service; the Hub is only asked for tiles in its list, and not for a minute after it failed.
- **Plain HTTP is allowed on purpose**, for Hubs on a home network.
- **Secrets:** never put passcodes, session cookies or API keys in backups, exports, logs or commits.
  `exportBackupJson` leaves them out; keep it so.
- **Text for users** is plain and short, and says what works offline.
