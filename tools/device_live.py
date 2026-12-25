"""Saved calls on an emulator: a fake Hermes on the host, the debug app as a normal process, driven from outside."""
import json, os, re, subprocess, sys, threading, time, urllib.parse
from xml.etree import ElementTree
from aiohttp import web
import asyncio
import uiautomator2 as u2

PKG = "app.conduit.android.debug"
OUT = "outlive"
os.makedirs(OUT, exist_ok=True)
T0 = time.time()
DOWN = [False]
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


async def grok(request):
    ws = web.WebSocketResponse(max_msg_size=0)
    await ws.prepare(request)
    STATE["sockets"] += 1
    grok_socket["ws"] = ws
    async for m in ws:
        if m.type != web.WSMsgType.TEXT:
            continue
        f = json.loads(m.data)
        if f.get("type") == "session.update":
            STATE["setups"].append(f["session"]["instructions"])
            await ws.send_json({"type": "session.updated"})
        elif f.get("type") == "input_audio_buffer.append":
            STATE["frames"] += 1
    log("grok socket closed")
    return ws


def speak(user, reply):
    async def go():
        ws = grok_socket["ws"]
        await ws.send_json({"type": "conversation.item.input_audio_transcription.completed", "transcript": user})
        await ws.send_json({"type": "response.created"})
        await ws.send_json({"type": "response.output_audio_transcript.delta", "delta": reply})
        await ws.send_json({"type": "response.output_audio_transcript.done", "transcript": reply})
        await ws.send_json({"type": "response.done"})
    asyncio.run_coroutine_threadsafe(go(), loop).result(10)


async def save(request):
    b = await request.json()
    if DOWN[0]:
        STATE["refused"] = STATE.get("refused", 0) + 1
        return web.json_response({"detail": "down"}, status=500)
    STATE["saves"].append(b)
    log("SAVED", json.dumps(b)[:700])
    if b.get("chat_id"):
        kept.setdefault(b["chat_id"], []).append(b)
        return ok(session_id=None, chat_id=b["chat_id"], written=len(b["turns"]))
    saved_row.extend(b["turns"])
    return ok(session_id=ROW, written=len(b["turns"]))


async def tags(request):
    calls = [{"call_id": c["call_id"], "chat_id": k, "started_at": c["turns"][0]["at"], "ended_at": c["turns"][-1]["at"]} for k, v in kept.items() for c in v]
    return ok(tags={ROW: {"kind": "call", "engine": "grok-live"}} if saved_row else {}, chat_calls=calls, chat_chains={})


async def chat_calls(request):
    return ok(chat_id=request.query["chat_id"], calls=[c for c in kept.get(request.query["chat_id"], []) if c["call_id"] == request.query["call_id"]])


async def sessions(request):
    STATE["lists"] = STATE.get("lists", 0) + 1
    now = time.time()
    rows = []
    if request.query.get("archived") == "only":
        if saved_row:
            rows = [{"id": ROW, "title": "Dinner plans", "source": "desktop", "end_reason": "conduit_voice", "archived": True, "auto_archived": 1, "last_active": now, "message_count": len(saved_row), "profile": "default"}]
    elif request.query.get("source") != "cron":
        rows = [{"id": CHAT, "title": "Soup for tonight", "source": "local", "last_active": now - 60, "message_count": 2, "profile": "default", "preview": "Tomato soup"}]
    return web.json_response({"sessions": rows, "total": len(rows), "errors": []})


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
    a.router.add_get(V + "/grok-live/status", lambda r: _j({"ok": True, "available": True, "model": "grok-voice-latest"}))
    a.router.add_get(V + "/grok-live/socket", grok)
    a.router.add_post(V + "/voice/sessions", save)
    a.router.add_get(V + "/voice/tags", tags)
    a.router.add_get(V + "/voice/chat-calls", chat_calls)
    a.router.add_get(V + "/voice/summary", lambda r: _j({"ok": True, "available": False}))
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


def voice_prefs(save_calls=True):
    prefs = ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"voiceMode\">grok</string>"
             "<boolean name=\"liveConsent.grok\" value=\"true\" /><boolean name=\"saveVoiceCalls\" value=\"%s\" /></map>" % str(save_calls).lower())
    subprocess.run(["adb", "shell", f"run-as {PKG} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/conduit_voice.xml'"], input=prefs, text=True, check=True)


voice_prefs()
if API >= 33: sh(f"pm revoke {PKG} android.permission.POST_NOTIFICATIONS")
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
    """AudioService's own line on this app's recording, and whether Android gives it silence."""
    dump = sh("dumpsys audio")
    lines = [l.strip() for l in dump.splitlines() if PKG in l and ("silenced" in l or "source client" in l or "source:" in l)]
    return lines[-3:]


