# Everblock

An Android app that turns a tablet into a Minecraft Java Edition server. It starts with the tablet, restarts itself if
something goes wrong, backs up the world and updates itself. Friends join over [Tailscale](https://tailscale.com), or
on the same Wi-Fi without it, with or without a Minecraft account.

It runs Minecraft 26.3 and 26.4.1, and you can switch between them.

The server is [Horizon](https://github.com/horizon-rust/horizon), written in Rust. It needs a fraction of the memory
of a Java server.

Made for the Galaxy Tab S10 FE. Other 64-bit ARM tablets with Android 11 or newer and a chip from about 2019 or later
should work too.

## Set it up

### 1. Install the app

1. Download **Everblock.apk** from the [newest release](https://github.com/sevsae/Everblock/releases/latest) and open it.
2. Android asks whether your browser may install apps. Allow it. If Samsung's Auto Blocker stops the installation, you
   have to switch it off to go on (Settings > Security and privacy > Auto Blocker). You can switch it on again afterwards.
3. Open Everblock and choose the Minecraft version.
4. Type the Minecraft names that may join, yours first: the first one becomes the operator.
5. Read and accept the Minecraft EULA, then tap **Create server**. Everblock downloads about 45 MB from Mojang and
   prepares it, which takes a few minutes. Keep the app open until the server runs.
6. Tap **Let it run all the time**, so Android doesn't stop the server to save battery.

### 2. Tailscale, for friends who aren't on your Wi-Fi

1. Install Tailscale from the Play Store on the tablet and sign in.
2. In Android's Settings, search for **VPN**, tap the gear next to Tailscale and turn on **Always-on VPN**.
3. On the [Machines page](https://login.tailscale.com/admin/machines), open the tablet's menu and choose
   **Disable key expiry**. Otherwise the tablet signs out after 180 days.
4. For each friend, choose **Share** in the same menu and send them the link. They need the Tailscale app and an account.

Everblock shows the address to join, which starts with `100.`. On the same Wi-Fi the other address works without Tailscale.

### 3. Keep it on

- Leave the tablet on its charger. Settings > Battery has a battery protection option that stops charging at 80%.
- In Settings > Battery > Background usage limits, add Everblock and Tailscale to **Never auto sleeping apps**.
- If the server still stops now and then, turn on Developer options and **Disable child process restrictions**.

## Minecraft versions

Everyone needs the version the server runs. **Switch to Minecraft …** in the app changes it.

- Going to a newer version, you choose between a copy of your world and a new one. A world can't go back to an older
  version, which is why the newer server gets a copy.
- Each version keeps its own server and world. Switch back and the old one is as you left it.
- On 26.4.1, **Let older Minecraft versions join** lets in players with 1.20.5 and newer. Horizon is still working on
  this, so try it before you rely on it.

## Offline players

**Allow offline players** is on unless you switch it off. It lets people join without a Minecraft account, and nobody's
name is checked: anyone who can reach the server can join as any name on your list, including yours, with your operator
rights. So only share the tablet on Tailscale with people you trust, and never forward the port on your router.

Minecraft sees everyone as a new player when you change this later. They start with an empty inventory until you change
it back.

## Updates and backups

Allow Everblock to install updates when you first tap **Check for updates**. From then on it updates itself while nobody
is playing, after backing up the world. Android may still ask you to confirm now and then.

Updates never change the Minecraft version your server runs. Only you do that.

Backups are kept inside the app, and **Save a backup** puts a copy wherever you like. If you uninstall the app, tick
*Keep app data* or the world is gone.

## How it is built

GitHub builds everything; see [Actions](https://github.com/sevsae/Everblock/actions).

| | |
|---|---|
| `versions/` | the Minecraft versions in the app, and the Horizon version that runs each |
| `tables.py` | makes the tables the app needs to prepare the game files without Java |
| `patches/android.py` | the small changes Horizon needs to run on Android |
| `app/` | the Android app |
| `tests/emulator.py` | uses the app on an Android emulator, when you run the App workflow by hand. Only that can publish a release |
| `pc/make-signing-key.ps1` | makes the key that signs the app, once |

Horizon is under the [LGPL-3.0](https://github.com/horizon-rust/horizon/blob/main/LICENSE). Everblock is not made or
approved by Mojang, Microsoft, Tailscale or Horizon's authors.
