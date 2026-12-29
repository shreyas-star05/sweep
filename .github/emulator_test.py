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
    for _ in range(5 if check else 0):  # right after boot the photo storage can still refuse files
        if r.returncode == 0:
            break
        time.sleep(4)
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
    print(sh("logcat", "-d", "-t", "400", "AndroidRuntime:E", "tflite:V", "Sweep:V", "*:S"))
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

    asked = None
    if find("UNDO", 3)[1]:
        tap("^UNDO$")
        asked = confirm()
        time.sleep(4)
    if visible() != n:  # the bar goes away by itself, sometimes between finding it and tapping it
        print("undo bar gone, using the one on the home screen")
        sh("shell", "input", "keyevent", "BACK")
        time.sleep(1)
        tap("Undo, bring them all back")
        asked = confirm()
        time.sleep(4)
    print("Android asked:", asked)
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


def people():
    """Public test faces: eight photos of one person on eight days, two spoiled copies of the first, and twelve of other people."""
    from PIL import ImageFilter
    os.makedirs("pics/me", exist_ok=True)
    base = "https://raw.githubusercontent.com/serengil/deepface/master/tests/unit/dataset/"
    me = ["img1", "img2", "img4", "img5", "img6", "img7", "img10", "img11"]
    others = ["img3", "img13", "img16", "img18", "img20", "img22", "img24", "img26", "img28", "img30", "img53", "img54"]
    y = dt.datetime.now().replace(hour=11, minute=0, second=0, microsecond=0) - dt.timedelta(days=60)
    for i, n in enumerate(me + others):
        im = Image.open(io.BytesIO(urllib.request.urlopen(base + n + ".jpg").read())).convert("RGB")
        im.thumbnail((1600, 1600))
        t = y - dt.timedelta(days=3 * i)
        name = f"me{i}" if n in me else f"other{i}"
        for kind in ([""] if i else ["", "_blur", "_dark"]):
            z = im.filter(ImageFilter.GaussianBlur(im.width / 60)) if kind == "_blur" else im.point(lambda v: v // 9) if kind == "_dark" else im
            u = t + dt.timedelta(minutes=5 if kind else 0)
            ex = Image.Exif(); ex.get_ifd(0x8769)[0x9003] = u.strftime("%Y:%m:%d %H:%M:%S")
            z.save(f"pics/me/{name}{kind}.jpg", quality=92, exif=ex)
            os.utime(f"pics/me/{name}{kind}.jpg", (u.timestamp(), u.timestamp()))


def best():
    """Best of me: show it four photos, and it finds the other four, nobody else, and leaves out the spoiled ones."""
    sh("shell", "am", "force-stop", PKG)
    sh("push", "pics/me/.", "/sdcard/DCIM/Camera/", check=True)
    sh("shell", "content call --uri content://media --method scan_volume --arg external_primary")
    time.sleep(6)
    sh("logcat", "-c")
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    find("Best of me", 60)
    time.sleep(12)  # the home page moves while it is still looking through new photos
    tap("Best of me")
    if not find("Pick 3 more", 20)[1]:
        shot("best-choose")
        fail("the page to show your photos did not open")
    time.sleep(2)
    if find("^With faces$", 3)[1]:
        tap("^With faces$")
    time.sleep(3)
    shot("best-choose")
    w, h = [int(v) for v in re.search(r"(\d+)x(\d+)", sh("shell", "wm", "size")).groups()]

    def choose(name):
        for _ in range(14):
            for t, b in nodes():
                if t == name and b[3] - b[1] > 100 and b[3] < h * 0.86:
                    sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
                    time.sleep(3)
                    return
            sh("shell", "input", "swipe", str(w // 2), str(int(h * .7)), str(w // 2), str(int(h * .45)), "500")
            time.sleep(1)
        shot("missing")
        fail("could not find the photo " + name)

    for i in range(4):
        choose(f"me{i}.jpg")
    shot("best-chosen")
    choose("other8.jpg")   # somebody else: refused
    if not find("4 photos of me", 5)[1]:
        shot("best-wrong")
        fail("a photo of someone else was accepted, or one of mine was not")
    ok("takes four photos of me and refuses someone else's")
    tap("Find my best")
    end = time.time() + 240
    while time.time() < end and find("Looking for you", 1)[1]:
        time.sleep(2)
    time.sleep(3)
    shot("best-picks")
    seen = [t for t, _ in nodes() if t]
    print(seen)
    line = next((t for t in seen if "photos of you" in t), "")
    if not re.search(r"^(8|9|10) photos of you", line):
        fail("wanted the 8 good photos (and maybe the spoiled two), got: " + line)
    if not any(re.search(r"[12] left out", t) for t in seen):
        fail("the blurred and dark copies should be left out")
    names = set()
    for _ in range(6):
        names |= {t for t, _ in nodes() if re.search(r"^(me|other)\d.*jpg$", t)}
        sh("shell", "input", "swipe", str(w // 2), str(int(h * .75)), str(w // 2), str(int(h * .4)), "500")
        time.sleep(1)
    print("picked:", sorted(names))
    if any(n.startswith("other") for n in names) or len([n for n in names if n.startswith("me")]) < 7 or any("_" in n for n in names):
        fail("the picks are wrong: " + str(sorted(names)))
    ok("finds me and nobody else: " + line)
    for _ in range(6):
        sh("shell", "input", "swipe", str(w // 2), str(int(h * .4)), str(w // 2), str(int(h * .8)), "300")
    time.sleep(1)
    tap(r"^me\d+\.jpg$")
    time.sleep(3)
    shot("best-big")
    tap("Love it")
    if not find("Loved", 5)[1]:
        fail("the heart did not stick")
    tap("Not this one")
    time.sleep(1)
    tap("^Close$")
    time.sleep(1)
    shot("best-after")
    sh("shell", "am", "force-stop", PKG)
    sh("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    find("Best of me", 60)
    time.sleep(5)
    tap("Best of me")
    if not find("photos of you", 30)[1] or find("Looking for you", 2)[1]:
        shot("best-again")
        fail("it forgot what it knew after closing")
    ok("remembers everything after closing the app")
    if "FATAL EXCEPTION" in sh("logcat", "-d", "AndroidRuntime:E", "*:S"):
        fail("the app crashed somewhere")
    ok("no crashes in Best of me")
    print("RESULT ALL PASSED")


if sys.argv[1] == "photos":
    photos()
    people()
else:
    run()
    best()
