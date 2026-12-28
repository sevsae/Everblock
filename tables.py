"""Makes what the app needs to prepare one Minecraft version by itself: tables.py HORIZON_CHECKOUT PREPARE OUT

tables.zip  the tables Horizon computes by running Minecraft's code, which needs Java. No game files are in it.
game.json   where Mojang keeps this version's own files, which each tablet downloads itself.
"""
import concurrent.futures, hashlib, json, pathlib, shutil, subprocess, sys, tempfile, urllib.request

horizon, prepare, out = (pathlib.Path(p).resolve() for p in sys.argv[1:4])
pin = json.loads((horizon / "research-lock.json").read_text())["minecraft"]
version = pin["version"]


def fetch(url, sha1, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(url, timeout=120) as answer:
        data = answer.read()
    if hashlib.sha1(data).hexdigest() != sha1:
        sys.exit(f"{url} is not the file it should be")
    path.write_bytes(data)
    return path


with tempfile.TemporaryDirectory() as work:
    work = pathlib.Path(work)
    game = work / "minecraft"
    folder = game / "versions" / version
    # Mojang's links name the exact file, so they keep working when it publishes a corrected one.
    url = f"https://piston-meta.mojang.com/v1/packages/{pin['manifest_sha1']}/{version}.json"
    about = json.loads(fetch(url, pin["manifest_sha1"], folder / f"{version}.json").read_text())
    client, server, index = about["downloads"]["client"], about["downloads"]["server"], about["assetIndex"]
    wanted = [(client["url"], client["sha1"], folder / f"{version}.jar"),
              (server["url"], server["sha1"], work / "server.jar"),
              (index["url"], index["sha1"], game / "assets" / "indexes" / f"{index['id']}.json")]
    for library in about["libraries"]:
        if file := library["downloads"].get("artifact"):
            wanted.append((file["url"], file["sha1"], game / "libraries" / file["path"]))
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda file: fetch(*file), wanted))
    print(f"downloaded {len(wanted)} files of Minecraft {version}", flush=True)

    prepared = work / "prepared"
    subprocess.run([prepare, "--prepare", "--root", horizon, "--minecraft-dir", game,
                    "--server-jar", work / "server.jar", "--output", prepared], check=True)
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    subprocess.run([prepare, "pack-facts", "--root", horizon, "--resources", prepared,
                    "--out", out / "tables.zip"], check=True)
    keep = ("url", "sha1", "size")
    (out / "game.json").write_text(json.dumps({
        "client": {k: client[k] for k in keep},
        "index": {k: index[k] for k in keep},
        "olderClients": sys.argv[4] if len(sys.argv) > 4 else "",
    }, indent=2) + "\n")
