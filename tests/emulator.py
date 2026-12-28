"""Uses the app on an Android emulator as an owner would: emulator.py FIRST.apk SECOND.apk

Everything is real: the app downloads Minecraft from Mojang, prepares it and runs it, and this script asks the server
for its status like a player's game does. The owner of this repository agreed to the EULA for these test servers.
"""
import io, json, pathlib, re, socket, struct, subprocess, sys, time, zipfile, zlib
import xml.etree.ElementTree as ET

APP = "io.github.sevsae.everblock"
FILES = f"/data/data/{APP}/files"
OLD, NEW = "26.3", "26.4.1"
PROTOCOL = {OLD: 777, NEW: 779}
HOME = {OLD: f"{FILES}/server", NEW: f"{FILES}/server-{NEW}"}
shots = pathlib.Path("screenshots")
shots.mkdir(exist_ok=True)


def adb(*args, check=True, timeout=180):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    out = done.stdout.decode(errors="replace")
    if check and done.returncode:
        raise RuntimeError(f"adb {args}: {out} {done.stderr.decode(errors='replace')}")
    return out


def shell(command, check=True):
    return adb("shell", command, check=check)


def wait(what, test, seconds=60):
    start = time.time()
    while time.time() < start + seconds:
        try:
            found = test()
            if found not in (None, False, "", []):  # a found screen element counts as false by itself
                print(f"ok: {what} ({time.time() - start:.0f} s)", flush=True)
                return found
        except (RuntimeError, OSError, ValueError, IndexError, AttributeError, subprocess.TimeoutExpired, ET.ParseError):
            pass
        time.sleep(1)
    raise AssertionError(f"not within {seconds} s: {what}\nOn screen: {texts()}")


def nodes():
    shell("uiautomator dump /sdcard/ui.xml")
    return list(ET.fromstring(shell("cat /sdcard/ui.xml")).iter("node"))


