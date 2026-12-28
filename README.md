# Everblock

An Android app that turns a tablet into a Minecraft Java Edition 26.3 server. It starts with the tablet, restarts
itself if something goes wrong, backs up the world and updates itself. Friends join over
[Tailscale](https://tailscale.com), with or without a Minecraft account.

The server is [Horizon](https://github.com/horizon-rust/horizon), written in Rust. It needs a fraction of the memory
of a Java server.

Made for the Galaxy Tab S10 FE. Other 64-bit ARM tablets with Android 11 or newer and a chip from about 2019 or later
should work too.

## Set it up

### 1. On your PC: pack the game files

Minecraft's own files can't be shared here, so they come from your copy of the game. Play 26.3 once in the Horizon
launcher, then run [`pc/pack-game-files.ps1`](pc/pack-game-files.ps1). Copy the `everblock-game-files-26.3.tar.gz` it
makes to the tablet's Downloads folder, with a USB cable for example. Keep that file to yourself.

### 2. On the tablet: install the app

1. Download **Everblock.apk** from the [newest release](https://github.com/sevsae/Everblock/releases/latest) and open it.
2. Android asks whether your browser may install apps. Allow it. If Samsung's Auto Blocker stops the installation, you
   have to switch it off to go on (Settings > Security and privacy > Auto Blocker). You can switch it on again afterwards.
3. Open Everblock and choose the game files.
4. Type the Minecraft names that may join, yours first: the first one becomes the operator.
5. Read and accept the Minecraft EULA, then tap **Create server**.
6. Tap **Let it run all the time**, so Android doesn't stop the server to save battery.

### 3. Tailscale

1. Install Tailscale from the Play Store on the tablet and sign in.
2. In Android's Settings, search for **VPN**, tap the gear next to Tailscale and turn on **Always-on VPN**.
3. On the [Machines page](https://login.tailscale.com/admin/machines), open the tablet's menu and choose
   **Disable key expiry**. Otherwise the tablet signs out after 180 days.
4. For each friend, choose **Share** in the same menu and send them the link. They need the Tailscale app and an account.

Everblock shows the address to join, which starts with `100.`. On the same Wi-Fi the other address works without Tailscale.

### 4. Keep it on

- Leave the tablet on its charger. Settings > Battery has a battery protection option that stops charging at 80%.
- In Settings > Battery > Background usage limits, add Everblock and Tailscale to **Never auto sleeping apps**.
- If the server still stops now and then, turn on Developer options and **Disable child process restrictions**.

## Offline players

**Allow offline players** is on unless you switch it off. It lets people join without a Minecraft account, and nobody's
name is checked: anyone who can reach the server can join as any name on your list, including yours, with your operator
rights. So only share the tablet on Tailscale with people you trust, and never forward the port on your router.

Minecraft sees everyone as a new player when you change this later. They start with an empty inventory until you change
it back.

## Updates and backups

Allow Everblock to install updates when you first tap **Check for updates**. From then on it updates itself while nobody
is playing, after backing up the world. Android may still ask you to confirm now and then.

A new Minecraft version is never installed by itself, because everyone's game and the game files have to change with it.

Backups are kept inside the app, and **Save a backup** puts a copy wherever you like. If you uninstall the app, tick
*Keep app data* or the world is gone.

## How it is built

GitHub builds everything; see [Actions](https://github.com/sevsae/Everblock/actions).

| | |
|---|---|
| `horizon.conf` | the Horizon version to build |
| `patches/android.py` | the small changes Horizon needs to run on Android |
| `app/` | the Android app |
| `tests/emulator.py` | uses the app on an Android emulator, when you run the App workflow by hand |
| `pc/make-signing-key.ps1` | makes the key that signs the app, once |

Horizon is under the [LGPL-3.0](https://github.com/horizon-rust/horizon/blob/main/LICENSE). Everblock is not made or
approved by Mojang, Microsoft, Tailscale or Horizon's authors.
