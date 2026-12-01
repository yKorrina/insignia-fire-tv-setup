# Insignia Fire TV cleanup

My setup for the Insignia 43" Fire TV (NS-43F501NA26). It turns off Amazon's ads, tracking and all the
preinstalled apps I don't use, and swaps Amazon's home screen for a simple black one.

Nothing gets deleted. Apps just get turned off, and `undo.bat` turns them all back on.

This is built off [fire-tv-cleanup](https://github.com/itsmeterrylin/fire-tv-cleanup) by itsmeterrylin.
I used their prompt, scripts and launcher and set it all up for my TV. Go check theirs out if you have a
different TV, it covers a lot more models.

![home screen](pics/home.png)

## What you need

- A Windows PC on the same network as the TV
- Python 3 from [python.org](https://www.python.org/downloads/). When installing, tick **Add python.exe to PATH**.

## 1. Turn on ADB on the TV

1. On the TV go to **Settings > Device & Software > About**
2. Click the TV's name 7 times until it says you're a developer
3. Go back one screen, open **Developer Options** and turn on **ADB Debugging**
4. Write down the TV's IP address from **Settings > Device & Software > About > Network**

ADB Debugging turns itself off when the TV restarts, so if it stops connecting later, turn it back on.

## 2. Run it

Double click **setup.bat**.

- The first time it asks for the TV's IP address and spends a minute downloading what it needs.
- The TV will pop up asking to allow debugging. Tick **Always allow from this computer** and press OK.

That's it. It takes about 2 minutes. When it's done, press Home on the remote.

It also saves a list of what the TV had before into the `backups` folder, just in case.

## What gets turned off

Everything is listed in [apps-to-disable.txt](apps-to-disable.txt). Basically:

- Amazon's tracking and usage data stuff
- Ads, the sponsored screensaver, shopping and the "recommended for you" rows
- Netflix, Prime Video, Amazon Music, Luna, Silk, Amazon Photos, Amazon Kids, News, AirPlay
- Alexa, screen mirroring and casting
- The popups that force you to update (normal system updates still work)

If you want to keep any of those, put a `#` in front of that line before you run setup.

A few Amazon things can't be turned off at all, Fire OS just blocks it (the updater, crash reports,
usage stats). The list doesn't include those.

## Undo

Double click **undo.bat**. It turns everything back on and puts Amazon's home screen back. It also asks
if you want to delete the new home screen app.

## The new home screen

- **Home** opens it. Amazon's screen can flash for a second first, that's normal.
- Your apps sit at the bottom: Files, Media Player, Appstore and YouTube. YouTube shows up once you
  install it from the Appstore. Media Player calls itself "Gallery".
- Any other apps you install show up in a grid below. Press down to get to them.
- **Inputs** at the top has HDMI 1-3, AV and Live TV. Press Back to get out of an input.
- **Rearranging apps:** highlight one and press the Menu button (the one with 3 lines), or hold OK.
  You get Move Left / Move Right, and on other apps Pin to Dock.
- **Want Amazon's home screen for a bit?** Highlight the gear icon in the top right, press Menu and
  pick Use Amazon Home Screen. Do the same to switch back.

![inputs menu](pics/inputs.png)

Why it works like this: Fire OS doesn't let you change the home app, so the new home screen uses an
accessibility service that opens it whenever Amazon's home screen comes up. Same deal with HDMI. Amazon
only lets its own apps switch inputs, so the home screen has its own small player for HDMI and AV.

## Other stuff you can do

Open the folder, click the address bar, type `cmd` and press Enter. Then:

```
tv enable com.netflix.ninja           turn one app back on (names are in apps-to-disable.txt)
tv disable com.netflix.ninja          turn one app off
tv wallpaper C:\path\to\picture.jpg   put a picture behind the home screen
tv wallpaper off                      back to black
tv screenshot                         save a screenshot of the TV
tv ip                                 change the TV's IP address
tv install                            reinstall just the home screen
```

You can also turn an app back on from the TV: **Settings > Applications > Manage Installed
Applications**, pick the app, **Enable**.

## Changing the home screen

The code is in the `launcher` folder. The starting dock apps and hidden apps are in
`launcher/app/src/main/res/values/config.xml`.

To rebuild it you need Android Studio installed (it comes with Java and the Android SDK). Then:

```
tv build
tv install
```

If you build it on a different PC than the one that built the copy on the TV, `tv install` will ask to
remove the old one first. That just resets your dock order.

## Credits

- [fire-tv-cleanup](https://github.com/itsmeterrylin/fire-tv-cleanup) by itsmeterrylin. The prompt, the
  debloat approach, the ADB scripts and the home screen launcher all come from there.
- [tv-vibehack](https://github.com/Gathin23/tv-vibehack) by Gathin, which fire-tv-cleanup is forked from
  (MIT license, see `LICENSE`).

Uses the Outfit font (SIL Open Font License, see `launcher/FONT-LICENSE-OFL.txt`). The screensaver photos
in the launcher are from Unsplash, see [CREDITS.md](CREDITS.md).
