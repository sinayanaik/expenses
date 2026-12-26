#!/usr/bin/env python3
"""Installs the trial app on a running emulator, sends it SMS the way a phone network would, and checks what shows up.

    curl -L --create-dirs -o build/published.apk https://github.com/sinayanaik/expenses/releases/latest/download/expenses.apk
    ./gradlew -PbuildNumber=9999 :app:assembleTrial :app:assembleTrialAndroidTest && python3 phone_test.py

Screenshots go to build/phone-test. Emulator only: real phones cannot be sent a pretend SMS.
"""
import csv
import io
import json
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
APK = str(HERE / "app/build/outputs/apk/trial/app-trial.apk")
PUBLISHED = str(HERE / "build/published.apk")        # what people have on their phones now
BANK = "57575"                                   # the emulator only takes digits as a sender, and banks do use short codes


def adb(*args, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=180)
    if r.returncode:
        sys.exit(f"adb {' '.join(args)} failed:\n{r.stdout.decode()}{r.stderr.decode()}")
    return r.stdout if binary else r.stdout.decode()


def shell(cmd):
    return adb("shell", cmd)


def dumpsys(what):
    """Android's report about itself. On a busy machine it sometimes breaks off halfway, so it gets another try."""
    for _ in range(4):
        r = subprocess.run(["adb", "shell", f"dumpsys {what}"], capture_output=True, timeout=180)
        if r.returncode == 0:
            return r.stdout.decode()
        time.sleep(1)
    sys.exit(f"dumpsys {what} failed {r.returncode}:\n{r.stdout.decode()[-2000:]}{r.stderr.decode()}")


