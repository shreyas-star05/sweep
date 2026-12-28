"""Drives the real app on a virtual phone: update over the old version, pull an event, bin it, undo it."""
import base64, datetime as dt, io, json, os, re, subprocess, sys, time, urllib.request
from PIL import Image

PKG = "com.sweep.app"
DIR = "shots"


def photos():
    """Five shots of one place + three others at one 'party' yesterday, two WhatsApp copies today, and noise."""
    os.makedirs("pics/cam", exist_ok=True)
    os.makedirs("pics/wa", exist_ok=True)

    def ls(repo, path):
        req = urllib.request.Request(f"https://api.github.com/repos/{repo}/contents/{path}",
                                     headers={"Authorization": "Bearer " + os.environ.get("GH_TOKEN", "")} if os.environ.get("GH_TOKEN") else {})
        return [f["download_url"] for f in json.load(urllib.request.urlopen(req)) if re.search(r"jpe?g$", f["name"], re.I)]

    def get(url):
        return Image.open(io.BytesIO(urllib.request.urlopen(url).read())).convert("RGB")

    def save(im, path, when=None, q=88):
        im.thumbnail((1200, 1200))
        ex = Image.Exif()
        if when:
            ex[0x0132] = when.strftime("%Y:%m:%d %H:%M:%S")
            ex.get_ifd(0x8769)[0x9003] = when.strftime("%Y:%m:%d %H:%M:%S")
        im.save(path, quality=q, exif=ex)
        if when:
            os.utime(path, (when.timestamp(), when.timestamp()))  # a camera file is written when it's shot

    place = ls("rperrot/ReconstructionDataSet", "CognacStJacquesDoor")
    noise = ls("EliSchwartz/imagenet-sample-images", "")[::40]
    y = dt.datetime.now().replace(hour=18, minute=0, second=0, microsecond=0) - dt.timedelta(days=1)
    for i in range(5):
        t = y + dt.timedelta(minutes=25 * i)
        save(get(place[i]), f"pics/cam/{t:%Y%m%d_%H%M%S}.jpg", t)
    for i in range(3):
        t = y + dt.timedelta(minutes=10 + 25 * i)
        save(get(noise[i]), f"pics/cam/{t:%Y%m%d_%H%M%S}.jpg", t)
    for i in range(4):
        t = y - dt.timedelta(days=4 + i, hours=i)
        save(get(noise[5 + i]), f"pics/cam/{t:%Y%m%d_%H%M%S}.jpg", t)
    for i in range(2):
        save(get(place[6 + i]), f"pics/wa/IMG-{dt.date.today():%Y%m%d}-WA000{i}.jpg", None, 45)
    for i in range(3):
        save(get(noise[12 + i]), f"pics/wa/IMG-{dt.date.today():%Y%m%d}-WA001{i}.jpg", None, 45)


def sh(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, text=True)
    if check and r.returncode:
        raise SystemExit(f"adb {a}: {r.stdout}{r.stderr}")
    return r.stdout


def shot(name):
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    im = Image.open(io.BytesIO(raw)).convert("RGB")
    im.thumbnail((420, 940))
    b = io.BytesIO()
    im.save(b, "JPEG", quality=60)
    print(f"SHOT {name} {base64.b64encode(b.getvalue()).decode()}", flush=True)


