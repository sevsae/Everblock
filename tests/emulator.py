"""Uses the app on an Android emulator as an owner would: emulator.py FIRST.apk SECOND.apk

Minecraft's own files can't be on GitHub, so the game files here are stand-ins: the server is set up and started for
real, but its game stops at the missing files. Everything up to that point is checked.
"""
import hashlib, io, json, pathlib, re, subprocess, sys, tarfile, time, uuid
import xml.etree.ElementTree as ET

APP = "io.github.sevsae.everblock"
FILES = f"/data/data/{APP}/files"
PACK = "everblock-game-files-26.3.tar.gz"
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
    end = time.time() + seconds
    while time.time() < end:
        try:
            found = test()
            if found not in (None, False, '', []):  # a found screen element counts as false by itself
                print("ok:", what, flush=True)
                return found
        except (RuntimeError, subprocess.TimeoutExpired, ET.ParseError):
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
    return next((n for n in nodes() if label in (n.get("text") or "") or label == n.get("content-desc")), None)


def find_scrolling(label):
    found = find(label)
    if found is None:
        shell("input swipe 600 1200 600 500 400")
        time.sleep(1)
        found = find(label)
    return found


def tap(label, seconds=30):
    node = wait(f"see '{label}'", lambda: find_scrolling(label), seconds)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    shell(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    return node


def shot(name):
    (shots / f"{name}.png").write_bytes(
        subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def booted():
    adb("wait-for-device", timeout=400)
    wait("Android has started", lambda: shell("getprop sys.boot_completed").strip() == "1", 400)
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    shell("input keyevent 82; svc power stayon true")


def service_on():
    return "isForeground=true" in shell(f"dumpsys activity services {APP}/.Server")


def server_file(name):
    return shell(f"cat {FILES}/server/{name}")


def supervisor_ran():
    """The server's own output, as the app shows it at the bottom of the screen."""
    shell("input swipe 600 1200 600 200 200")
    lines = [t for t in texts() if isinstance(t, str) and len(t) > 60]
    return "\n".join(lines)


def main(first, second):
    booted()
    adb("install", "-g", first)

    print("== Setting up")
    pack = io.BytesIO()
    with tarfile.open(fileobj=pack, mode="w:gz") as tar:
        long_name = "./data/" + "/".join(["a_folder_with_a_long_name"] * 6) + "/recipe.json"
        for name in ("./horizon-resources.json", long_name):
            info = tarfile.TarInfo(name)
            info.size = 2
            tar.addfile(info, io.BytesIO(b"{}"))
    pathlib.Path(PACK).write_bytes(pack.getvalue())
    adb("push", PACK, "/sdcard/Download/")

    shell(f"am start -W -n {APP}/.Main")
    wait("the setup page", lambda: find("Two steps and your server is ready."))
    shot("1-setup")
    tap("Choose the file")
    try:
        tap(PACK, 15)
    except AssertionError:
        tap("Show roots")
        tap("Downloads")
        tap(PACK)
    wait("game files unpacked", lambda: find("Game files are in place."))
    shell(f"test -f '{FILES}/game-files/{long_name}'")

    assert tap("Minecraft names that may join").get("class") == "android.widget.EditText"
    shell("input text Steve_1,Alex")
    shell("input keyevent 111")
    offline = wait("the offline switch", lambda: find_scrolling("Allow offline players"))
    assert offline.get("checked") == "true", "offline players should be allowed unless switched off"
    tap("Create server")
    wait("the EULA is asked for", lambda: find("agree to the Minecraft EULA."))
    tap("OK")
    tap("I agree to the Minecraft EULA")
    shot("2-ready")
    tap("Create server")
    wait("the controls", lambda: find("Stop server"), 90)
    shot("3-controls")

    print("== The server it made")
    config = server_file("server.toml")
    assert re.search(r"^online_mode = false", config, re.M), config
    assert re.search(r"^whitelist = true", config, re.M), config
    allowed = {p["name"]: p["uuid"] for p in json.loads(server_file("whitelist.json"))}
    for name in ("Steve_1", "Alex"):
        digest = bytearray(hashlib.md5(f"OfflinePlayer:{name}".encode()).digest())
        digest[6] = digest[6] & 0x0F | 0x30
        digest[8] = digest[8] & 0x3F | 0x80
        assert allowed[name] == str(uuid.UUID(bytes=bytes(digest))), allowed
    assert [p["name"] for p in json.loads(server_file("ops.json"))] == ["Steve_1"]
    wait("the service is on", service_on)

    def engine():
        return re.search(r'^path = "(.+libhorizon_engine\.so)"', server_file("server.toml"), re.M)

    game = wait("the server knows where the game is", engine)[1]
    print(shell(f"{game} --help 2>&1 | head -5"))
    shell(f"{game} --help > /dev/null")
    said = wait("the server's output is shown", supervisor_ran, 60)
    print("---- server log on screen\n" + said + "\n----")
    assert "can't start" not in said and "CANNOT LINK" not in said, "the game program doesn't load"
    shot("4-log")

    print("== Updating the app")
    adb("install", "-r", "-g", second)
    wait("the service comes back after an update", service_on, 90)
    moved = wait("the server follows the game's new place", lambda: engine()[1] != game and engine()[1])
    shell(f"test -x '{moved}'")

    print("== Restarting the tablet")
    adb("reboot")
    time.sleep(15)
    booted()
    wait("the service comes back after a restart", service_on, 180)

    print("== Stopping")
    shell(f"am start -W -n {APP}/.Main")
    tap("Stop server", 60)
    wait("the start button", lambda: find("Start server"), 150)
    wait("the service is off", lambda: not service_on())
    wait("no server is left running", lambda: not shell("pgrep -f libhorizon_ || true").strip())
    shot("5-stopped")


try:
    main(*sys.argv[1:])
    crashes = adb("logcat", "-b", "crash", "-d")
    assert APP not in crashes, crashes
    print("PASS")
except BaseException:
    try:
        shot("failure")
        print(adb("logcat", "-b", "crash", "-d", check=False)[-6000:])
        print(shell(f"logcat -d | grep -iE 'everblock|horizon|avc: denied' | tail -60", check=False))
    except Exception as error:
        print("no details:", error)
    raise
