# RideCompare

An Android app that finds the cheapest ride across **Uber, Rapido and Namma Yatri** in Bengaluru.

Pick a destination and you immediately get every ride type (auto, bike, mini, sedan) from all three apps, cheapest first. No account is needed, and RideCompare never opens, reads or controls the ride apps. Tap a fare to jump into that app and see its live price.

Tap any result to jump into that app, on the fare screen where the app supports it.

## How it works

- **From and to:** search for a destination (Ola Maps if you add a key, with OpenStreetMap and the phone's own geocoder as backups). Pickup is your current location by default; tap it to pick any other place, or **Current location** to go back.
- **Share from Google Maps:** in Maps, open a place → Share → RideCompare, and the estimates show straight away. Dropped pins and `geo:` links work too.
- **Home and Work:** save them once, then see the fares with one tap. Long-press one to change it.
- **Estimates:** the road distance and time come from OpenStreetMap routing (OSRM, free, no key), with a traffic factor for Bengaluru (more at rush hour). Each ride type has a rate card: base fare, per km, per minute, minimum and fees. Autos use the Karnataka meter (₹36 for the first 2 km, then ₹18/km). Prices are shown as a range because surge and offers can't be known in advance. The rate cards are in [`Estimate.kt`](app/src/main/java/app/ridecompare/Estimate.kt), so they're easy to update.
- **Your past checks:** earlier versions could read real fares; fares saved from those checks still correct the estimates ("from your trips"). Long-press the note under the estimates to forget them.
- **Uber:** tapping an Uber row opens Uber's own fare list for the same route (via Uber's official ride link), so its real price is one tap away. Rapido and Namma Yatri open on their home screen.

## Install

Not on the Play Store. Build and install it yourself:

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

For much better place search, get a free [Ola Maps](https://maps.olakrutrim.com) API key and add it to `local.properties` (which isn't committed):

```
OLA_MAPS_KEY=your-key
```

Without a key, search uses OpenStreetMap and the phone's own geocoder.

Needs a JDK 17+ and the Android SDK (platform 36).

## Limitations

- Estimates are approximate: surge, tolls, airport fees and offers aren't included, and the apps change their rates now and then.
- For personal use only.

## Disclaimer

Not affiliated with, endorsed by or connected to Uber, Rapido or Namma Yatri. Their names are used only to say which apps this works with. RideCompare's prices are its own estimates, not the apps' official fares.

## License

MIT