def service():
    s = sh(f"dumpsys activity services {PKG}")
    i = s.find("LiveCallService")
    keep = [l.strip() for l in s[i:i + 4000].splitlines() if i >= 0 and ("isForeground" in l or "foregroundServiceType" in l or "types=" in l)]
    return keep[:2]


def connected(count, secs=30):
    end = time.time() + secs
    while (STATE["sockets"] < count or len(STATE["setups"]) < count) and time.time() < end: time.sleep(0.5)
    time.sleep(2)


def start_voice():
    for _ in range(4):
        find("Voice", desc=True, contains=False, secs=10).click()
        if appears("Minimize call"): return
    raise AssertionError("voice didn't open")


def relaunch():
    """A stopped app opens on Bots."""
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    find("Chats", contains=False, secs=60).click(); time.sleep(2)
    find("Dinner plans", secs=30)


def frames(secs):
    a = STATE["frames"]; time.sleep(secs); return STATE["frames"] - a


results = []


def check(name, good, detail=""):
    good = bool(good)
    results.append((name, good))
    log("PASS" if good else "FAIL", name, detail)


def wait_save(count, secs=30):
    end = time.time() + secs
    while len(STATE["saves"]) < count and time.time() < end:
        time.sleep(0.5)
    return len(STATE["saves"]) >= count


