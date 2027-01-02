# Ready for Android

An emergency-preparedness planner for your household that keeps working with no internet. Track supplies, plans, kits,
contacts, maps and documents on your phone.

Use it on its own, or connect it to [Ready](https://github.com/tristandostaler/shtf-planner), the self-hosted web
planner (called the **Hub** in the app), to share one plan between devices.

## What it does

| Area | Highlights |
|---|---|
| **Dashboard** | Current alerts, readiness scores, supply needs and shortfalls, plus a home-screen widget |
| **Alerts** | Official weather and emergency alerts (US and Canada) for your home and, if you turn it on, for **where you are**, at the top of the dashboard and as notifications (weather statements more quietly). **Mark as read** quiets one until it changes or comes back, also in your Hub and on the other phones connected to it. No Hub needed. With a Hub, also Home Assistant sensors such as a warm freezer or a power cut. The last ones received stay readable offline, with their age |
| **Plan** | Scenarios, a stay-or-go plan, recovery and claims after an emergency, household members and medications, contacts and radio channels, vehicles and routes |
| **Stock** | Supplies with photos and expiry dates, go-bags and checklists, documents and cash, manuals and warranties (searched inside with no internet once saved on the phone; zoom in on any page with two fingers or a double tap), power and batteries (how long stored power, solar and generator fuel last), shopping list with everything missing for your goal |
| **Library** | Books, guides and offline sites to read without internet: PDF, EPUB, web pages and Kiwix archives (`.zim`: Wikipedia, medical and repair sites), opened by Ready itself. Download suggestions, search the Kiwix catalogue, look inside an item before you download it, add your own files, search inside them (PDFs too, with no Hub). With a Hub: see what is on this phone, on the Hub or on both, copy anything either way (one item or several; a copy that is cut off goes on where it stopped), and delete from one side only or from both |
| **Offline maps** | Choose between street (OpenStreetMap), topographic (OpenTopoMap), dark and satellite (Esri) maps, from the map's name at the top. Every tile you view is saved. Those saved in browsers are taken from the Hub (version 1.71 or later), also when the internet is down: tap the download button next to a map in the list to copy all that the Hub and, from version 1.88, [phones nearby](#nearby-phones-optional) have of it to the phone. Also opens maps downloaded in the Library, MBTiles files and GeoPDFs, shows your home, meeting points and waypoints, and plans routes offline. It opens on where you are when location is allowed, else on home. Turn the map with two fingers; the compass at the top left then puts north up again. **People** (needs a Hub, version 1.62 or later, a MeshCore radio, or nearby phones) shows where everyone who shares their position is, and shares yours if you turn it on, also while the app is closed. The magnifier goes to typed coordinates, offline too (`45.5017, -73.5673`, `42.36N 71.06W`, `45°30'06"N 73°34'02"W`, MGRS or UTM), or to an address. Long-press the coordinates of a place to copy them; its text can be selected too, to share all of it |
| **Messages** | Texts, emojis, reactions, places on the map, pictures and files to the whole family or one person, through your Hub (version 1.67 or later) and, without internet, through a **MeshCore radio** connected with Bluetooth, a USB cable or Wi-Fi, straight **from phone to phone** over Bluetooth and Wi-Fi Direct, over [**Bitchat**](#bitchat-optional), also to people who have only the Bitchat app (version 1.92 or later), or through a [handheld radio](#handheld-radios-optional) such as a Baofeng UV-5R Mini (version 1.93 or later). **Auto** uses the Hub, nearby phones and Bitchat, and turns to the radio when the Hub is out of reach; you can also choose one way or all. Tap a message you sent to send it another way (version 1.85 or later). Your name can be changed at the top of the page. Works without a Hub |
| **Share nearby** | Give Ready itself, and anything you saved in it, to a phone next to you, with no internet: see [below](#share-ready-and-what-is-in-it) |
| **Stand-in Hub** | When the Hub is down, one phone takes its place for the others: see [below](#when-the-hub-is-down) |
| **Field tools** | Calculators, reference cards and guides that work offline |
| **Tasks & skills** | Recurring maintenance, drills and skills, with reminders on the phone. Choose what notifies in Settings → Reminders & notifications; **Instant alerts** passes on your Hub's weather and home sensor alerts (a water leak, smoke) within seconds |
| **Assistant** | Optional AI chat, through your Hub or directly with Ollama, LM Studio, DeepSeek or another OpenAI-compatible server |
| **Protection** | Biometric or PIN lock, encrypted backups, and undo for changes |

## Install

You need Android 7.0 or later.

1. On your phone, download the APK from the [latest release](https://github.com/tristandostaler/Ready-Android/releases/latest).
2. Open it, and allow installs from your browser if Android asks.

If the release notes say **Test build**, that APK is signed with a throwaway key: it can't update an installed copy of
Ready, and later versions can't update it.

From version 1.80, Ready updates itself: it checks for a new version once a day, tells you on the dashboard and with a notification, and
**More → App update** downloads and installs it. Android asks you to confirm, and the first time to allow Ready to install apps. Your plan stays.
From version 1.84, it also comes from a [phone nearby](#nearby-phones-optional) that has a newer version, without internet.
The daily check can be turned off there.

**Before you uninstall Ready, make a backup** in **Settings & AI → Data & Offline Backup**. Uninstalling deletes
everything stored on the phone.

## Connect to a Hub (optional)

Open **Settings & AI → Ready Server Hub Sync** and pick a connection method:

- **Direct URL:** enter the Hub's address, and its passcode if it has one.
- **Home Assistant App:** enter your Home Assistant address and sign in. The app then finds the Ready add-on.

Changes made offline are saved on the phone and sent when the Hub is reachable. If the same record also changed on the
Hub, the app asks you which version to keep.

Plain HTTP is allowed so that you can reach a Hub on your home network. Use HTTPS or a VPN for anything beyond it.

### When the Hub is down

One phone can stand in for the Hub, so that everyone still sees the same plan. It needs the Hub's version 1.68 or later, and **every phone must have synced with it once before the Hub goes away**.

1. On one phone, open **More → Stand-in Hub** and tap **Stand in for the Hub**. It keeps running with the screen off.
2. The other phones find it while Ready is open: on the same Wi-Fi or hotspot (no internet needed), or as [nearby phones](#nearby-phones-optional). If one does not find it, type the address shown there.
3. When any of the phones reaches the Hub again, it brings everyone's changes. Nothing arrives twice.

Changes to different fields are joined. If two people changed the same field, the newer change is kept, and the other is in **Activity & undo**. A phone cannot stand in for browsers on computers or for the document
vault. Messages and positions go by nearby phones or radio instead.

## Share Ready and what is in it

**More → Share nearby** gives the app to a phone that does not have it, and anything saved in yours: supplies, lists, places, manuals, books, offline maps, messages and more. Neither phone needs internet or a Hub.

1. **Send**: tick what to send besides the app, if anything, and start. Your phone makes its own Wi-Fi network (Android 8 or later), or uses the one both phones are on.
2. **A phone without Ready**: scan the first code with the camera to join the Wi-Fi, and the second one to open a page with the app. Install it, then tap **Open in Ready** on the page.
3. **A phone with Ready**: open **Share nearby → Receive** and scan the second code. It shows what is offered, and adds only what is ticked there.

What arrives is added to what the other phone has; only settings replace theirs. A transfer that breaks off goes on where it stopped. The vault, passwords, logins and keys are never sent. Whoever scans the code can
get what you ticked, until you stop. **Send only the app file another way** hands the app to Quick Share, Bluetooth or a messenger. The Hub (version 1.68 or later) can give the app too: see its settings.

## MeshCore radios (optional)

Each person needs a [MeshCore](https://meshcore.co.uk) radio with its *companion* firmware (the Bluetooth, USB or Wi-Fi one), all on the same radio
settings (see below). Then, on each phone:

1. Open **Messages**, choose your name, and tap **Connect a radio**. A radio talks to one phone app at a time, so
   disconnect it from the MeshCore app first.
   - **Bluetooth**: search, and choose your radio.
   - **USB cable**: plug the radio into the phone (with an OTG adapter if the cable needs one), tap it, and let Ready use it. When Android
     offers to always open Ready for it, accept: it then connects by itself each time you plug it in. Works with boards that have their own USB
     (nRF52, ESP32-S3) or a CP210x, CH340, CH343 or CH9102 chip.
   - **Wi-Fi**: with the phone on the same Wi-Fi, search, or type the radio's address. The Wi-Fi needs no internet. The network's name and
     password are set in the radio's firmware. This also finds RemoteTerm's virtual node.
2. With a Hub, every phone gets the key of the family's channel by itself. Without one, tap **Show the key** on one phone, and **Scan the key** on the others (version 1.70 or later) or type it.

**Places and reactions** (version 1.73 or later): in a conversation, the paper clip → **Place** sends a waypoint, a meeting point, where you are, coordinates or a spot chosen on the map. On the map, tap a place or hold your finger on any spot, then
**Send in Messages**. Whoever gets it can show it on the map or save it as a waypoint. The smiley under a message reacts to it. **Where I am** sends your position once, to those you write to, whether **Share my position** is on or not.
This works through the Hub, by radio and from phone to phone, and the MeshCore Open app understands both. Older versions of Ready show them as codes.

**Read on one, read on all** (version 1.72 or later, with a Hub 1.72 or later): what you read on this phone is also read on your other phones and in browsers with your name, and the other way round. Notifications of what you read elsewhere go away once the phone hears of it from the Hub.

**MeshCore contacts**, **Bitchat** and **MeshCore channels** in the list of conversations open and close with a tap on their title (version 1.92 or later). Closed, they show how many conversations they have and what is unread, and Ready remembers it.

**Notifications** (version 1.71 or later): a phone tells you of new messages, also with the app closed and reminders off. By radio and nearby phones they come at once. Through the Hub, a closed app looks about every
15 minutes; turn on **Settings → Reminders & notifications → Instant alerts** to get them within seconds. What you have not read is also on the dashboard, and a dot on **More** says that something waits.

**One notification for what runs in the background** (version 1.86 or later): sharing your position, the radio, nearby phones, instant alerts, Share nearby and standing in for the Hub share a single notification; open it out to see each. On Android 14 or later you can
swipe it away: it stays away until you turn on something else or Android restarts the app. To never see it, turn off **Running in the background** in Android's notification settings for Ready.

**Radio settings** (version 1.68 or later): once the radio is connected, **Messages → Radio and family channel → Radio settings** shows its frequency and the like, and changes them.

- **Off-grid 433, 869 and 918** are MeshCore's settings for places without repeaters: each radio passes on what it hears by itself, even without its phone. The radio needs recent
  firmware, and an antenna for that frequency. Use the one allowed where you are: 433 or 869 in Europe, 918 in the Americas, Australia and New Zealand.
- **Save these settings** keeps the present ones under a name, and you can type others. What the radio had before a change is kept as **Before the last change**.

Only radios with the same settings hear each other, so everyone has to change, and off-grid you no longer hear your local MeshCore network.

| Over the radio | How |
|---|---|
| Messages | To the family's channel, or directly to one person, with a confirmation |
| Positions | While **Share my position** is on: every 10 minutes, or after 3 if you moved more than 500 m, or at once with **Send now by MeshCore** |
| Pictures and files | Pictures are shrunk to about 5 KB, other files can be about 23 KB after compression; allow a few minutes, or a quarter of an hour for the largest. The full picture goes through the Hub |

Everything Ready sends is compressed with MCMP v3. Of the other MeshCore apps, only MeshCore Open Advanced can read such texts; the paper clip
in a conversation turns compression off. Files and pictures can be read only by Ready. Phones that have both a radio and the Hub pass the family's radio messages on to the Hub.

A radio keeps some messages for a phone that is away from it, but a radio that is off or out of range misses what is sent. Messages to one person say when they were not confirmed.

From version 1.67 on, what was missed is sent again by itself once a radio is back on or in range: the family's messages and files of the last day, by any phone that has them, and
messages to one person that their radio did not confirm. For this, the phones now and then say by radio which messages they have: when a radio connects, when someone is heard again
after half an hour, and every half hour to three hours while nobody is heard, so it can take that long to notice. Messages sent only through the Hub are left out.

## Nearby phones (optional)

Messages, pictures and files can go straight from phone to phone, with no internet, router, Hub or radio. Everyone needs this app
(Android 10 or later). On each phone, open **Messages**, tap **Use nearby phones**, and turn on:

- **Bluetooth**: about 10 to 50 metres, and uses little battery;
- **Wi-Fi Direct**: farther and much faster, but uses more battery. The phones make their own network; nobody has to accept anything.

**Without a Hub, do this first, or the phones ignore each other**: tap **Show the key** on one phone, and **Scan the key** on the others (version 1.70 or later) or type it, once. Show it only to your family:
whoever scans the code can read its messages. It is the same key as for radios. With a Hub, every phone gets it by itself.
On Android 10 to 12, location must also be turned on for phones to find each other.

Phones carry messages for each other: one reaches someone out of range through the phones in between, or later, when somebody who has it comes near. A phone that
reaches the Hub also brings the family's messages from and to those that do not. Messages wait for up to a week. Everything is encrypted with the family's key, and a
message to one person can be read only by that person's phones, also while others carry it. The first message to someone waits until their phone, or one that met it, has been near.

While **Share my position** is on, your position goes this way too: every 5 minutes, or every minute while you move. Phones carry only your last one, for up to a day,
and are told when you stop sharing. Under **People** on the map you can choose to use only nearby phones, or not to use them. Every phone needs version 1.63 or later for this.
Phones also pass on where others are, as they got it from the Hub or by radio (version 1.64 or later), so people without either still see everyone. This includes those who
chose to share only through the Hub or only by MeshCore: it stays within the family's key, and a position kept off the Hub stays off it.

A phone that also has a MeshCore radio passes on by radio what it gets from nearby phones, and the other way around, so two groups far apart stay in touch. By radio go the family's
texts of the last day and positions (as often as with one's own radio), when the Hub does not reach everyone. From version 1.66 on, these go too:

- **pictures and files for the family**: pictures as a small copy, other files up to about 23 KB. Larger ones stay with nearby phones and the Hub;
- **messages to one person**, also pictures and small files, and the confirmation that they arrived. The phones and radios on the way cannot read them. Not those you send with
  **Nearby phones** chosen. The person needs no radio, only a phone near someone who has one. The first message waits until their phone's key has come by, also by radio.

There is no limit on how much a phone passes on. Radio is slow and shared with everyone nearby (a picture is about 35 packets), so many files can keep it busy. Phones with a radio need version 1.66 for messages to one person.

**Share maps, documents and updates** (version 1.84 or later, on while you use nearby phones; the switch is under **Nearby phones**) makes your family's phones a source for each other, also without internet:

- a map shows the pieces that a phone nearby has, and **Save this area offline** gets them from there. The download button next to a map in the list copies all they have saved of it (both phones need version 1.88);
- the **Library** lists what is **On phones nearby**: open it there, or copy it to this phone. Their map files are also in the map's list. What the Hub has too shows both, **Phones nearby** at the top shows only
  what they have, and a copy on its way says where it comes from (version 1.88 or later);
- equipment manuals open from another phone of the same Hub that has them;
- a phone with a newer version of Ready gives it to the others, who find it on the dashboard and under **More → App update**. Android checks that it is the real app before it installs it.

A phone that reaches the Hub or the internet also gets things for one that does not, and a phone in between passes them on. When several have the same map or book, or the internet does too, each gives a
different part at the same time, so it is there sooner. Before parts are mixed, Ready checks that it is the same file. Books, updates and whole areas never use another phone's mobile data; single map pieces and manuals can.
Wi-Fi Direct is much faster for this than Bluetooth. **Only the app itself, maps, the library and equipment manuals are shared this way**, never the vault, receipts, warranties, photos or your plan. Do not put a private file in the Library if your family should not see it.

**Relay with other families** (version 1.65 or later, off until you turn it on, under **Nearby phones**) makes a larger mesh: over Bluetooth, any phone with Ready that has it on
carries your family's messages and positions farther, and yours carries theirs. They stay sealed with the family's key, so nobody can read what they carry or see whose it is. It is kept for two days at most, in up to
50 MB, and nothing larger than 256 KB is passed on this way.

This is between phones with Ready only. To write to people with the Bitchat app, see below.

## Bitchat (optional)

[Bitchat](https://github.com/permissionlesstech/bitchat) is a free app for iPhone and Android that sends messages over Bluetooth from phone to phone. From version 1.92 on, Ready can take part in its mesh, so you can
write to someone who does not have Ready, and every phone with Bitchat around carries your messages farther, up to seven phones far. Open **Messages**, tap **Use Bitchat** and turn it on.

- **Your family's phones with Ready** know each other by the family key; there is nothing more to set up. Messages to the family or one person, places, reactions, pictures and small files go this way with **Auto**, or when you choose **Bitchat**.
- **Someone with the Bitchat app**: they show under **In reach now**, or write to you first. Tap **I know them** and say who it is. From then on they get what you write to the family, and what they write shows under that name.
  Names in Bitchat are free to choose, so compare the key's fingerprint in their app first. They can write to each of you, not to the whole family at once. Places and reactions reach them as plain text.
- **Everyone around** is Bitchat's public chat. Anyone near can read it and write in it; it makes no notification. **Block** someone who bothers you.

Everyone else sees a made-up name such as `anon1234`, or one you choose; only your family's phones see your real one. Messages to the family or one person are encrypted for each phone. They wait for up to a week, and go once the other phone is in
reach. Each goes straight to its receiver through the phones around at that moment: unlike **Nearby phones**, nobody keeps it for later. Files can have about 107 KB; pictures are made small enough. Your position is never shared over Bitchat.
A new phone, or Ready installed again, is someone new for people with the Bitchat app.

Ready uses only Bitchat's Bluetooth mesh: not its location channels and messages over the internet, nor groups, voice and video. It needs Bluetooth, and location turned on for Android 10 to 12.

## Handheld radios (optional)

From version 1.93, Ready sends messages and positions as packets through a handheld radio: a Baofeng UV-5R Mini with the
[Open-UV5R-Mini](https://github.com/MegaTheLEGEND/Open-UV5R-Mini) firmware, or another radio with a Bluetooth KISS modem. It needs no internet, phone network or repeater, and reaches as far as the radio does.
**It has been tested with simulated radios only, not yet with real ones.**

> **Before you transmit:** on amateur frequencies each person needs a licence and uses their own call sign, and encryption is not allowed, so **everyone who listens can read what you send**.
> Your family's key only proves who wrote it. Use a frequency where packet data is allowed in your country.

1. On the radio, install the app **APRS KISS** or **SOFT TNC** from the firmware's web page, and open it on the radio with **MENU → BLUETOOTH** (it is not under APPS). In SOFT TNC, turn Bluetooth on, and press **0** so that the phone may transmit. Close the firmware's own web page or app: the
   radio talks to one at a time.
2. Set every radio of the family to the same frequency.
3. In Ready, open **Messages → Connect a handheld radio**, type your call sign, and tap **Search with Bluetooth**.
4. Everyone needs the same family key. Your Hub gives it to all phones; without one, copy it from one phone to the others, on the same page.
5. In a conversation, choose **Handheld** among the ways to send.

| By handheld | How |
|---|---|
| Messages | To the family or one person, with reactions and places. The other phones confirm; what was lost goes again, up to four times. About 900 characters at most |
| People without Ready | **Write to a call sign** sends ordinary APRS messages, which any APRS radio or app shows and can answer |
| Positions | Only with **Also by handheld radio** on, while **Share my position** is on: every 10 minutes, or after 3 if you moved more than 500 m. Other APRS devices show it too |
| Pictures and files | Not by this way: it is far too slow |

Ready never chooses this way by itself: **Auto** and **All** do not use it, and nothing from your Hub, MeshCore, Bitchat or nearby phones is passed on to it. A packet takes one to three seconds, and only one radio can talk at a time.

### On FRS and GMRS channels

From version 1.94, choose **FRS / GMRS** at the top of the handheld radio's page, on every phone of the family, to use those channels instead of amateur ones. No amateur call sign is needed.

> **Canada:** FRS and GMRS need no licence and no call sign. Use low power: at most 2 W, and 0.5 W on channels 8 to 14.
> **United States:** FRS needs no licence, but GMRS does (a fee, no exam), and you say its call sign by voice.
> Both allow only radios certified for these channels. As far as we know the UV-5R Mini is not, so using it there is your own decision. Other countries have other rules. What you send is not encrypted there either.

At first the radio transmits only on amateur frequencies. Switch it on with **=** held to see the hidden menu, and set **TX LOCK** to GMRS (with **REGION** set to US, also in Canada). Ready never changes the radio's channel or this lock.

Ready keeps to the limits on data, which are the same in Canada and the US, so some things work differently:

| On FRS and GMRS | How |
|---|---|
| Messages | In packets of at most one second, about 40 letters each, with 35 seconds between two. A message has at most 6 packets, so a long one takes about 3 minutes |
| Confirmations | None by themselves, and nothing goes again by itself: ask for an answer. Tap a message and **Send again** if none comes |
| Positions | Only when you tap **Send my position once**, there or under **People** on the map. It works without **Share my position** |
| People without Ready, repeaters | Not by this way |

## Turning all sharing off for a while

**Family sharing**, on the **More** and **Messages** pages (version 1.82 or later), is one switch for **Share my position**, the MeshCore radio, the handheld radio, nearby phones and Bitchat. It shows once one of them is set up.
Turn it off to save battery: nothing of them runs, and it stays off after a restart of the phone. Turn it on again and everything is back as you set it up.

While it is off, your last position is taken back, and messages you send by either radio, nearby phones or Bitchat wait. Messages through your Hub still come and go. Alerts and reminders are not affected,
nor are **Share nearby** and a phone that stands in for the Hub, which have their own **Stop**.

## What leaves your phone

Your plan is stored on the phone. The app contacts:

- **your Hub**, if you connect one. It receives your exact position only while **Share my position** is on (off by default), and the messages you send through it, with the places in them;
- **your MeshCore radio**, if you connect one. It sends your messages and, while **Share my position** is on, your exact position, encrypted for the family's
  channel or for one person. Whoever has the channel's key can read them;
- **your handheld radio**, if you connect one. It sends only the messages for which you choose **Handheld** and, with **Also by handheld radio** on while you share your position, your exact position; on FRS and GMRS only when you tap **Send my position once**. None of it is encrypted: anyone
  who listens can read it, with your name and call sign, and APRS stations may put it on public maps on the internet;
- **nearby phones**, if you turn them on. They exchange encrypted messages and, while **Share my position** is on, your exact position with phones that have your family's key, and pass on the positions of others. Others nearby can notice over Bluetooth that a phone uses Ready, and see the name of its Wi-Fi Direct network, but not whose it is or what it says.
  With **Share maps, documents and updates** on, phones with your family's key can also get the maps, library and equipment manuals on this one, and have it fetch such things from the Hub or the internet;
  With **Relay with other families** on, strangers' phones also carry these messages and positions, still encrypted. They can see when each was made and how large it is, and may recognise your phone by what it carries;
- **phones with Bitchat around**, if you turn Bitchat on. They see a made-up name (or the one you choose) and a key that stays the same, so they can recognise your phone. They carry your messages, encrypted for the receiver, and can see to which phone each one goes.
  What you write to **Everyone around** anyone can read. Your position is never sent, except in a place you put in a message;
- **a phone you share with**, under **Share nearby**: the app, and what you ticked, encrypted for whoever has the code;
- **a phone that stands in for the Hub**, and the phones that use it: your plan and its photos, encrypted, only between phones of the same Hub. Others on the network can see that a phone stands in, but not whose it is;
- **OpenStreetMap**, for map tiles and address searches;
- **OpenTopoMap** and **Esri**, for map tiles, only while you view their maps;
- **the Kiwix catalogue**, and the site of each file you choose to preview or download, if you use the library;
- **the AI service you choose**, if you use the assistant. It receives your messages and the parts of your plan needed to
  answer them.

## Build from source

You need JDK 17 or later and the Android SDK (platform 36.1), with `ANDROID_HOME` set.

```bash
# Once: create the debug signing key, which is not in the repository
keytool -genkeypair -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"

bash gradlew :app:assembleDebug          # APK in app/build/outputs/apk/debug/
bash gradlew :app:testDebugUnitTest      # unit tests
```

The app is written in Kotlin with Jetpack Compose, Room and OkHttp. [AGENTS.md](AGENTS.md) describes the code layout, how
sync works and how releases are made.

## Safety

Ready is a planning aid. Its calculators, guides, routes and AI answers can be wrong or out of date. Check anything
important against official sources, and follow the instructions of your local authorities in an emergency.

## License

The code is under the [MIT License](LICENSE).

The MeshCore client is ported from [MeshCore Open Advanced](https://github.com/HDDen/meshcore-open), including its compression model
(MIT License, © 2025 zjs81). The set-up of USB serial chips follows
[usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT License, © mik3y and Google Inc.).

Map data is © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright). The topographic map is by
[OpenTopoMap](https://opentopomap.org/about) (CC-BY-SA), with SRTM elevation data; the dark and satellite maps are
powered by [Esri](https://www.esri.com) and its data providers, under Esri's terms. The bundled fonts (Inter,
JetBrains Mono, Plus Jakarta Sans and Space Grotesk) are under the
[SIL Open Font License 1.1](https://openfontlicense.org).