def nodes():
    for _ in range(6):
        sh("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        x = sh("shell", "cat", "/sdcard/ui.xml")
        if "<node" in x:
            out = []
            for n in re.findall(r"<node[^>]*>", x):
                t = re.search(r' text="([^"]*)"', n).group(1) or re.search(r'content-desc="([^"]*)"', n).group(1)
                b = [int(v) for v in re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', n).groups()]
                out.append((t.replace("&amp;", "&"), b))
            return out
        time.sleep(1)
    return []


def find(rx, wait=20):
    end = time.time() + wait
    while True:
        for t, b in nodes():
            if t and re.search(rx, t):
                return t, b
        if time.time() > end:
            return None, None
        time.sleep(1)


def tap(rx, wait=20):
    t, b = find(rx, wait)
    if not b:
        shot("missing")
        print([t for t, _ in nodes() if t])
        fail(f"could not find '{rx}'")
    sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
    time.sleep(1.5)
    return t


def fail(m):
    print(sh("logcat", "-d", "-t", "400", "AndroidRuntime:E", "tflite:V", "*:S"))
    print("RESULT FAIL", m)
    raise SystemExit(1)


def visible():
    return len(re.findall(r"^Row", sh("shell", "content query --uri content://media/external/images/media --projection _id"), re.M))


def ok(m):
    print("RESULT ok  ", m, flush=True)


def confirm():
    """Android's own 'move to trash?' sheet."""
    t, b = find(r"^(Allow|Move to trash|Move|Restore|OK)$", 8)
    if b:
        sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
        time.sleep(2.5)
    return t


def run():
    sh("shell", "mkdir -p /sdcard/DCIM/Camera '/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images'")
    sh("push", "pics/cam/.", "/sdcard/DCIM/Camera/", check=True)
    sh("push", "pics/wa/.", "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/", check=True)
    sh("shell", "content call --uri content://media --method scan_volume --arg external_primary")
    time.sleep(5)
    n = visible()
    print("photos on the phone:", n)
    if n != 17:
        fail(f"expected 17 photos, phone lists {n}")

    sh("install", "old.apk", check=True)
    for p in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        sh("shell", "pm", "grant", PKG, "android.permission." + p)
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    if not find("Smart Sweep", 60)[1]:
        fail("old version did not open")
    time.sleep(8)
    sh("shell", "am", "force-stop", PKG)
    print(sh("install", "-r", "new.apk", check=True).strip())
    sh("logcat", "-c")
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    if not find("Pull the rest", 60)[1]:
        shot("start")
        fail("new version did not open after the update")
    ok("updates over the old version")
    end = time.time() + 120
    while time.time() < end and find("Learning what|Studying", 1)[1]:
        time.sleep(1)
    shot("home")

    tap("Pull the rest")
    find("Camera", 10)
    tap("Camera$")
    shot("pick")
    cells = [b for t, b in nodes() if re.search(r"^\d{8}_\d{6}\.jpg$", t)]
    print("camera photos shown:", len(cells))
    b = cells[1]
    sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
    title, _ = find(r"\d+ pulled", 30)
    time.sleep(2)
    shot("pulled")
    print([t for t, _ in nodes() if t])
    if not title or "10 pulled" not in title:
        fail(f"wanted the 8 party photos + 2 WhatsApp copies, got: {title}")
    if not find(r"6:00 PM – 7:40 PM", 3)[1]:
        fail("event dates on screen are wrong")
    ok("pulled the whole event plus friends' WhatsApp copies: " + title)
    tap("Looks the same")
    time.sleep(1)
    shot("looks")
    tap("Same event")

    print("button:", tap(r"^Bin 10 "))
    print("Android asked:", confirm())
    time.sleep(2)
    shot("binned")
    if visible() != n - 10:
        fail(f"expected {n - 10} photos left, phone lists {visible()}")
    ok("all 10 moved to the recycle bin in one go")

    if not find("UNDO", 3)[1]:
        print("undo bar gone, using the one on the home screen")
        sh("shell", "input", "keyevent", "BACK")
        time.sleep(1)
        tap("Undo, bring them all back")
    else:
        tap("^UNDO$")
    print("Android asked:", confirm())
    time.sleep(4)
    shot("undone")
    if visible() != n:
        fail(f"undo: expected {n} photos, phone lists {visible()}")
    ok("undo brought all 10 back")

    # Undo must also work after the app was closed. This time without Android's pop-ups.
    sh("shell", "appops", "set", PKG, "MANAGE_MEDIA", "allow")
    sh("shell", "am", "force-stop", PKG)
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    tap("Smart Sweep", 60)
    time.sleep(4)
    shot("swipe")
    w, h = [int(v) for v in re.search(r"(\d+)x(\d+)", sh("shell", "wm", "size")).groups()]
    sh("shell", "input", "swipe", str(w // 2), str(h * 2 // 5), str(w // 2), str(h * 2 // 5), "900")
    if not find(r"\d+ pulled", 15)[1]:
        shot("hold")
        fail("holding a photo while swiping did nothing")
    time.sleep(1.5)
    shot("hold")
    ok("holding a photo while swiping pulls the rest")
    k = int(re.search(r"Bin (\d+)", tap(r"^Bin \d+")).group(1))
    time.sleep(4)
    if visible() != n - k:
        fail(f"no-popup bin: expected {n - k}, phone lists {visible()}")
    ok(f"no-popup mode binned {k} in one tap")
    sh("shell", "am", "force-stop", PKG)
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    tap("Undo, bring them all back", 60)
    time.sleep(5)
    shot("after")
    if visible() != n:
        fail(f"undo after closing: expected {n}, phone lists {visible()}")
    ok("undo works even after closing the app")
    if "FATAL EXCEPTION" in sh("logcat", "-d", "AndroidRuntime:E", "*:S"):
        fail("the app crashed somewhere")
    ok("no crashes")
    print("RESULT ALL PASSED")


photos() if sys.argv[1] == "photos" else run()
