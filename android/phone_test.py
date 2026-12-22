#!/usr/bin/env python3
"""Installs the trial app on a running emulator, sends it SMS the way a phone network would, and checks what shows up.

    ./gradlew :app:assembleTrial :app:assembleTrialAndroidTest && python3 phone_test.py

Screenshots go to build/phone-test. Emulator only: real phones cannot be sent a pretend SMS.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

APP = "io.github.sinayanaik.expenses.trial"
MAIN = f"{APP}/io.github.sinayanaik.expenses.MainActivity"
HERE = Path(__file__).parent
SHOTS = HERE / "build" / "phone-test"
BANK = "57575"                                   # the emulator only takes digits as a sender, and banks do use short codes


def adb(*args, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=180)
    if r.returncode:
        sys.exit(f"adb {' '.join(args)} failed:\n{r.stdout.decode()}{r.stderr.decode()}")
    return r.stdout if binary else r.stdout.decode()


def shell(cmd):
    return adb("shell", cmd)


def screenshot(name):
    (SHOTS / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def fail(what):
    screenshot("failed")
    print("On screen:", *[repr(n.get("text")) for n in dump() if n.get("text")], sep="\n  ")
    print("Notifications:", notifications())
    (SHOTS / "failed-notifications.txt").write_text(shell("dumpsys notification --noredact"))
    (SHOTS / "failed-log.txt").write_text(adb("logcat", "-d"))
    sys.exit(f"FAIL  {what}")


def check_app_is_healthy():
    """Android's own record of crashes and freezes. Its pop-ups are switched off, so nothing else would show them."""
    for line in shell("logcat -d -b events -s am_crash:* am_anr:*").splitlines():
        if APP in line:
            fail(f"the app crashed or froze: {line}")


