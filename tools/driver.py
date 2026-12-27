"""Saved calls on an emulator: a fake Hermes on the host, the debug app as a normal process, driven from outside."""
import json, os, re, subprocess, sys, threading, time, urllib.parse
from xml.etree import ElementTree
from aiohttp import web
import asyncio
import uiautomator2 as u2

PKG = "app.conduit.android.debug"
OUT = "outwake"
os.makedirs(OUT, exist_ok=True)
T0 = time.time()
STATE = {"frames": 0, "setups": [], "saves": [], "rpc": [], "sockets": 0}
CHAT = "20261223_120000_abc123"
ROW = "20261223_130000_def456"
saved_row = []      # turns of the call that became its own chat
kept = {}           # chat id -> [calls]
grok_socket = {}
loop = asyncio.new_event_loop()


def log(*a):
    print("[%6.1f]" % (time.time() - T0), *a, flush=True)


def ok(**k):
    return web.json_response(dict(ok=True, **k))


async def rpc(request):
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    await ws.send_json({"jsonrpc": "2.0", "method": "event", "params": {"type": "gateway.ready"}})
    async for m in ws:
        if m.type != web.WSMsgType.TEXT:
            continue
        f = json.loads(m.data)
        if "id" not in f or "method" not in f:
            continue
        STATE["rpc"].append(f["method"])
        p, r = f.get("params") or {}, {}
        if f["method"] == "session.resume":
            sid = p.get("session_id")
            if sid == ROW:
                msgs = [{"role": t["role"], "text": t["text"], "timestamp": t["at"], "row_id": i + 1} for i, t in enumerate(saved_row)]
            else:
                msgs = [{"role": "user", "text": "Which soup can I make?", "timestamp": T0 - 600, "row_id": 1},
                        {"role": "assistant", "text": "Tomato soup needs four things.", "timestamp": T0 - 590, "row_id": 2}]
            r = {"session_id": "live-" + sid[-6:], "resumed": sid, "running": False, "messages": msgs}
        elif f["method"] == "session.create":
            r = {"session_id": "live-new", "stored_session_id": "20261223_140000_aaa111"}
        elif f["method"] == "llm.oneshot":
            r = {"text": "Dinner plans"}
        await ws.send_json({"jsonrpc": "2.0", "id": f["id"], "result": r})
    return ws


async def sessions(request):
    rows = [{"id": CHAT, "title": "Soup for tonight", "source": "local", "last_active": time.time() - 60, "message_count": 2, "profile": "default", "preview": "Tomato soup"}]
    return web.json_response({"sessions": rows, "total": 1, "errors": []})


async def login(request):
    r = web.json_response({"ok": True})
    r.set_cookie("session", "1", path="/")
    return r


async def other(request):
    return web.json_response({})


def app():
    a = web.Application()
    V = "/api/plugins/conduit_push"
    a.router.add_get("/api/status", lambda r: _j({"auth_required": True, "version": "0.23.0"}))
    a.router.add_get("/api/auth/providers", lambda r: _j({"providers": [{"name": "basic", "supports_password": True}]}))
    a.router.add_post("/auth/password-login", login)
    a.router.add_route("*", "/api/auth/ws-ticket", lambda r: _j({"ticket": "T"}))
    a.router.add_get("/api/ws", rpc)
    a.router.add_get("/api/profiles/sessions", sessions)
    a.router.add_route("*", "/{tail:.*}", other)
    return a


async def _j(v):
    return web.json_response(v)


def serve():
    asyncio.set_event_loop(loop)
    runner = web.AppRunner(app())
    loop.run_until_complete(runner.setup())
    loop.run_until_complete(web.TCPSite(runner, "0.0.0.0", 8899).start())
    loop.run_forever()


def sh(cmd, check=False):
    r = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=120)
    if check and r.returncode:
        raise SystemExit(cmd + "\n" + r.stdout + r.stderr)
    return (r.stdout + r.stderr).strip()