def main():
    log("API", API)
    link = "conduit://connect?url=" + urllib.parse.quote("http://10.0.2.2:8899", safe="") + "&username=eric&password=right"
    sh(f"am start -a android.intent.action.VIEW -d '{link}' {PKG}", check=True)
    find("Connect", contains=False, secs=60); shot("sign-in")
    end = time.time() + 90
    while time.time() < end and not has("Soup for tonight"):
        for t in ("Connect", "Connect anyway", "Not now", "Not Now", "Skip", "Later", "Chats", "Wait"):
            try:
                if d(text=t).exists: d(text=t).click(); time.sleep(2)
            except Exception: pass
        time.sleep(1)
    find("Soup for tonight"); shot("chats")
    d(textContains="Soup for tonight").click()
    find("Tomato soup needs"); shot("chat")

    # A call in a chat.
    if API >= 33:
        find("Voice", desc=True, contains=False, secs=10).click()
        find("send you notifications", secs=15); shot("asks-for-notifications")
        check("the call waits for the answer", STATE["sockets"] == 0, STATE["sockets"])
        find("Allow", contains=False).click()
        check("and starts after it", appears("Minimize call", 15))
        check("notifications are allowed", "granted=true" in sh(f"dumpsys package {PKG} | grep 'POST_NOTIFICATIONS: granted'"))
    else:
        start_voice()
    time.sleep(3); shot("sheet")
    end = time.time() + 30
    while STATE["frames"] < 5 and time.time() < end: time.sleep(0.5)
    check("audio reaches the host", STATE["frames"] >= 5, STATE["frames"])
    check("microphone service runs", service(), service())
    speak("What do I still need?", "Tomatoes and an onion.")
    time.sleep(2); shot("sheet-speaking")

    d.press("back"); time.sleep(1.5); shot("bar-in-chat")
    check("Back leaves the bar in the chat", appears("End call") and has("Grok Live"))
    check("the call goes on", frames(3) > 10)
    tree = d.dump_hierarchy()
    open(f"{OUT}/bar-in-chat.xml", "w").write(tree)
    root = ElementTree.fromstring(tree)
    # The label can be a child of its button: the state is the button's.
    button = [p for p in root.iter() if p.get("clickable") == "true" and any(n.get("content-desc") == "Dictate" for n in p.iter())]
    check("dictation is off during the call", len(button) == 1 and button[0].get("enabled") == "false", [b.attrib for b in button])
    check("the composer's Voice button goes back to the call", appears("Return to call"))
    d.press("back"); time.sleep(2); shot("bar-over-tabs")
    check("the bar is over the tabs", appears("End call") and has("Soup for tonight"))
    d(textContains="Grok Live").click(); time.sleep(3); shot("returned")
    check("tapping the bar brings the sheet back", appears("Minimize call"))
    check("one socket for the whole call", STATE["sockets"] == 1, STATE["sockets"])

    # Turned on its side with the bar up.
    d.press("back"); time.sleep(1.5)
    sh("settings put system accelerometer_rotation 0"); sh("settings put system user_rotation 1"); time.sleep(4); shot("rotated")
    check("the call survives a rotation", STATE["sockets"] == 1 and frames(3) > 10 and appears("End call"), STATE["sockets"])
    sh("settings put system user_rotation 0"); time.sleep(3)
    d(textContains="Grok Live").click(); time.sleep(3)
    check("and its sheet still opens", appears("Minimize call"))

    # Another app, then a locked phone.
    d.press("home"); time.sleep(3)
    sh(f"am make-uid-idle {PKG}"); time.sleep(3)
    got = frames(5)
    check("goes on with another app open", got > 20, (got, mic()))
    sh("locksettings set-pin 1111")
    sh("input keyevent 223"); time.sleep(5)
    sh(f"am make-uid-idle {PKG}")
    got = frames(20)
    m = mic()
    check("goes on with the phone locked", got > 100, got)
    log("wakefulness", sh("dumpsys power | grep -m1 mWakefulness="), "| keyguard", sh("dumpsys window | grep -m1 -i 'isKeyguardShowing\\|mShowingLockscreen\\|showing='"))
    if API >= 29: check("Android doesn't silence it", m and not any("silenced:true" in l for l in m), m)
    sh("dumpsys battery unplug"); sh("dumpsys deviceidle enable"); log("doze:", sh("dumpsys deviceidle force-idle")); time.sleep(5)
    got = frames(20)
    check("goes on in Doze", got > 100 and "IDLE" in sh("dumpsys deviceidle get deep"), (got, sh("dumpsys deviceidle get deep"), mic()))
    speak("Are you still there?", "Yes, I am here.")
    time.sleep(1)
    sh("dumpsys deviceidle unforce"); sh("dumpsys battery reset")
    sh("input keyevent 224"); time.sleep(2); shot("lock-screen")
    dump = sh("dumpsys notification --noredact")
    open(f"{OUT}/notifications.txt", "w").write(dump)
    note = " | ".join(l.strip() for l in dump.splitlines() if re.search(r"android\.(title|text)=|\"(Mute|End call)\"", l))
    log("notification", note[:600])
    check("the notification shows the call and not the chat", "Grok Live" in note and "Soup" not in note)
    sh("wm dismiss-keyguard"); time.sleep(2); sh("input text 1111"); sh("input keyevent 66"); time.sleep(3)
    sh("cmd statusbar expand-notifications"); time.sleep(2); shot("notification")
    o = d(textContains="Voice call")
    if o.exists: o.click()
    time.sleep(4); shot("from-notification")
    check("the notification opens the call", appears("Minimize call") or appears("End call"))
    sh("cmd statusbar collapse")

    # Hang up from the notification.
    sh("cmd statusbar expand-notifications"); time.sleep(2)
    row = d(textContains="Voice call")
    if not d(textMatches="(?i)end call").exists and row.exists:
        b = row.info["bounds"]; d.swipe(d.window_size()[0] / 2, b["top"], d.window_size()[0] / 2, b["top"] + 400, 0.4); time.sleep(1.5)
    if not d(textMatches="(?i)end call").exists:
        for x in range(d(resourceId="android:id/expand_button").count):
            try: d(resourceId="android:id/expand_button")[x].click()
            except Exception: pass
            time.sleep(1)
            if d(textMatches="(?i)end call").exists: break
    shot("notification-actions")
    ended = d(textMatches="(?i)end call")
    if ended.exists: ended.click()
    else: log("no End call in the shade"); sh("cmd statusbar collapse"); time.sleep(1); find("End", desc=True, contains=False).click()
    check("the call is saved", wait_save(1))
    sh("cmd statusbar collapse"); time.sleep(3)
    s = STATE["saves"][0]
    check("saved with its chat", s.get("chat_id") == CHAT and [t["text"] for t in s["turns"]] == ["What do I still need?", "Tomatoes and an onion.", "Are you still there?", "Yes, I am here."], s)
    check("the service is gone", not service(), service())
    shot("card")
    if not has("Open transcript"):
        d.swipe_ext("up"); time.sleep(1)
    find("Open transcript").click(); find("Tomatoes and an onion."); shot("transcript")
    check("the card opens what was said", True)
    find("Done", contains=False).click(); time.sleep(1)

    # A call in an empty chat becomes a chat of its own, which can be resumed.
    d.press("back"); time.sleep(2)
    for label in ("New Chat", "New chat"):
        if d(description=label).exists: d(description=label).click(); break
        if d(text=label).exists: d(text=label).click(); break
    time.sleep(4); shot("new-chat")
    start_voice(); connected(2)
    speak("Plan dinner for six", "Let's start with the soup."); time.sleep(2)
    find("End", desc=True, contains=False, secs=10).click()
    check("a new chat's call is saved on its own", wait_save(2) and "chat_id" not in STATE["saves"][1] and STATE["saves"][1].get("title") == "Dinner plans", STATE["saves"][1:])
    time.sleep(1); d.press("back"); time.sleep(2)
    # Not pulled: the save itself refreshes the list.
    find("Dinner plans"); shot("saved-call-in-list")
    d(textContains="Dinner plans").click()
    find("Resume call"); shot("resume-button")
    d(textContains="Resume call").click(); connected(3); shot("resumed")
    check("the resumed call is told of the earlier one", "User: Plan dinner for six" in STATE["setups"][-1] and "<previous_conversation>" in STATE["setups"][-1])
    speak("And dessert?", "Baked apples."); time.sleep(2)

    # Forgotten in a pocket: it ends by itself.
    sh("input keyevent 223"); start = time.time()
    check("a silent call goes on for four minutes", not wait_save(3, 240))
    check("and ends after five", wait_save(3, 90), round(time.time() - start))
    s = STATE["saves"][2] if len(STATE["saves"]) > 2 else {}
    check("added to the same chat", s.get("session_id") == ROW and [t["text"] for t in s.get("turns", [])] == ["Voice call resumed", "And dessert?", "Baked apples."], s)
    sh("input keyevent 224"); time.sleep(1); sh("wm dismiss-keyguard"); time.sleep(2); sh("input text 1111"); sh("input keyevent 66"); time.sleep(4); shot("after-timeout")

    # A call the host didn't take, then saving is turned off: it must not go out by itself.
    DOWN[0] = True
    d(textContains="Resume call").click(); connected(STATE["sockets"] + 1); speak("Keep this private", "All right."); time.sleep(2)
    find("End", desc=True, contains=False, secs=10).click()
    end = time.time() + 30
    while not STATE.get("refused") and time.time() < end: time.sleep(0.5)
    check("the host turned it down", STATE.get("refused"))
    sh(f"am force-stop {PKG}"); time.sleep(1); voice_prefs(save_calls=False)
    DOWN[0] = False
    saves, titles, lists = len(STATE["saves"]), STATE["rpc"].count("llm.oneshot"), STATE.get("lists", 0)
    relaunch(); time.sleep(20); shot("saving-off")
    check("with saving off it stays on the phone", STATE["lists"] > lists and len(STATE["saves"]) == saves and STATE["rpc"].count("llm.oneshot") == titles, STATE["saves"][saves:])
    sh(f"am force-stop {PKG}"); time.sleep(1); voice_prefs(save_calls=True)
    relaunch()
    check("turned on again it is saved", wait_save(saves + 1, 60) and "Keep this private" in json.dumps(STATE["saves"][-1]), STATE["saves"][saves:])
    d(textContains="Dinner plans").click(); find("Resume call")

    # Notifications refused: the call still runs, in its service.
    if API >= 33:
        sh(f"am force-stop {PKG}"); sh(f"pm revoke {PKG} android.permission.POST_NOTIFICATIONS")
        relaunch(); d(textContains="Dinner plans").click(); find("Resume call").click()
        find("send you notifications", secs=15); d(textMatches="Don.t allow").click()
        check("without notifications the call still starts", appears("Minimize call", 15) and frames(5) > 20)
        check("and has its service", service(), service())
        d.press("home"); time.sleep(3); sh(f"am make-uid-idle {PKG}")
        check("and goes on off screen", frames(5) > 20, mic())
        sh(f"am force-stop {PKG}"); time.sleep(1); relaunch(); d(textContains="Dinner plans").click(); find("Resume call")

    # Control: the same call without its service.
    if API >= 30 and has("Resume call"):
        d(textContains="Resume call").click(); time.sleep(4)
        d.press("home"); time.sleep(2)
        log("stop service:", sh(f"am stopservice -n {PKG}/app.conduit.android.voice.LiveCallService"), service())
        sh(f"am make-uid-idle {PKG}"); time.sleep(75); sh(f"am make-uid-idle {PKG}"); time.sleep(5)
        log("CONTROL without the service:", mic(), "frames in 5 s:", frames(5))


try:
    main()
except BaseException as e:
    log("STOPPED", repr(e)); results.append(("ran to the end", False)); shot("stopped")
finally:
    open(f"{OUT}/logcat.txt", "w").write(subprocess.run(["adb", "logcat", "-d"], capture_output=True, text=True, errors="replace").stdout)
    json.dump(STATE, open(f"{OUT}/state.json", "w"), indent=1)
    bad = [r for r, good in results if not good]
    log("RESULT", len(results) - len(bad), "passed,", len(bad), "failed", bad)
    os._exit(1 if bad else 0)
