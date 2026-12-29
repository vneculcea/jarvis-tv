# Jarvis TV

A glowing, animated home screen for Fire TV and Google TV. Pick your apps next to a spinning reactor; leave the remote alone for two minutes and the TV becomes a live dashboard with a 3D house, your cars, the weather and the real sun and moon.

![The stats screen: weather, a 3D house with two cars, and home readings](docs/img/stats.jpg)

*Every name, reading, house and car in these pictures is made up.*

## Get it

1. Download **[setup.html](https://github.com/vneculcea/jarvis-tv/releases/latest/download/setup.html)** on a Mac or Windows PC and open it.
2. Answer its questions and tick the features you want.
3. Paste the commands it gives you.

The page runs only on your computer. It has the steps for your TV model, explains anything you're missing, and can undo everything.

![The setup page with features to tick](docs/img/setup-features.png)

## What it does

| Home screen | The house at night |
|---|---|
| ![App tiles beside a glowing reactor](docs/img/home.jpg) | ![The 3D house at night under the moon](docs/img/night.jpg) |

**Works on its own**

- The remote's HOME button opens it (Fire TV)
- Weather now, for 24 hours and for six days; US storm warnings
- The sun and moon where they really are over your house, with the moon's phase, distance and next full moon
- Response time, Wi-Fi, free memory, and an optional speed test
- Faster menus, a spoken greeting, on and off hours, and keeping a soundbar awake

**Needs [Home Assistant](https://www.home-assistant.io/)** (free)

- Inside temperature, humidity, CO₂ with a 24-hour chart
- A garage door that opens and closes in the hologram with the real one
- Windows that light up with your lights
- Who's home; your car leaves the picture when you do
- Next calendar event, the song that's playing, last activity at the door
- Experimental: cars that move to match your driveway camera

If you don't have Home Assistant, the setup page greys these out, and each one's *i* button explains how to get what it needs.

![The explanation behind a greyed-out feature](docs/img/setup-info.png)

## Will it work on my TV?

See **[SUPPORTED-TVS.md](SUPPORTED-TVS.md)** for models, firmware versions, and links to the people who worked out how to unlock each one.

- **Tested:** one TV, a TCL 65Q550F with Fire OS 8.1.8.6.
- **Should work:** Fire TVs and sticks with Fire OS 7 or newer.
- **By hand:** Google TV and Android TV. The app opens from its icon; HOME takes extra steps.
- **No:** Samsung, LG, Roku, VIDAA, Vizio, and Fire OS 6 or older. A newer Fire TV stick plugged in gets around it.

The Windows commands and every TV but that one are untested. If you try one, please [open an issue](https://github.com/vneculcea/jarvis-tv/issues) and say how it went.

## Good to know

- **No root.** It uses Android's own debugging connection, which you turn on in the TV's settings and can turn off afterwards.
- **What leaves your TV:** your location, rounded to about a kilometre, goes to [Open-Meteo](https://open-meteo.com/) for weather and, in the US, to the National Weather Service. The network panel and speed test contact Cloudflare. The driveway feature sends a camera picture to the AI service you chose in Home Assistant. Nothing goes to this project.
- **Home Assistant** is linked by signing in on your phone. The TV keeps the key, only reads (except for the driveway picture, which it deletes again), and you can cut it off from your Home Assistant profile.
- **A TV that is on all day uses more electricity** and, on an OLED, can wear unevenly. The stats drift slightly to help, but on and off hours are a good idea.
- **Ads and tracking:** to remove those from a Fire TV, use [dumbtv](https://github.com/humblemuzzu/dumbtv).
- **Amazon's Appstore** can't be opened from here. Install apps from the Appstore website or by voice.

## Build it yourself

Needs JDK 17, and the Android SDK with `platforms;android-30` and `build-tools;34.0.0`. No Gradle.

```bash
cd app && ./build.sh
```

| Path | What it is |
|---|---|
| `app/` | The Android app, plain Java with no libraries |
| `tools/house.js` | Draws the sample house; change it to draw yours |
| `tools/setup.template.html`, `build_setup.py` | The setup page |
| `tools/make_tvs.py` | Makes the TV list from dumbtv's catalog |
| `tools/mock_ha.py` | A pretend Home Assistant for testing |

## Credits and licences

Taking over the HOME button safely, opening HDMI inputs, and the TV catalog all come from **[dumbtv](https://github.com/humblemuzzu/dumbtv)** and its testers. See [CREDITS.md](CREDITS.md).

The code is under the [MIT licence](LICENSE). The two car models are not: they keep their makers' licences, and one is **non-commercial**, so the app as released may not be sold. See [ASSETS.md](ASSETS.md).

This is a fan project. It is not connected to or endorsed by Marvel, Disney, Amazon, Google, TCL, BMW or Home Assistant.

Built with [Claude Code](https://claude.com/claude-code).
