# RideCompare

An Android app that finds the cheapest ride across **Uber, Ola, Rapido and Namma Yatri**, using the real fares from your own accounts.

None of these apps share their prices with other apps, so RideCompare does what you would do by hand: it opens each app, enters your destination, reads every ride option and price on the fare screen, and shows them all in one list, cheapest first. Tap a result to jump into that app, already on the fare screen, ready to book.

## How it works

- **Where to?** Search for a destination (OpenStreetMap search via Photon, free, no key). Pickup is your current location.
- **Share from Google Maps:** in Maps, open a place → Share → RideCompare, and it compares straight away. Dropped pins and `geo:` links work too.
- **Home and Work:** save them once, then compare with one tap. Long-press one to change it.
- **The robot** is an Android accessibility service. When you tap Compare it:
  1. opens each app, straight on the fare screen where the app supports links (Uber, Ola), otherwise taps "Where to?", types the destination and picks the matching suggestion
  2. waits for the fare list and reads ride names, prices (including ranges) and pickup times
  3. moves on to the next app, then brings you back to the results
- **Safety:** it only acts while a comparison is running, and it refuses to tap anything that books, requests, pays or cancels. Booking is always you.
- When a step fails, the screen layout is saved to the app's private files (`files/dumps/`), so the steps can be tuned for that app.

## Install

Not on the Play Store (Google doesn't allow apps that automate other apps). Build and install it yourself:

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Then turn on the robot: **Settings → Accessibility → RideCompare robot**. On Android 13+ you first have to allow it: **Settings → Apps → RideCompare → ⋮ → Allow restricted settings**.

Needs a JDK 17+ and the Android SDK (platform 36).

## Limitations

- Ride apps redesign their screens now and then, which can break the steps for that app until they're updated.
- Each comparison takes about 15–30 seconds per app, and the phone has to stay unlocked while it runs.
- For personal use only.

## Disclaimer

Not affiliated with, endorsed by or connected to Uber, Ola, Rapido or Namma Yatri. Their names are used only to say which apps this works with. RideCompare is for personal use: it reads what those apps show on your own phone, with your own accounts. Automating them may go against their terms of service, so use it at your own risk.

## License

MIT