threading.Thread(target=serve, daemon=True).start()
API = int(sh("getprop ro.build.version.sdk"))
subprocess.run(["adb", "root"]); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
subprocess.run(["adb", "uninstall", PKG], capture_output=True)
subprocess.run(["adb", "install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk"], check=True)
prefs = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"wake.default\">Hey Hermes</string><boolean name=\"wakeWhileLocked\" value=\"true\" /><boolean name=\"wakeOnlyCharging\" value=\"false\" /></map>"
subprocess.run(["adb", "shell", f"run-as {PKG} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/conduit_voice.xml'"], input=prefs, text=True, check=True)
d = u2.connect()
d.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})
n = [0]


def shot(name):
    n[0] += 1
    time.sleep(1.2)
    subprocess.run(f"adb exec-out screencap -p > {OUT}/{n[0]:02d}-{name}.png", shell=True)


def find(text, secs=30, desc=False, contains=True):
    key = ("descriptionContains" if desc else "textContains") if contains else ("description" if desc else "text")
    end = time.time() + secs
    while time.time() < end:
        try:
            o = d(**{key: text})
            if o.exists:
                return o
        except Exception: pass
        for w in ("Wait", "Close app"):
            if d(text="Wait").exists:
                d(text="Wait").click()
        time.sleep(0.5)
    shot("missing-" + re.sub(r"\W+", "_", text)[:20])
    open(f"{OUT}/missing.xml", "w").write(d.dump_hierarchy())
    raise AssertionError("not on screen: " + text)


def has(text, desc=False):
    for _ in range(3):
        # bool() here: uiautomator2's answer asks the device again each time it is read.
        try: return bool(d(**{("descriptionContains" if desc else "textContains"): text}).exists)
        except Exception: time.sleep(0.5)
    return False


def appears(text, secs=8):
    end = time.time() + secs
    while not has(text, desc=True):
        if time.time() > end: return False
        time.sleep(0.5)
    return True


def mic():
    return [l.strip() for l in sh("dumpsys audio").splitlines() if PKG in l and "silenced" in l][-3:]


def service():
    s = sh(f"dumpsys activity services {PKG}")
    i = s.find("LockedWakeService")
    return [l.strip() for l in s[i:i + 4000].splitlines() if "isForeground" in l or "types=" in l][:2] if i >= 0 else []


def waits(done, secs=20):
    end = time.time() + secs
    while time.time() < end:
        if done(): return True
        time.sleep(0.5)
    return False


def awake(): return "Awake" in sh("dumpsys power | grep -m1 mWakefulness=")
def locked(): return "showing=true" in sh("dumpsys window | grep -i 'showing='")
def heard(): return sh("logcat -d -s ConduitVoice:I | grep -c 'wake phrase heard'").splitlines()[-1]


def microphone():
    """Feeds the emulator's microphone: quiet room noise, and whatever play() puts in the queue."""
    import grpc, random
    import emulator_controller_pb2 as pb, emulator_controller_pb2_grpc as rpcs
    noise = [bytes(b for _ in range(320) for b in int(random.gauss(0, 12)).to_bytes(2, "little", signed=True)) for _ in range(50)]
    form = pb.AudioFormat(samplingRate=16000, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16, mode=int(os.environ.get("MODE", "0")))

    def packets():
        t = time.time(); i = 0
        while True:
            t += 0.02; i += 1
            if t > time.time(): time.sleep(t - time.time())
            data = noise[i % 50]
            if SOUND:
                piece = bytes(SOUND[0][:640]); del SOUND[0][:640]
                if len(piece) == 640: data = piece
                if not SOUND[0]: SOUND.pop(0)
            yield pb.AudioPacket(format=form, timestamp=int(t * 1e6), audio=data)
    while True:
        try: rpcs.EmulatorControllerStub(grpc.insecure_channel("localhost:8554")).injectAudio(packets())
        except Exception as e: log("microphone:", str(e)[:300]); time.sleep(3)


