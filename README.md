# Everblock

A Minecraft: Java Edition 26.3 server that lives on an Android tablet and looks after itself. Friends reach it over
[Tailscale](https://tailscale.com), so no port is opened to the internet.

- **Light.** The server is [Horizon](https://github.com/horizon-rust/horizon), written in Rust: no Java, no Linux
  emulation. Horizon's own benchmark, on a PC, measured 353 MB idle against 2.5 GB for Paper.
- **Starts by itself** when the tablet boots, and comes back if the game crashes or Android closes it.
- **Backs itself up** every 6 hours, keeping the last 8.
- **Updates itself** from this repository once a day, only while nobody is playing. If a new version doesn't start,
  it goes back to the old one.
- **Control screen** in the browser: players, speed, console, backups.

## What you need

- A 64-bit ARM tablet that stays plugged in, with about 4 GB free. Made for the Samsung Galaxy Tab S10 FE.
- A Windows PC with the [Horizon launcher](https://playhorizon.dev), on which Minecraft 26.3 has been played once. It
  supplies the game files, from your own copy of Minecraft. They are Mojang's, so they are not in this repository.

## Set it up

### 1. On the PC: pack the game files

Download [pc/pack-game-files.ps1](pc/pack-game-files.ps1), then in PowerShell, in the folder you saved it to:

```powershell
powershell -ExecutionPolicy Bypass -File .\pack-game-files.ps1
```

Copy `everblock-game-files-26.3.tar.gz` (about 420 MB) from your desktop to the tablet's **Downloads** folder, by USB
cable or Quick Share. Keep it to yourself.

### 2. On the tablet: install the apps

1. **Tailscale**, from the Play Store. Sign in and connect.
2. **Termux**, **Termux:Boot** and **Termux:API**, all three from [F-Droid](https://f-droid.org/packages/com.termux/).
   Not from the Play Store: that Termux works differently, and the three must come from the same place.
3. Open **Termux:Boot** once. Android doesn't let it start anything until you have.

### 3. On the tablet: stop Android from closing it

Menu names can differ a little between One UI versions.

- Settings → Apps → *each of* Termux, Termux:Boot, Termux:API, Tailscale → Battery → **Unrestricted**.
- Settings → Battery → Background usage limits → **Never sleeping apps**: add the same four.
- Settings → About tablet → Software information → tap **Build number** 7 times. Then Settings → Developer options →
  turn on **Disable child process restrictions**.
- Settings → Connections → More connection settings → VPN → the gear next to Tailscale → **Always-on VPN**.
- Settings → Battery → **Battery protection** → Maximum, since the tablet stays plugged in.

### 4. In Termux: install Everblock

```sh
curl -fsSLO https://raw.githubusercontent.com/sevsae/Everblock/main/install.sh && sh install.sh
```

It asks you to accept the Minecraft EULA, then for a world name, and which players may join. Then the server is up.

### 5. In Tailscale's admin page

On [the Machines page](https://login.tailscale.com/admin/machines), open the tablet's **⋯** menu:

- **Disable key expiry**. Otherwise the tablet drops off Tailscale after 180 days.
- **Share** sends a friend a link to this one device. They need Tailscale and their own account.

## Play

In Minecraft 26.3, add a server with the tablet's Tailscale address (`100.x.y.z`, shown in the Tailscale app). At home,
the tablet's Wi-Fi address works too, without Tailscale.

## Everyday use

In Termux:

| | |
|---|---|
| `everblock status` | players, speed, memory |
| `everblock panel` | open the control screen |
| `everblock remote 100.x.y.z` | open the control screen from your other Tailscale devices too |
| `everblock allow NAME` / `everblock op NAME` | let a player join / make them an operator |
| `everblock stop` / `everblock start` | turn it off / on; it stays that way when the tablet restarts |
| `everblock backup` / `everblock update` | do it now instead of waiting |

The control screen's own Stop button only pauses the server: Everblock starts it again within a minute. Use
`everblock stop` to keep it off.

## Good to know

- After a restart, unlock the tablet once. Android doesn't start apps like Termux before that.
- Everything is in `~/everblock` inside Termux: the world in `world/`, backups in `world/backups/`. Uninstalling Termux
  deletes them, so copy a backup somewhere else now and then: `cp ~/everblock/world/backups/*.zip ~/storage/downloads/`
- A new Minecraft version isn't taken automatically, because it needs new game files and every player has to change
  version too.

## How it's built

`horizon.env` names the Horizon commit. GitHub builds it for Android with the small changes in
[patches/android.py](patches/android.py), tests it inside Termux on an ARM64 machine, and publishes a release only when
that passes. [everblock](everblock) is the script that runs on the tablet.

Horizon is under the GNU LGPL 3.0 or later; its licence and notices are in every release. Not an official Minecraft
product. Not approved by or associated with Mojang or Microsoft.