def texts():
    try:
        return [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")]
    except Exception as error:
        return f"unreadable ({error})"


def find(label):
    return next((n for n in nodes() if label.lower() in (n.get("text") or "").lower()), None)


def swipe(down):
    shell(f"input swipe 600 {1300 if down else 500} 600 {500 if down else 1300} 400")
    time.sleep(1)


def look_for(label):
    """Where the label is on the page, scrolling to the end and back if needed."""
    for down in [True] * 8 + [False] * 9:
        found = find(label)
        if found is not None:
            return found
        swipe(down)
    return None


def tap(label):
    node = wait(f"see '{label}'", lambda: look_for(label), 240)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    shell(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    time.sleep(1)
    return node


def shot(name):
    (shots / f"{name}.png").write_bytes(
        subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def booted():
    adb("wait-for-device", timeout=400)
    wait("Android has started", lambda: shell("getprop sys.boot_completed").strip() == "1", 400)
    # Becoming root restarts the connection, which can also drop it while it is being asked for.
    wait("the test is root", lambda: (adb("root", check=False), adb("wait-for-device"),
                                      shell("id -u").strip() == "0")[-1], 90)
    # The emulator's own home screen sometimes hangs, and the message about it would cover the app.
    shell("settings put global hide_error_dialogs 1; am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
    shell("input keyevent 82; svc power stayon true")
    adb("forward", "tcp:25565", "tcp:25565")


def varint(n):
    out = b""
    while True:
        out += bytes([n & 127 | (128 if n > 127 else 0)])
        n >>= 7
        if not n:
            return out


def number(stream):
    value = shift = 0
    while True:
        byte = stream.read(1)[0]
        value |= (byte & 127) << shift
        shift += 7
        if byte < 128:
            return value


def offered(version):
    """The link to the resource pack that a joining player is offered, or None. Leaves before entering the world."""
    with socket.create_connection(("127.0.0.1", 25565), 10) as link:
        link.settimeout(10)
        stream = link.makefile("rb")
        compressed = joined = False

        def send(body, packed=True):
            body = b"\0" + body if compressed and packed else body
            link.sendall(varint(len(body)) + body)

        send(b"\0" + varint(PROTOCOL[version]) + b"\x09localhost" + struct.pack(">H", 25565) + b"\x02")
        send(b"\0\x07Steve_1" + bytes(16))
        try:
            while True:
                body = stream.read(number(stream))
                # The login's last packet can come as it is although compression is on. The answer has to match it.
                packed = compressed and (joined or body[0] != 2)
                if packed:
                    rest = io.BytesIO(body)
                    size = number(rest)
                    body = zlib.decompress(rest.read()) if size else rest.read()
                if not joined:
                    assert body[0] in (2, 3), f"not let in: {body[:300]}"
                    if body[0] == 3:
                        compressed = True
                    else:
                        send(b"\x03", packed)
                        joined = True
                elif found := re.search(rb"https://[\w./-]+?\.zip", body):
                    return found[0].decode()
                elif b"minecraft\x04core" in body:
                    send(b"\x07\0")  # which data packs this player has: none
        except (TimeoutError, IndexError):
            assert joined
            return None


def ping(protocol):
    """The server's answer to a game that has it in its server list."""
    with socket.create_connection(("127.0.0.1", 25565), 10) as link:
        link.settimeout(10)
        hello = b"\0" + varint(protocol) + b"\x09localhost" + struct.pack(">H", 25565) + b"\x01"
        link.sendall(varint(len(hello)) + hello + b"\x01\0")
        stream = link.makefile("rb")
        number(stream), number(stream)
        return json.loads(stream.read(number(stream)))


def running(version, seconds=420):
    answer = wait(f"Minecraft {version} answers", lambda: (a := ping(777))["version"]["name"] == version and a, seconds)
    assert "Everblock" in json.dumps(answer["description"]), answer


def service_on():
    return "isForeground=true" in shell(f"dumpsys activity services {APP}/.Server")


def file(version, name):
    return shell(f"cat {HOME[version]}/{name}")


def console(version, command):
    libs = pathlib.PurePosixPath(re.search(r'^path = "(.+)"', file(version, "server.toml"), re.M)[1]).parent
    return shell(f"{libs}/libserver_{version}.so --dir {HOME[version]} cmd {command}")


def seed(version):
    return wait("the world's seed", lambda: re.search(r"-?\d{4,}", console(version, "seed"))[0])


def packs(version):
    return sorted(re.findall(r"file/([\w-]+)\.zip", console(version, "datapack list enabled")))


def add_broken_feature(version):
    """As if a feature was switched on that GitHub's check let through, but the server can't load."""
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as zipped:
        zipped.writestr("pack.mcmeta", '{"pack":{"description":"Broken","min_format":121,"max_format":129}}')
        zipped.writestr("data/broken_one/recipe/x.json", '{"type":"minecraft:nope"}')
    folder = f"{HOME[version]}/features"
    chosen = json.loads(file(version, "features/chosen.json"))
    good = chosen["features"][0]
    chosen["features"].append(dict(good, id="broken_one", name="Broken One", sha1="0" * 40))
    pathlib.Path("broken.zip").write_bytes(data.getvalue())
    pathlib.Path("chosen.json").write_text(json.dumps(chosen))
    adb("push", "broken.zip", "chosen.json", "/data/local/tmp/")
    # Copying the app's own files first keeps their owner.
    shell(f"cd {folder} && cp -a chosen.json chosen.old.json && cp -a {good['sha1']}.zip {'0' * 40}.zip"
          f" && cat /data/local/tmp/broken.zip > {'0' * 40}.zip && cat /data/local/tmp/chosen.json > chosen.json")


def main(first, second):
    booted()
    adb("install", "-g", first)

    print("== Setting up", OLD)
    shell(f"am start -W -n {APP}/.Main")
    wait("the setup page", lambda: find("Set up your Minecraft server"))
    shot("1-setup")
    tap(f"Minecraft {OLD}")
    assert tap("Minecraft names that may join").get("class") == "android.widget.EditText"
    shell("input text Steve_1,Alex")
    shell("input keyevent 111")
    offline = wait("the offline switch", lambda: look_for("Allow offline players"))
    assert offline.get("checked") == "true", "offline players should be allowed unless switched off"
    tap("Create server")
    wait("the EULA is asked for", lambda: find("agree to the Minecraft EULA."))
    tap("OK")
    tap("I agree to the Minecraft EULA")
    tap("Create server")
    running(OLD, 1200)
    wait("the app says so", lambda: find(f"Running Minecraft {OLD}"))
    shot("2-running")
    config = file(OLD, "server.toml")
    assert re.search(r"^online_mode = false", config, re.M), config
    assert re.search(r"^whitelist = true", config, re.M), config
    assert {p["name"] for p in json.loads(file(OLD, "whitelist.json"))} == {"Steve_1", "Alex"}
    assert [p["name"] for p in json.loads(file(OLD, "ops.json"))] == ["Steve_1"]
    assert not shell(f"ls {FILES} | grep download || true").strip(), "the download wasn't cleaned up"
    first_seed = seed(OLD)

    print("== Updating the app")
    adb("install", "-r", "-g", second)
    time.sleep(5)
    wait("the service comes back after an update", service_on, 90)
    running(OLD)
    assert seed(OLD) == first_seed

    print("== Custom features")
    shell(f"am start -W -n {APP}/.Main")
    assert packs(OLD) == [] and offered(OLD) is None
    tap("Choose features")
    tap("Swift Blade")
    shot("3-features")
    tap("Continue")
    wait("the feature is on", lambda: packs(OLD) == ["everblock-swift_blade"], 420)
    running(OLD)
    looks = offered(OLD)
    assert looks and looks.endswith("/resources.zip"), looks
    wait("the switch is on", lambda: look_for("Swift Blade").get("checked") == "true")
    tap("Back to the server")
    tap("Stop server")
    wait("the start button", lambda: look_for("Start server"), 150)
    add_broken_feature(OLD)
    tap("Start server")
    wait("the broken feature is undone", lambda: "Broken One" in file(OLD, "features/chosen.json")
         and "broken_one" not in file(OLD, "features/chosen.json"), 420)
    running(OLD)
    wait("only the good feature is on", lambda: packs(OLD) == ["everblock-swift_blade"], 120)
    tap("Choose features")
    wait("the app says what happened", lambda: look_for("couldn't start with Broken One"))
    shot("4-undone")
    tap("Back to the server")

    print("== Switching to", NEW)
    tap(f"Switch to Minecraft {NEW}")
    shot("5-switch")
    tap("A copy of my world")
    running(NEW, 1200)
    assert seed(NEW) == first_seed, "it isn't the same world"
    assert [p["name"] for p in json.loads(file(NEW, "ops.json"))] == ["Steve_1"]
    shell(f"test -f {HOME[OLD]}/world/level.dat")
    assert packs(NEW) == ["everblock-swift_blade"], packs(NEW)
    assert offered(NEW) == looks, offered(NEW)
    wait("the app says so", lambda: find(f"Running Minecraft {NEW}"))

    print("== Older versions")
    assert ping(772)["version"]["protocol"] != 772, "1.21.8 shouldn't be let in yet"
    tap("Let older Minecraft versions join")
    tap("Continue")
    wait("1.21.8 may join", lambda: ping(772)["version"]["protocol"] == 772, 420)
    running(NEW)

    print("== Restarting the tablet")
    adb("reboot")
    time.sleep(15)
    booted()
    wait("the service comes back after a restart", service_on, 240)
    running(NEW)

    print("== Switching back to", OLD)
    shell(f"am start -W -n {APP}/.Main")
    tap(f"Switch to Minecraft {OLD}")
    tap("Continue")
    running(OLD)
    assert seed(OLD) == first_seed

    print("== Switching the feature off")
    tap("Choose features")
    tap("Swift Blade")
    tap("Continue")
    wait("the feature is off", lambda: packs(OLD) == [], 420)
    running(OLD)
    assert offered(OLD) is None, offered(OLD)
    wait("the switch is off", lambda: look_for("Swift Blade").get("checked") == "false")
    tap("Back to the server")

    print("== Stopping")
    tap("Stop server")
    wait("the start button", lambda: look_for("Start server"), 150)
    wait("the service is off", lambda: not service_on())
    wait("no server is left running", lambda: not shell("pgrep -f 'lib(server|engine)_' || true").strip())
    shot("6-stopped")


try:
    main(*sys.argv[1:])
    crashes = adb("logcat", "-b", "crash", "-d")
    assert APP not in crashes, crashes
    print("PASS")
except BaseException:
    try:
        shot("failure")
        for version, home in HOME.items():
            print(f"---- {version}", shell(f"tail -n 40 {home}/logs/latest.log {home}/logs/supervisor.log", check=False))
        print(shell(f"ls -la {FILES}; df -h /data; free -m", check=False))
        print(adb("logcat", "-b", "crash", "-d", check=False)[-6000:])
        print(shell("logcat -d | grep -E 'Everblock|avc: denied|lowmemorykiller' | tail -40", check=False))
    except Exception as error:
        print("no details:", error)
    raise