SOUND = []
threading.Thread(target=microphone, daemon=True).start()


def play(name):
    SOUND.append(bytearray(open(f"tools/wavs/{name}", "rb").read()[44:]))
    while SOUND: time.sleep(0.1)


def lock(): sh("input keyevent 223"); time.sleep(4)


def unlock():
    sh("input keyevent 224"); time.sleep(1); sh("wm dismiss-keyguard"); time.sleep(2); sh("input text 1111"); sh("input keyevent 66"); time.sleep(4)


results = []


def check(name, good, detail=""):
    good = bool(good)
    results.append((name, good))
    log("PASS" if good else "FAIL", name, detail)


def evaluate():
    """The real detector over recorded phrases and speech, on this emulator's processor."""
    sh(f"run-as {PKG} mkdir -p files/wavs")
    for kind in ("said", "unsaid"):
        sh(f"run-as {PKG} sh -c 'rm -f files/wavs/*'"); sh("rm -rf /data/local/tmp/w"); subprocess.run(["adb", "push", "-q", f"tools/eval/{kind}", "/data/local/tmp/w"], check=True, capture_output=True)
        sh("chmod -R 777 /data/local/tmp/w"); sh(f"run-as {PKG} sh -c 'cp /data/local/tmp/w/* files/wavs/'")
        sh("logcat -c")
        sh(f"am broadcast -n {PKG}/app.conduit.android.WakeEval --es phrases Hey+Hermes_Hey+Conduit_Okay+computer_Good+morning+Hermes")
        waits(lambda: "DONE" in sh("logcat -d -s WakeEval | tail -1"), 900)
        lines = [l.split("WakeEval: ")[-1] for l in sh("logcat -d -s WakeEval").splitlines() if "WakeEval: " in l]
        hits = {}
        for l in lines[:-1]:
            k, n = l.rsplit(" ", 1); k = k.split("__")[0]; hits.setdefault(k, []).append(int(n))
        log("EVAL", kind, {k: (sum(1 for x in v if x), len(v)) for k, v in hits.items()}, lines[-1:])