def wait(what, check, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        got = check()
        if got:
            print(f"ok    {what}", flush=True)
            return got
        check_app_is_healthy()
        time.sleep(0.5)
    fail(what)


def notifications():
    """Titles of the app's notifications."""
    records = re.split(r"\n(?=\s*NotificationRecord\()", shell("dumpsys notification --noredact").split("Notification List:")[-1])
    return [m.group(1) for r in records if f"pkg={APP}" in r for m in [re.search(r"android\.title=String \((.*)\)", r)] if m]


def dump():
    """The elements on the screen."""
    out = adb("exec-out", "uiautomator dump /dev/tty 2>/dev/null")
    if "<hierarchy" not in out:
        return []
    return list(ET.fromstring(out[out.index("<?xml"):out.rindex("</hierarchy>") + len("</hierarchy>")]).iter("node"))


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def screen():
    """[(text, (x, y))] of what is on the screen, once pop-ups about other apps are out of the way.

    The emulator's own home screen sometimes freezes on a busy machine, and Android covers our app with
    "Pixel Launcher isn't responding". That says nothing about our app, so close it and look again.
    """
    nodes = dump()
    close = next((n for n in nodes if n.get("resource-id") == "android:id/aerr_close"), None)
    if close is not None:
        title = next((n.get("text") for n in nodes if n.get("resource-id") == "android:id/alertTitle"), "")
        if title.startswith("Expenses"):
            fail(title)
        print(f"note  closing a pop-up about another app: {title}", flush=True)
        x, y = center(close)
        shell(f"input tap {x} {y}")
        time.sleep(1)
        nodes = dump()
    return [(n.get("text"), center(n)) for n in nodes]


def find(text):
    return next((at for t, at in screen() if text in t), None)


def sms(text, sender=BANK):
    adb("emu", "sms", "send", sender, text)


def in_front(what):
    return any(what in line for line in shell("dumpsys activity activities").splitlines() if "topResumedActivity" in line)


def until(check, act, tries=5):
    """Repeats act until check holds: a key press and an app start sent close together can overtake each other."""
    for _ in range(tries):
        act()
        for _ in range(8):
            if check():
                time.sleep(1)                        # let the change settle, then make sure it lasted
                if check():
                    return
            time.sleep(0.5)
    sys.exit("FAIL  the emulator does not switch screens")


def open_app():
    until(lambda: in_front(APP), lambda: shell(f"am start -W -n {MAIN}"))


def go_home():
    until(lambda: not in_front(APP), lambda: shell("input keyevent KEYCODE_HOME"))


SHOTS.mkdir(parents=True, exist_ok=True)
adb("wait-for-device")
shell("settings put global hide_error_dialogs 1")
shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; input keyevent KEYCODE_HOME")
wait("the emulator's home screen is ready", lambda: find("Chrome"), seconds=120)
adb("install", "-r", str(HERE / "app/build/outputs/apk/trial/app-trial.apk"))
adb("install", "-r", str(HERE / "app/build/outputs/apk/androidTest/trial/app-trial-androidTest.apk"))

result = shell(f"am instrument -w {APP}.test/androidx.test.runner.AndroidJUnitRunner")
if not re.search(r"^OK \(\d+ test", result, re.M):
    sys.exit(f"FAIL  the parser on Android matches the web app\n{result}")
print("ok    the parser on Android matches the web app", flush=True)

# TEMPORARY: freeze the home screen. Attempt 1 with Android's pop-ups on, attempt 2 with them off.
popups = not (HERE / "build" / "phone-test-first-attempt").exists()
shell(f"settings put global hide_error_dialogs {0 if popups else 1}")
adb("root")
time.sleep(3)
adb("wait-for-device")
shell("kill -STOP $(pidof com.google.android.apps.nexuslauncher)")
for _ in range(6):
    shell("input tap 500 1200")
    time.sleep(2)
time.sleep(5)
print("TEMP  home screen frozen, pop-ups", "on" if popups else "off", [n.get("text") for n in dump() if n.get("text")][:4], flush=True)
print("TEMP ", shell("logcat -d -b events -s am_anr:*")[-300:], flush=True)
screenshot("0-frozen")
open_app()
wait("asks for permission on first start", lambda: find("Cannot see SMS yet"))
screenshot("1-first-start")

for p in ("RECEIVE_SMS", "READ_SMS", "POST_NOTIFICATIONS"):
    shell(f"pm grant {APP} android.permission.{p}")
go_home()
open_app()
wait("sees that permission was given", lambda: find("Can see new SMS"))
wait("no SMS seen yet", lambda: find("No SMS seen yet"))
screenshot("2-ready")

go_home()
sms("Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26. Trxn. not done by you? Report at https://sbicard.com/Dispute")
wait("a card payment shows a notification", lambda: "₹1,002.00 at ZEPTO" in notifications())

sms("123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234. Do not share it with anyone.")
open_app()
wait("an OTP is seen and ignored", lambda: find("Ignored: An OTP, reminder or statement"))
sms("Get Rs.500 cashback on spends above Rs.5,000 with your HDFC Bank Credit Card ending 1234.")
wait("an offer is seen and ignored, and the open screen says so", lambda: find("Ignored: Looks like an offer"))
assert notifications() == ["₹1,002.00 at ZEPTO"], notifications()
screenshot("4-ignored")

go_home()
shell(f"am kill {APP}")
wait("the app is closed", lambda: not subprocess.run(["adb", "shell", "pidof", APP], capture_output=True).stdout.strip())
sms("Your A/c XX7788 is credited with Rs.5,000.00 on 22-10-26 by UPI from RAHUL KUMAR. UPI Ref 123456789012. "
    "If this was not you, call 18001234567 immediately or visit your nearest branch with a photo ID. -Axis Bank")
wait("a long SMS is noticed while the app is closed", lambda: "₹5,000.00 from RAHUL KUMAR" in notifications())

shell("cmd statusbar expand-notifications")
at = wait("the notification is in the shade", lambda: find("₹1,002.00 at ZEPTO"))
time.sleep(1)
screenshot("5-shade")
at = find("₹1,002.00 at ZEPTO") or at
shell(f"input tap {at[0]} {at[1]}")
wait("tapping it opens the card", lambda: find("SBI Credit Card ••1046") and find("Groceries") and find("26 Oct 2026"))
time.sleep(1)
screenshot("6-card")
wait("the tapped notification is gone", lambda: notifications() == ["₹5,000.00 from RAHUL KUMAR"])

go_home()
open_app()
at = wait("the sample button is there", lambda: find("Show a sample"))
shell(f"input tap {at[0]} {at[1]}")
wait("the sample shows a notification", lambda: "₹1,002.00 at ZEPTO" in notifications())
time.sleep(1)
screenshot("7-banner")
check_app_is_healthy()
wait("TEMPORARY deliberate failure", lambda: find("a text that is not there"), seconds=5)
print("All phone tests passed")
