# RideCompare

An Android app that finds the cheapest ride across **Uber, Rapido and Namma Yatri** in Bengaluru.

It works in two steps:

1. **Instant estimates.** Pick a destination and you immediately get every ride type (auto, bike, mini, sedan) from all three apps, cheapest first. No apps are opened and no account is needed.
2. **Exact prices, when you want them.** None of these apps share live fares with other apps, so for real prices (with surge and your offers) RideCompare does what you would do by hand: it opens each app, enters your destination and reads the fare screen.

Tap any result to jump into that app, on the fare screen where the app supports it.

## How it works

- **From and to:** search for a destination (OpenStreetMap search via Photon, free, no key). Pickup is your current location by default; tap it to pick any other place, or **Current location** to go back.
- **Share from Google Maps:** in Maps, open a place → Share → RideCompare, and the estimates show straight away. Dropped pins and `geo:` links work too.
- **Home and Work:** save them once, then see the fares with one tap. Long-press one to change it.
- **Estimates:** the road distance and time come from OpenStreetMap routing (OSRM, free, no key), with a traffic factor for Bengaluru (more at rush hour). Each ride type has a rate card: base fare, per km, per minute, minimum and fees. Autos use the Karnataka meter (₹36 for the first 2 km, then ₹18/km). Prices are shown as a range because surge and offers can't be known in advance. The rate cards are in [`Estimate.kt`](app/src/main/java/app/ridecompare/Estimate.kt), so they're easy to update.
- **Exact prices** come from an Android accessibility service (the "robot") for **Rapido and Namma Yatri**. When you tap Get exact prices it:
  1. starts each app fresh on its home screen and opens its search
  2. if you chose a pickup, types it into the app's pickup box and picks the matching suggestion (answering Rapido's "booking for someone else?" with no, and confirming Namma Yatri's pickup point)
  3. types the destination and picks the matching suggestion
  4. reads every ride option and price from the fare list, scrolling through it, then moves on and finally brings you back
- **Learns your real fares:** every Get exact prices run saves the real fares with the route's distance and time (on the phone only). Once a ride type has been checked twice, its estimate is corrected by the median of *real fare ÷ rate card* over your last 15 checks, with a tighter range, and its rows say "from your trips". Long-press the note under the estimates to forget the history.
- **Uber** hides its screens from automation apps, so Uber shows estimates. Tapping an Uber row opens Uber's own fare list for the same route (via Uber's official ride link), so its real price is one tap away.
- **Off unless you ask:** banking and UPI apps (GPay, PhonePe…) refuse to open while any accessibility service is on. So the robot is only switched on for a check: Get exact prices takes you to its switch, comes back and checks, then the robot switches itself off again.
- **Safety:** the robot only acts while a comparison is running. It is locked to the ride app it's checking: if any other app comes to the front it stops, and it never reads or touches other apps. It refuses to tap anything that books, requests, pays, bargains or cancels. Booking is always you.
- **When it breaks:** if a step fails, the robot starts that app afresh and tries once more. If it still fails, the app shows what went wrong with a **Send report** button: the report has the step, the ride app's version and the layout of the ride app's screen at that moment (never another app's), so the steps can be fixed. The last 10 are kept in the app's private files.

## Install

Not on the Play Store (Google doesn't allow apps that automate other apps). Build and install it yourself:

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

For much better place search, get a free [Ola Maps](https://maps.olakrutrim.com) API key and add it to `local.properties` (which isn't committed):

```
OLA_MAPS_KEY=your-key
```

Without a key, search uses OpenStreetMap and the phone's own geocoder.

Estimates work right away. For exact prices, tap **Get exact prices**: it opens the robot's switch for you, and the robot turns itself off after each check. On Android 13+ you first have to allow it: **Settings → Apps → RideCompare → ⋮ → Allow restricted settings**.

Needs a JDK 17+ and the Android SDK (platform 36).

## Limitations

- Estimates are approximate: surge, tolls, airport fees and offers aren't included, and the apps change their rates now and then.
- Ride apps redesign their screens now and then, which can break the steps for that app until they're updated.
- Exact prices take about 15–30 seconds per app, and the phone has to stay unlocked while it runs.
- For personal use only.

## Disclaimer

Not affiliated with, endorsed by or connected to Uber, Rapido or Namma Yatri. Their names are used only to say which apps this works with. RideCompare is for personal use: it reads what those apps show on your own phone, with your own accounts. Automating them may go against their terms of service, so use it at your own risk.

## License

MIT