def screenshot(name):
    (SHOTS / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


class Failed(Exception):
    pass


def fail(what):
    print(f"FAIL  {what}")
    name = f"failed-{len(failures) + 1}"
    screenshot(name)
    print("On screen:", *[repr(n.get("text")) for n in dump() if n.get("text")], sep="\n  ")
    print("Notifications:", notifications())
    (SHOTS / f"{name}-notifications.txt").write_text(dumpsys("notification --noredact"))
    (SHOTS / f"{name}-log.txt").write_text(adb("logcat", "-d"))
    raise Failed(what)


failures = []


def scenario(f):
    """Runs f at once. A failure is noted and the next scenario still runs, so one run shows everything that is wrong."""
    print(f"----  {f.__doc__}", flush=True)
    try:
        f()
    except Failed as e:
        failures.append(f"{f.__doc__}: {e}")
        # Clear away what is left on the screen. A stopped app gets no SMS until it is opened, so open it again.
        for p in ("com.google.android.permissioncontroller", "com.android.settings", APP):
            shell(f"am force-stop {p}")
        shell(f"cmd statusbar collapse; am start -W -n {MAIN}; input keyevent KEYCODE_HOME")


def app_trouble():
    """Android's own record that the app crashed or froze. Its pop-ups are switched off, so nothing else would show it."""
    return next((line for line in shell("logcat -d -b events -s am_crash:* am_anr:*").splitlines() if APP in line), None)


def check_app_is_healthy():
    if app_trouble():
        fail(f"the app crashed or froze: {app_trouble()}")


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
    """The app's notifications, title: text."""
    records = re.split(r"\n(?=\s*NotificationRecord\()", dumpsys("notification --noredact").split("Notification List:")[-1])
    texts = lambda r: [m.group(1) for k in ("title", "text") for m in [re.search(rf"android\.{k}=String \((.*)\)", r)] if m]
    return [": ".join(texts(r)) for r in records if f"pkg={APP}" in r and texts(r)]


def notified(text):
    return any(text in n for n in notifications())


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
    return [(t, center(n)) for n in nodes for t in (n.get("text"), n.get("content-desc")) if t]


def find(text, exact=False):
    return next((at for t, at in screen() if (t == text if exact else text in t)), None)


def tap(text, exact=True, seconds=30):
    wait(f"{text!r} is there", lambda: find(text, exact), seconds)
    time.sleep(0.7)                                  # whatever is sliding in has stopped by then
    at = find(text, exact) or fail(f"{text!r} went away")
    shell(f"input tap {at[0]} {at[1]}")


def bring(text):
    """Scrolls down to something that may be below the edge of the screen."""
    for _ in range(5):
        at = find(text, exact=True)
        if at and at[1] < 2000:                      # of 2400, and the bar at the bottom starts at about 2130
            break
        shell("input swipe 540 1600 540 900 1000")
        time.sleep(0.7)


def reach(text):
    bring(text)
    tap(text)


def swipe(text, by):
    """Pushes the row with this text aside, by so many pixels: more than 0 is to the right."""
    wait(f"{text!r} is there", lambda: find(text, exact=True))
    time.sleep(0.7)
    x, y = find(text, exact=True) or fail(f"{text!r} went away")
    x = 200 if by > 0 else 880                       # of 1080
    # Not a quick flick: the emulator sends only a few points of one, and when it is busy the last can be far short of the end
    shell(f"input swipe {x} {y} {x + by} {y} 600")


def see(text):
    wait(f"shows {text!r}", lambda: find(text))


def closed():
    """Asks Android to end the app the way it does to free memory. It refuses until the app has fully left the screen."""
    shell(f"am kill {APP}")
    time.sleep(0.5)
    return not subprocess.run(["adb", "shell", "pidof", APP], capture_output=True).stdout.strip()


def shade(title, button):
    """Pulls down the list of notifications and unfolds ours. Android folds all but the first, and the first is the SMS itself."""
    time.sleep(4)                                    # its banner has come by then, so nothing moves under the finger
    shell("cmd statusbar expand-notifications")
    wait(f"{title!r} is in the shade", lambda: find(title))
    for _ in range(3):
        time.sleep(1.5)
        if find(button, exact=True):
            return
        x, y = find(title) or fail(f"{title!r} went away")
        shell(f"input swipe {x} {y} {x} {y + 400} 300")
    fail(f"the notification has no {button!r}")


def banners():
    """Which app's banners dropped down since the log was cleared, in order."""
    log = shell("logcat -d -b events -s sysui_heads_up_status:*")
    return re.findall(r"\[\d+\|([\w.]+)\|.*,1\]", log)


def sms(text, sender=BANK):
    adb("emu", "sms", "send", sender, text)


def in_front(what):
    return any(what in line for line in dumpsys("activity activities").splitlines() if "topResumedActivity" in line)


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
    fail("the emulator does not switch screens")


def open_app():
    until(lambda: in_front(APP), lambda: shell(f"cmd statusbar collapse; am start -W -n {MAIN}"))


def go_home():
    until(lambda: not in_front(APP), lambda: shell("cmd statusbar collapse; input keyevent KEYCODE_HOME"))


SHOTS.mkdir(parents=True, exist_ok=True)
adb("wait-for-device")
shell("settings put global hide_error_dialogs 1")
shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; input keyevent KEYCODE_HOME")
wait("the emulator's home screen is ready", lambda: find("Chrome"), seconds=120)


def allow():
    for p in ("RECEIVE_SMS", "READ_SMS", "POST_NOTIFICATIONS"):
        shell(f"pm grant {APP} android.permission.{p}")


@scenario
def update():
    """Installed over the published version, it keeps the entries and the SMS access"""
    adb("install", PUBLISHED)
    if f"package:{APP}\n" not in shell("pm list packages"):
        print("note  the published app has a private key, so this one does not replace it")
        return
    allow()
    open_app()
    tap("+ Add manually")
    tap("Amount")
    shell("input text 12")
    tap("Merchant or person")
    shell("input text Before")
    tap("Save")
    see("₹12.00 at Before")
    adb("install", "-r", APK)
    open_app()
    see("Scan old SMS")
    if find("A shorter list of categories"):         # the published version still had the long one
        screenshot("00-shorter-list")
        reach("Use it")
        see("You have the shorter list")
    see("₹12.00 at Before")
    if find("Finish setting up"):
        fail("a permission was lost")
    screenshot("00-updated")


# From here on as a new user
subprocess.run(["adb", "uninstall", APP], capture_output=True)
adb("install", "-r", APK)
adb("install", "-r", str(HERE / "app/build/outputs/apk/androidTest/trial/app-trial-androidTest.apk"))

result = shell(f"am instrument -w {APP}.test/androidx.test.runner.AndroidJUnitRunner")
if not re.search(r"^OK \(\d+ test", result, re.M):
    sys.exit(f"FAIL  the parser matches the web app, the database works, receipts are read and a full inbox is quick, on Android itself\n{result}")
print("ok    the parser matches the web app, the database works, receipts are read and a full inbox is quick, on Android itself", flush=True)
print(shell("logcat -d -s ScanSpeed:I | grep ScanSpeed:"), flush=True)
# Only the speed test needed it. Not taken away by installing anew: the lock set in permissions() did not hold right after that.
shell(f"pm revoke {APP} android.permission.READ_SMS")


ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26. Trxn. not done by you? Report at https://sbicard.com/Dispute"
CHAI = "Rs.{} spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26. Not you? Call 18002586161"


@scenario
def permissions():
    """SMS access is locked, as on a phone where the app was downloaded, and the app's own steps unlock it"""
    locked = lambda: "deny" in shell(f"appops get {APP} ACCESS_RESTRICTED_SETTINGS")
    shell(f"appops set {APP} ACCESS_RESTRICTED_SETTINGS deny")
    open_app()
    see("Cannot see bank SMS")
    if not locked():
        fail("the emulator did not keep SMS access locked, so this says nothing about a downloaded app")
    screenshot("01-first-start")
    tap("Allow notifications")
    tap("Allow")                                     # Android's own question
    see("Can show notifications")
    tap("Allow SMS")
    wait("Android refuses, as it did on a real phone", lambda: find("denied access"))
    screenshot("02-refused")
    tap("Close" if find("Close", exact=True) else "OK")  # depends on the Android version
    see("Allow restricted settings")
    screenshot("03-steps")
    tap("Open App info")
    tap("More options")
    tap("Allow restricted settings")
    time.sleep(1)
    screenshot("04-unlocked")
    until(lambda: in_front(APP), lambda: shell("input keyevent KEYCODE_BACK"))
    tap("Allow SMS")
    tap("Allow")
    wait("nothing is left to set up", lambda: find("Paste SMS") and not find("Finish setting up"))


# Whatever happened above, the rest is tested with access
allow()


@scenario
def one_tap():
    """A payment with a known category is saved from the banner"""
    go_home()
    sms(ZEPTO)
    wait("the banner asks", lambda: notified("₹1,002.00 at Zepto: SBI Credit Card · Groceries?"))
    shade("₹1,002.00 at Zepto", "Save")
    screenshot("06-shade")
    tap("Save")
    wait("it says so", lambda: notified("Saved ₹1,002.00 at Zepto: Groceries · SBI Credit Card"))
    open_app()
    wait("it is in the app", lambda: find("Recently saved") and find("₹1,002.00 at Zepto") and find("Groceries · SBI Credit Card"))


@scenario
def not_payments():
    """An OTP and an offer are left alone"""
    before = notifications()
    open_app()
    sms("123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234. Do not share it with anyone.")
    see("Ignored: An OTP, request or statement")
    sms("Get Rs.500 cashback on spends above Rs.5,000 with your HDFC Bank Credit Card ending 1234.")
    see("Ignored: Looks like an offer")
    if len(notifications()) > len(before) or find("To review"):
        fail("they were taken for payments")


@scenario
def new_merchant():
    """A new shop and a new card, while the app is closed: choose the category, and it is remembered"""
    go_home()
    wait("the app is closed", closed)
    sms(CHAI.format("60.00"))
    wait("the banner asks", lambda: notified("₹60.00 at CHAI POINT: HDFC Credit Card ••4321 · Choose a category"))
    shade("₹60.00 at CHAI POINT", "Choose…")
    screenshot("07-choose")
    tap("Choose…")
    tap("Food & dining")
    see("HDFC Credit Card ••4321 (new)")
    screenshot("08-card")
    tap("Save")
    wait("the banner is gone", lambda: not notified("CHAI POINT"))
    sms(CHAI.format("75.00"))
    wait("the next one is filled in", lambda: notified("₹75.00 at CHAI POINT: HDFC Credit Card ••4321 · Food & dining?"))


@scenario
def missed():
    """Banners that were missed wait in the app, also after it was closed"""
    go_home()
    sms("Your A/c XX7788 is credited with Rs.5,000.00 on 22-10-26 by UPI from RAHUL KUMAR. UPI Ref 123456789012. "
        "If this was not you, call 18001234567 immediately or visit your nearest branch with a photo ID. -Axis Bank")
    wait("a long SMS is read in one piece", lambda: notified("₹5,000.00 from RAHUL KUMAR"))
    shell(f"am force-stop {APP}")                    # takes its notifications away too
    wait("no banners are left", lambda: not notifications())
    open_app()
    see("To review (2)")
    screenshot("09-home")
    tap("₹75.00 at CHAI POINT")
    see("Check this payment")
    tap("Save")
    see("To review (1)")
    swipe("₹5,000.00 from RAHUL KUMAR", -600)
    see("Skipped ₹5,000.00 from RAHUL KUMAR")
    screenshot("09-undo")
    tap("Undo")
    see("To review (1)")
    swipe("₹5,000.00 from RAHUL KUMAR", -600)
    wait("a skipped one is not offered again", lambda: find("Recently saved") and not find("To review"))


@scenario
def duplicate():
    """The same payment twice is never saved in one tap"""
    go_home()
    sms(ZEPTO)
    wait("the banner warns", lambda: notified("₹1,002.00 at Zepto: Possible duplicate"))
    shade("₹1,002.00 at Zepto", "Check")
    if find("Save", exact=True):
        fail("the banner offers to save it")
    tap("Check")
    see("is already saved")
    see("Save anyway")
    screenshot("10-duplicate")
    tap("Skip")


@scenario
def share():
    """An SMS shared from another app opens its card"""
    go_home()
    shell(f"am start -a android.intent.action.SEND -t text/plain -n {APP}/io.github.sinayanaik.expenses.ShareActivity "
          "--es android.intent.extra.TEXT 'Paid Rs. 45 to Ramesh Kirana Store via UPI. Ref 612345678901'")
    see("Ramesh Kirana Store")
    tap("Skip")


def share_image(asset, name):
    """Shares an image of the tests from the gallery"""
    adb("push", str(HERE / "app/src/androidTest/assets" / asset), f"/sdcard/Pictures/{name}.jpg")
    shell(f"content call --uri content://media --method scan_file --arg /sdcard/Pictures/{name}.jpg")
    found = wait("the image is in the gallery", lambda: re.search(rf"_id=(\d+), _display_name={name}\.jpg",
                 shell("content query --uri content://media/external/images/media --projection _id:_display_name")))
    image = f"content://media/external/images/media/{found.group(1)}"
    go_home()
    # Another app hands over the right to read the image. The shell can only do that for the address of the intent, so it is there too.
    shell(f"am start -a android.intent.action.SEND -d {image} -t image/jpeg --grant-read-uri-permission "
          f"--eu android.intent.extra.STREAM {image} -n {APP}/io.github.sinayanaik.expenses.ShareActivity")


@scenario
def share_receipt():
    """A receipt shared as an image opens its card, filled in: PhonePe's and Google Pay's"""
    share_image("receipts/dark-27.jpg", "receipt")
    see("Test Kirana Store")
    for text in ("27.00", "SBI Credit Card", "14 Nov", "Green tea"):
        see(text)
    screenshot("receipt")
    tap("Skip")
    share_image("googlepay/from-dark-120.jpg", "googlepay")
    see("asha rao")
    for text in ("120.00", "14 Nov"):
        see(text)
    screenshot("receipt-google-pay")
    tap("Skip")


@scenario
def by_hand():
    """An entry typed in by hand, then changed and deleted, and everything still there after the app was stopped and installed again on top"""
    open_app()
    tap("+ Add manually")
    tap("Amount")
    shell("input text 20.5")
    tap("Merchant or person")
    shell("input text Zepto")
    screenshot("11-typing")
    tap("Save")
    see("₹20.50 at Zepto")
    shell(f"am force-stop {APP}")
    adb("install", "-r", APK)                        # as an update does
    open_app()
    see("₹20.50 at Zepto")
    see("₹75.00 at CHAI POINT")
    tap("₹20.50 at Zepto")
    see("Edit entry")
    tap("Delete")
    see("Delete this entry?")
    screenshot("12-delete")
    at = [at for t, at in screen() if t == "Delete"][-1]
    shell(f"input tap {at[0]} {at[1]}")
    wait("it is gone", lambda: find("Recently saved") and not find("₹20.50"))
    screenshot("13-end")
    check_app_is_healthy()


def put_in_inbox(sender, days_ago, text):
    """An SMS from before the app was there, straight into Android's store."""
    at = int((time.time() - days_ago * 86400) * 1000)
    shell(f"content insert --uri content://sms/inbox --bind address:s:{sender} --bind date:l:{at} --bind 'body:s:{text}'")


@scenario
def scan():
    """Payments in old SMS are found, each once, and saved together"""
    day = lambda n: time.strftime("%d/%m/%y", time.localtime(time.time() - n * 86400))
    shell("appops set com.android.shell WRITE_SMS allow")
    metro = f"Rs.40.00 spent on your SBI Credit Card ending 1046 at DMRC on {day(4)}."
    put_in_inbox("VM-HDFCBK", 5, f"Rs.450.00 spent on your HDFC Bank Credit Card ending 4321 at SWIGGY on {day(5)}.")
    put_in_inbox("VM-SBICRD", 4.2, metro)
    put_in_inbox("VM-SBICRD", 4, metro)
    put_in_inbox("VM-SBICRD", 3, f"Rs.799.00 spent on your SBI Credit Card ending 1046 at KHADI BHANDAR on {day(3)}.")
    put_in_inbox("VM-SBICRD", 60, f"Rs.888.00 spent on your SBI Credit Card ending 1046 at ZEPTO on {day(60)}.")
    put_in_inbox("VM-HDFCBK", 2, "654321 is your OTP for txn of Rs.900.00 at MYNTRA on your HDFC Bank card ending 1234.")
    put_in_inbox("AX-ODDBNK", 2, "Rs 350 moved from your wallet of plenty.")
    put_in_inbox("+919876543210", 2, "Paid Rs.500 for dinner, send me your half")
    put_in_inbox("VM-HDFCBK", 3, f"Rs 349.00 debited from A/c XX4321 to VPA zomato@icici on {day(3)}. UPI Ref No 512345678901. -HDFC Bank")
    put_in_inbox("VM-UPIAPP", 3, "Paid Rs.349 to ZOMATO LTD via UPI. Ref 512345678901")
    if "KHADI" not in shell("content query --uri content://sms/inbox --projection body"):
        fail("the emulator did not store the SMS")

    open_app()
    tap("Scan old SMS")
    tap("Scan")
    # Already here: two of ZEPTO (one saved, one skipped), two of CHAI POINT, and the credit that was skipped
    see("10 payments: 5 new, 5 you already have.")
    see("1 more SMS told about the same payments")   # the UPI app about the bank's
    screenshot("14-scan")
    tap("Check 5 payments")
    see("2 of 5 ticked")
    screenshot("15-check")
    tap("Save 2")
    see("0 of 3 ticked")
    swipe("₹799.00 at KHADI BHANDAR", 600)           # it has no category, so it asks for one and then saves
    tap("Shopping")
    see("Saved ₹799.00 at KHADI BHANDAR")
    see("0 of 2 ticked")                             # the two equal fares, which need a look
    shell("input keyevent KEYCODE_BACK")
    tap("Scan old SMS")
    tap("Scan")
    see("10 payments. You already have them all.")
    shell("input keyevent KEYCODE_BACK")
    tap("Entries")
    tap("Search all months")
    shell("input text swiggy")
    see("Spent ₹450.00")
    see("Food & dining · HDFC Credit Card ••4321")
    screenshot("16-entries")
    shell("input keyevent KEYCODE_BACK")             # the keyboard, which covers the tabs
    check_app_is_healthy()


@scenario
def budget_and_stats():
    """A budget is set, the banner tells when it runs out, and Stats adds up"""
    open_app()
    tap("Home")
    tap("Settings")                                  # the gear at the top
    tap("Budgets")
    tap("Everything")
    tap("Budget")
    shell("input text 1000")
    tap("Save")
    see("₹1,000.00")
    go_home()
    sms(f"Rs.999.00 spent on your SBI Credit Card ending 1046 at ZEPTO on {time.strftime('%d/%m/%y')}.")
    wait("the banner asks", lambda: notified("₹999.00 at Zepto: SBI Credit Card · Groceries?"))
    shade("₹999.00 at Zepto", "Save")
    tap("Save")
    wait("it tells about the budget", lambda: notified("the month's budget"))
    open_app()                                       # still at the budgets
    shell("input keyevent KEYCODE_BACK")
    see("Payment methods")
    shell("input keyevent KEYCODE_BACK")
    tap("Stats")
    see("Last six months")
    see("Everything")
    screenshot("17-stats")
    tap("Year")
    see("Spent each month")
    tap("Home")
    see("Spent in ")
    screenshot("18-home")
    check_app_is_healthy()


@scenario
def accounts():
    """A balance entered once goes on with every entry"""
    open_app()
    tap("Credit")
    tap("SBI Credit Card")
    tap("Enter what you owe")
    tap("What you owe on it now")
    shell("input text 5000")
    shell("input keyevent KEYCODE_BACK")             # the keyboard
    tap("Save")
    see("₹5,000.00")
    go_home()
    sms(f"Rs.100.00 spent on your SBI Credit Card ending 1046 at ZEPTO on {time.strftime('%d/%m/%y')}.")
    wait("the banner asks", lambda: notified("₹100.00 at Zepto: SBI Credit Card · Groceries?"))
    open_app()
    see("₹5,000.00")                                 # still at the card
    tap("Home")
    swipe("₹100.00 at Zepto", 600)
    see("Saved ₹100.00 at Zepto")
    tap("Accounts")
    see("₹5,100.00")
    screenshot("18-accounts")
    tap("You owe")
    see("You owe ₹5,100.00")
    screenshot("18-cards")
    check_app_is_healthy()


@scenario
def reminders():
    """A bill that is still to be paid is kept apart, without a banner, and its payment ticks it off"""
    day = lambda n: time.strftime("%d-%m-%y", time.localtime(time.time() + n * 86400))
    go_home()
    before = notifications()
    sms(f"Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.5,100.00, Minimum Amount Due: Rs.255.00. Due date: {day(12)}.")
    sms(f"Rs.649.00 will be debited from HDFC Bank A/c XX4321 on {day(1)} for NETFLIX autopay.")
    open_app()
    tap("Home")
    see("Coming up (2)")
    see("minimum ₹255.00")
    see("Autopay tomorrow")
    screenshot("18-coming-up")
    if len(notifications()) > len(before):
        fail("it asked about a bill as if it were a payment")
    swipe("Netflix", 600)
    see("Paid: Netflix")
    see("Coming up (1)")
    sms(f"Payment of Rs.5,100.00 received towards your SBI Credit Card ending 1046 on {day(0)}. Ref 612345670123. Thank you.")
    see("Card bill payment?")
    swipe("₹5,100.00 received", 600)
    wait("the bill is ticked off", lambda: find("Recently saved") and not find("Coming up"))
    check_app_is_healthy()


def set_clock(millis=None):
    """Moves the phone to another time, or back to the right one."""
    shell(f"settings put global auto_time {0 if millis else 1}; su 0 cmd alarm set-time {millis or int(time.time() * 1000)}")


@scenario
def card_alert():
    """Three days before a card bill is due, at the time that was chosen, an alert comes by itself, and Paid saves the payment"""
    day = lambda n: time.strftime("%d-%m-%y", time.localtime(time.time() + n * 86400))
    card = "HDFC Credit Card ••4321"
    open_app()
    sms(f"Your HDFC Bank Credit Card ending 4321 statement is generated. Total Amount Due: Rs.4,321.00, Minimum Amount Due: Rs.216.00. Due date: {day(4)}.")
    tap("Credit")
    see("₹4,321.00")
    see("in 4 days")
    screenshot("18-card-bill")
    tap("Reminders")
    see("Remind me of bills, rent and loans")
    if find("ring at the minute"):
        fail("the phone does not let it ring on time")
    screenshot("18-reminders")
    shell("input keyevent KEYCODE_BACK")
    go_home()
    wait("the app is closed", closed)
    try:
        tomorrow = time.strftime("%Y-%m-%d", time.localtime(time.time() + 86400))
        set_clock(int(shell(f"date -d '{tomorrow} 08:59:30' +%s")) * 1000)
        time.sleep(5)
        if notified(card):
            fail("it came too early")
        wait("the alert comes at nine", lambda: notified(f"₹4,321.00 · {card}: ") and notified("in 3 days · minimum ₹216.00"), seconds=90)
        shade(f"₹4,321.00 · {card}", "Paid")
        if not find("In 3 hours", exact=True):
            fail("it cannot be put off")
        screenshot("18-alert")
        tap("Paid")
        wait("it says so", lambda: notified(f"Paid: {card}: ₹4,321.00, saved as a payment on the card"))
        wait("the alert is gone", lambda: not notified(f"{card} · "))
        open_app()
        tap("Credit")
        wait("nothing is due any more", lambda: find("You owe in all") and not find("₹4,321.00"))
        tap("Home")
        see("₹4,321.00")                             # the payment, under Recently saved
    finally:
        set_clock()
    check_app_is_healthy()


@scenario
def rent():
    """Rent that you enter yourself is owed until it is paid, and a swipe saves the payment"""
    open_app()
    tap("Credit")
    reach("+ Add what you owe")
    see("What do you want to add?")
    screenshot("18-what-to-add")
    tap("Fixed payment")
    tap("Name")
    shell("input text House%srent")
    tap("Amount each time")
    shell("input text 15000")
    shell("input keyevent KEYCODE_BACK")             # the keyboard
    tap("Next one due on")
    tap("OK")                                        # today
    screenshot("18-rent-form")
    tap("Save")
    see("Added House rent")
    see("You owe in all")
    screenshot("18-credit")
    reach("House rent")
    see("Every payment that was due")
    see("Record payment")
    tap("Home")
    see("Coming up (1)")
    swipe("House rent", 600)
    see("Paid for ")
    bring("₹15,000.00 at House rent")
    see("₹15,000.00 at House rent")
    tap("Credit")
    reach("House rent")
    see("Paid. The next one is due")
    screenshot("18-rent-paid")
    check_app_is_healthy()


@scenario
def missing():
    """A card bill has more than the entries. The limit in the SMS says how much and when, and one tap adds it"""
    day = lambda n: time.strftime("%d-%m-%y", time.localtime(time.time() + n * 86400))
    open_app()
    tap("Home")
    for days_ago, amount, left in ((20, "1,000", 150000), (15, "1,200", 146301)):     # 3,699 less, of which 1,200 is known
        sms(f"Spent INR {amount} using Axis Bank Credit Card no. XX3040 on {day(-days_ago)} at ZEPTO. Avl limit: INR {left}. Not you?")
        swipe(f"₹{amount}.00 at Zepto", 600)
        see(f"Saved ₹{amount}.00 at Zepto")
    for made, due, total in ((-35, 1, "500.00"), (-5, 20, "5,199.00")):
        sms(f"Your Axis Bank Credit Card ending 3040 statement dated {day(made)} is generated. Total Amount Due: Rs.{total}, Minimum Amount Due: Rs.100.00. Due date: {day(due)}.")
    tap("Credit")
    reach("Not accounted for")
    see("₹2,499.00")
    tap("Bill of ", exact=False)
    see("Your entries say ₹2,700.00 of ₹5,199.00")
    see("What it may be")
    see("Spent between ")
    screenshot("18-missing")
    reach("Add")
    see("New entry")
    see("2499.00")
    screenshot("18-missing-entry")
    tap("Save")
    wait("nothing is missing any more", lambda: find("How it adds up") and not find("Not accounted for"))
    bring("Every entry is here.")
    see("Every entry is here.")
    check_app_is_healthy()


@scenario
def sync_form():
    """The app reaches a server over the real network, and says that this one is not a project"""
    open_app()
    tap("Home")
    tap("Settings")
    tap("Sync with your other devices")
    tap("Project URL")
    shell("input text https://example.com")
    tap("Public key")
    shell("input text sb_publishable_phone_test")
    shell("input keyevent KEYCODE_BACK")             # the keyboard
    tap("Connect")
    wait("it says so", lambda: find("check the URL") or find("Could not reach https://example.com"))
    screenshot("19-sync")
    if find("Go back", exact=True):
        print("note  example.com cannot be reached from here", flush=True)
        tap("Go back")
    check_app_is_healthy()


@scenario
def backup():
    """A backup file brings everything back to an empty app"""
    open_app()
    shell(f"am force-stop {APP}")                    # so that it starts at Home
    open_app()
    tap("Settings")
    see("Payment methods")
    reach("Back up")
    save = lambda: next((t for t in ("SAVE", "Save") if find(t, exact=True)), None)
    wait("Android asks where to", save)
    screenshot("20-save-file")
    tap(save())
    files = wait("the file is there", lambda: shell("find /sdcard/ -name 'expenses-*.json' 2>/dev/null").split())
    see("Your data")
    tables = json.loads(shell(f"cat '{files[0]}'"))["tables"]
    if not any(t["merchant"] == "Swiggy" and t["amount"] == 450 for t in tables["transactions"]):
        fail(f"the backup misses an entry: {tables['transactions']}")

    reach("Everything")                              # the same for a spreadsheet
    reach("Export CSV")
    wait("Android asks where to", save)
    tap(save())
    csv_file = wait("the spreadsheet is there", lambda: shell("find /sdcard/ -name 'expenses-*.csv' -size +0 2>/dev/null").split())
    see("Your data")
    data = adb("exec-out", f"cat '{csv_file[0]}'", binary=True)
    rows = list(csv.DictReader(io.StringIO(data.decode("utf-8-sig"), newline="")))
    swiggy = next((r for r in rows if r["Merchant"] == "Swiggy"), None) or fail(f"the spreadsheet misses an entry: {rows}")
    if not data.startswith(b"\xef\xbb\xbf") or "•" in swiggy["Account"] or "ending 4321 at SWIGGY" not in swiggy["Original message"]:
        fail(f"the spreadsheet is not as it should be: {data[:3]} {swiggy}")

    shell(f"pm clear {APP}")
    allow()
    open_app()
    see("Nothing yet.")
    tap("Settings")
    see("Payment methods")
    reach("Restore")
    tap(Path(files[0]).name)
    see("Your data")
    shell("input keyevent KEYCODE_BACK")
    tap("Entries")
    tap("Search all months")
    shell("input text swiggy")
    see("Spent ₹450.00")
    see("Food & dining · HDFC Credit Card ••4321")
    screenshot("21-restored")
    check_app_is_healthy()


@scenario
def banner():
    """Our banner drops down, and stays on top of the Messages app's for the same SMS"""
    go_home()
    time.sleep(6)                                    # earlier banners are gone
    check_app_is_healthy()                           # before the record of it goes
    shell("logcat -b events -c")
    sms("Rs.10.00 spent on your SBI Credit Card ending 1046 at BANNER TEST on 26/10/26.")
    try:
        wait("our banner is the last to drop down", lambda: banners()[-1:] == [APP], seconds=15)
        time.sleep(1)
        screenshot("22-banner")
        time.sleep(1.5)
        if banners()[-1:] != [APP]:
            fail("another banner covered it")
    finally:
        print("Banners:", banners(), shell("logcat -d -b events | grep -i heads_up | tail -8"), sep="\n")


# Last, make sure that a crash would have been noticed (not with wait(), which stops at the first sign of trouble)
shell(f"am start -W -n {MAIN}; am crash {APP}")
end = time.time() + 30
while not app_trouble() and time.time() < end:
    time.sleep(0.5)
if app_trouble():
    print("ok    a crash is noticed", flush=True)
else:
    failures.append("a crash of the app goes unnoticed")

if failures:
    sys.exit("\n".join(["Failed:", *failures]))
print("All phone tests passed")