def main():
    log("API", API)
    link = "conduit://connect?url=" + urllib.parse.quote("http://10.0.2.2:8899", safe="") + "&username=eric&password=right"
    sh(f"am start -a android.intent.action.VIEW -d '{link}' {PKG}", check=True)
    find("Sign in", contains=False, secs=60)
    end = time.time() + 90
    while time.time() < end and not has("Soup for tonight"):
        for t in ("Sign in", "Connect", "Sign in anyway", "Connect anyway", "Not now", "Not Now", "Skip", "Later", "Chats", "Wait"):
            try:
                if d(text=t).exists: d(text=t).click(); time.sleep(2)
            except Exception: pass
        time.sleep(1)
    find("Soup for tonight")
    sh(f"am broadcast -n {PKG}/app.conduit.android.WakeEval --es record mic.pcm"); time.sleep(1.5)
    for i in range(3): play(f"phrase{i}.wav")
    time.sleep(6)
    subprocess.run(f"adb exec-out run-as {PKG} cat files/mic.pcm > {OUT}/mic.pcm; cp tools/wavs/*.wav {OUT}/", shell=True)
    if os.environ.get("EVAL") == "1": evaluate()

    # Before Conduit is the assistant.
    sh("locksettings set-pin 1111"); lock(); check("does nothing without the assistant role", not service(), service()); unlock()
    log("role", sh(f"cmd role add-role-holder --user 0 android.app.role.ASSISTANT {PKG}"), sh("settings get secure voice_interaction_service"))
    time.sleep(5); check("does nothing while unlocked", not service())
    lock(); check("listens once locked", waits(service), (service(), mic())); unlock(); check("stops when unlocked", waits(lambda: not service()))

    # Android starts it by itself after a restart.
    subprocess.run(["adb", "reboot"]); time.sleep(20); subprocess.run(["adb", "wait-for-device"])
    waits(lambda: sh("getprop sys.boot_completed") == "1", 240); time.sleep(30)
    subprocess.run(["adb", "root"]); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
    check("nothing before the first unlock", not service())
    unlock(); time.sleep(25); lock()
    check("listens after a restart, never opened", waits(service, 60), service())
    sh(f"am make-uid-idle {PKG}"); sh("dumpsys deviceidle force-idle"); time.sleep(60)
    m = mic(); check("still, after a minute in deep Doze, and Android doesn't silence it", service() and m and not any("silenced:true" in l for l in m), (service(), m))

    dump = sh("dumpsys notification --noredact"); open(f"{OUT}/notifications.txt", "w").write(dump)
    check("its notification", "Listening for your wake phrase" in dump)

    before = len(STATE["rpc"])
    play("other.wav"); time.sleep(4); check("other speech changes nothing", heard() == "0" and not awake(), (heard(), awake()))
    for attempt in range(4):
        play(f"phrase{attempt}.wav")
        if waits(lambda: heard() != "0", 6): break
    check("hears the phrase through the microphone", heard() != "0", ("attempt", attempt))
    check("turns the screen on", waits(awake, 8)); time.sleep(3); shot("asks-to-unlock")
    tree = ""
    try: tree = d.dump_hierarchy()
    except Exception as e: log(e)
    open(f"{OUT}/locked.xml", "w").write(tree)
    check("the phone is still locked", locked(), sh("dumpsys window | grep -i -m3 'showing='"))
    check("nothing of the chats is on screen", "Soup" not in tree and "Tomato" not in tree)
    check("no chat was opened", not {"session.create", "session.resume", "prompt.submit"} & set(STATE["rpc"][before:]), STATE["rpc"][before:])
    check("the microphone is off meanwhile", not service())
    sh("input text 1111"); sh("input keyevent 66"); time.sleep(6); shot("after-unlocking")
    check("the assistant is there once unlocked", waits(lambda: "AssistantActivity" in sh("dumpsys activity activities | grep -m1 -i topResumedActivity"), 10), sh("dumpsys activity activities | grep -m1 -i topResumedActivity"))
    time.sleep(3); shot("assistant"); d.press("back"); time.sleep(2)

    # Ignored: it listens again.
    lock(); check("listens again", waits(service, 30))
    sh("logcat -c")
    for attempt in range(4):
        play(f"phrase{attempt}.wav")
        if waits(lambda: heard() != "0", 6): break
    check("hears it again", heard() != "0"); lock()
    check("listens again though nobody unlocked", waits(service, 40), service())

    subprocess.run(["adb", "emu", "gsm", "call", "5551234"]); check("gives way to a ringing phone", waits(lambda: not service(), 15), service())
    subprocess.run(["adb", "emu", "gsm", "cancel", "5551234"]); time.sleep(3); lock(); check("and comes back", waits(service, 40))

    sh("input keyevent 224"); time.sleep(2); shot("lock-screen")
    s = d(textMatches="(?i)stop")
    if not s.exists:
        for x in range(d(resourceId="android:id/expand_button").count):
            try: d(resourceId="android:id/expand_button")[x].click(); time.sleep(1)
            except Exception: pass
    shot("notification")
    if d(textMatches="(?i)stop").exists: d(textMatches="(?i)stop").click()
    check("Stop ends it", waits(lambda: not service(), 10), service())
    lock(); time.sleep(8); check("and it stays off", not service())
    unlock(); sh(f"am start -a android.intent.action.VIEW -d conduit://new {PKG}")


try:
    main()
except BaseException as e:
    log("STOPPED", repr(e)); results.append(("ran to the end", False)); shot("stopped")
finally:
    open(f"{OUT}/logcat.txt", "w").write(subprocess.run(["adb", "logcat", "-d"], capture_output=True, text=True, errors="replace").stdout)
    bad = [r for r, good in results if not good]
    log("RESULT", len(results) - len(bad), "passed,", len(bad), "failed", bad)
    os._exit(1 if bad else 0)
