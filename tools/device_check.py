"""Проганяє Lumi на емуляторі проти імітації стрічки. Кадри складає в shots/."""
import base64, json, os, re, subprocess, sys, time, urllib.request
import xml.etree.ElementTree as ET

TOPIC = sys.argv[1]
STRIP = "http://127.0.0.1:8099"
fails = []


def adb(*a, **k):
    return subprocess.run(["adb", *a], capture_output=True, timeout=90, **k).stdout


def nodes():
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml").decode("utf8", "ignore")
        try:
            return [n.attrib for n in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
        except Exception:
            time.sleep(1)
    return []


def texts():
    return [n["text"] for n in nodes() if n.get("text")]


def center(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(t, exact=True):
    return next((n for n in nodes() if (n.get("text") == t if exact else t in n.get("text", ""))), None)


def tap_xy(x, y):
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1)


def swipe(up=True):
    a, b = (1500, 800) if up else (900, 1600)
    adb("shell", "input", "swipe", "540", str(a), "540", str(b), "400")
    time.sleep(0.8)


def tap(t, exact=True, tries=9):
    for i in range(tries):
        n = find(t, exact)
        if n:
            x, y = center(n)
            if 150 < y < 2250:
                tap_xy(x, y)
                return True
        swipe()
    check(False, "нема кнопки: " + t)
    return False


def shot(name):
    os.makedirs("shots", exist_ok=True)
    open(f"shots/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))
    from PIL import Image
    Image.open(f"shots/{name}.png").convert("RGB").resize((432, 960)).save(f"shots/{name}.jpg", quality=70)
    print(f"SHOT {name} " + base64.b64encode(open(f"shots/{name}.jpg", "rb").read()).decode(), flush=True)


def http(p):
    return json.load(urllib.request.urlopen(STRIP + p, timeout=10))


def check(ok, what):
    print(("OK   " if ok else "FAIL ") + what, flush=True)
    if not ok:
        fails.append(what)
        shot("fail%02d" % len(fails))
        print("     на екрані:", texts()[:25], flush=True)


def wait(cond, what, s=30):
    end = time.time() + s
    while time.time() < end:
        if cond():
            return check(True, what)
        time.sleep(1)
    check(False, what)


def sees(t):
    return any(t in x for x in texts())


def launch():
    adb("shell", "am", "start", "-n", "com.lumi.strip/.MainActivity")
    time.sleep(4)


def stop():
    adb("shell", "am", "force-stop", "com.lumi.strip")


def hide_kb():
    if b"mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "4")
    time.sleep(1.5)


def type_into(placeholder, text):
    for _ in range(9):
        n = find(placeholder)
        if n and 150 < center(n)[1] < 2250:
            tap_xy(*center(n))
            for i in range(0, len(text), 12):
                adb("shell", "input", "text", text[i:i + 12])
                time.sleep(0.3)
            hide_kb()
            return
        swipe()
    check(False, "нема поля: " + placeholder)


POWER = (540, 670)

# 1. Перший запуск і ручне підключення
launch(); shot("01_connect")
check(sees("Під'єднати стрічку до Wi-Fi") or sees("Шукаю") or sees("Знайдені".upper()), "екран підключення відкрився")
type_into("192.168.1.50", "8.8.8.8")
tap("Підключитись"); wait(lambda: sees("не схоже на адресу"), "чужу адресу відхилено", 8)
n = find("8.8.8.8")
if n:
    tap_xy(*center(n))
    adb("shell", "input", "keyevent", "123")
    for _ in range(8): adb("shell", "input", "keyevent", "67")
    adb("shell", "input", "text", "10.0.2.2:8099"); hide_kb()
tap("Підключитись"); wait(lambda: sees("Увімкнено"), "підключення по локальній мережі", 20)
time.sleep(3); shot("02_main")
check(http("/_test/log")["cfg"]["if"]["mqtt"]["rtn"], "увімкнено збереження стану на брокері")

# 2. Команда локально
size = adb("shell", "wm", "size").decode(); print(size.strip())
p = find("Увімкнено"); px, py = center(p); PW = (px, py - 310)
tap_xy(*PW); wait(lambda: http("/_test/log")["state"]["on"] is False, "вимкнення дійшло по Wi-Fi", 8)
wait(lambda: sees("Вимкнено"), "екран показує «Вимкнено»", 8)
tap_xy(*PW); time.sleep(2)

# 3. Список ефектів прокручується
tap("Ефект"); time.sleep(1); shot("03_effects")
first = texts()
for _ in range(6): swipe()
later = texts(); shot("04_effects_scrolled")
check(any(t.startswith("Effect") for t in later) and later != first and "Effect 3" not in later, "список ефектів прокручується")
for _ in range(25):
    if "Effect 3" in texts(): break
    swipe(False)
check("Effect 3" in texts(), "і назад теж")
tap("Effect 3"); wait(lambda: http("/_test/log")["state"]["seg"][0]["fx"] == 3, "ефект застосовано", 8)

# 3а. Кольори: один дотик вмикає, два відкривають коло
stop(); launch(); time.sleep(4)
RED, GREEN = "Колір #FF2828", "Колір #3CDC5A"
def swatch(d): return next((n for n in nodes() if n.get("content-desc") == d), None)
for _ in range(6):
    if swatch(RED) and 300 < center(swatch(RED))[1] < 2000: break
    swipe()
def col(): return http("/_test/log")["state"]["seg"][0]["col"][0]
def double(d):
    x, y = center(swatch(d)); adb("shell", f"input tap {x} {y} & sleep 0.15; input tap {x} {y}; wait"); time.sleep(1.5)
tap_xy(*center(swatch(RED))); wait(lambda: col() == [255, 40, 40], "один дотик вмикає колір", 8)
check(not sees("Обери колір"), "коло від одного дотику не відкривається"); shot("04a_color")
time.sleep(1); double(GREEN); check(sees("Обери колір"), "два дотики відкривають коло"); shot("04b_wheel")
t0 = find("Обери колір"); ok = find("Готово")
if t0 and ok:
    y0, y1 = center(t0)[1], center(ok)[1]; mid = (y0 + y1) // 2 - 60; was = col()
    adb("shell", "input", "swipe", "540", str(mid - 250), "540", str(mid + 250), "600"); time.sleep(1.5); shot("04c_wheel_drag")
    t1 = find("Обери колір")
    check(t1 and t1["bounds"].split("]")[0] == t0["bounds"].split("]")[0], "вікно кола не їде за пальцем")
    check(col() != was, "колір змінюється, поки палець рухається")
    adb("shell", "input", "swipe", "540", str(y0), "540", str(y0 + 700), "400"); time.sleep(1)
    check(sees("Обери колір"), "рух по заголовку вікно не закриває")
    tap("Скасувати"); wait(lambda: col() == [60, 220, 90], "скасування повертає колір кружечка", 8)

# 4. Налаштування: не світити після живлення
stop(); launch(); time.sleep(4)
g = next((n for n in nodes() if n.get("content-desc") == "Налаштування"), None); tap_xy(*center(g)); time.sleep(1)
shot("05_settings")
sw = [n for n in nodes() if n.get("checkable") == "true"]
if sw:
    tap_xy(*center(sw[0]))
wait(lambda: http("/_test/log")["cfg"]["def"]["on"] is False, "«не світити після живлення» записано", 10)
time.sleep(1); shot("06_boot_off")

# 5. Wi-Fi стрічки
tap("Wi-Fi стрічки"); time.sleep(1); shot("07_wifi_intro")
tap("Мережі стрічки"); wait(lambda: sees("Home-24"), "стрічка показала мережі", 30); time.sleep(1); shot("08_wifi_pick")
check(sees("Єдину мережу видалити не можна") and not find("Видалити"), "єдину мережу видалити не дає")
tap("Home-24"); type_into("Пароль", "badpass99"); tap("Під'єднати")
wait(lambda: sees("Стрічка не вийшла в мережу"), "неправильний пароль: видно невдачу", 150); shot("08a_failed")
check(sees("не підійшов пароль"), "названо ймовірну причину")
http("/_test/on"); tap("Назад")
wait(lambda: find("Мережі стрічки"), "стрічка знову на зв'язку", 60)
tap("Мережі стрічки"); wait(lambda: sees("зараз у цій мережі"), "видно, в якій мережі стрічка", 30); shot("08b_saved")
check(len([1 for t in texts() if t == "Видалити"]) == 1, "поточну мережу видалити не дає")
tap("Видалити"); shot("08c_confirm"); tap("Так, видалити")
wait(lambda: [x["ssid"] for x in http("/_test/log")["cfg"]["nw"]["ins"]] == ["StarLink-TEST", "lumi-free"], "мережу видалено зі стрічки", 15)
wait(lambda: sees("Єдину мережу"), "список оновився", 10)
check("badpass99" not in json.dumps(http("/_test/log")["cfg"]), "старий пароль стерто")
tap("Home-24"); type_into("Пароль", "secret123"); shot("09_wifi_filled")
n0 = len(http("/_test/log")["log"]); tap("Під'єднати"); time.sleep(3); shot("10_wifi_wait")
wait(lambda: any(n.get("psk") == "secret123" and n["ssid"] == "Home-24" for n in http("/_test/log")["cfg"]["nw"]["ins"]), "мережу записано", 20)
c = http("/_test/log")["cfg"]["nw"]["ins"]
check([x["ssid"] for x in c] == ["StarLink-TEST", "Home-24"] and "psk" not in c[0], "попередня мережа лишилась")
wait(lambda: any("rb" in e["cmd"] for e in http("/_test/log")["log"][n0:]), "стрічку перезавантажено", 10)
wait(lambda: http("/_test/log")["state"]["on"] is False, "після перезавантаження не світиться", 10)

# 6. Віддалений режим: код доступу на «іншому телефоні»
adb("shell", "pm", "clear", "com.lumi.strip")
time.sleep(2)
# емулятор бачить стрічку й локально, тому для цієї частини HTTP вимкнено на іншому порту
code = "lumi1." + base64.urlsafe_b64encode(json.dumps({"h": "10.0.2.2", "p": 1884, "u": "", "s": "", "t": TOPIC, "e": False, "n": "WLED", "m": "aabbcc3726b0"}).encode()).decode().rstrip("=")
launch(); type_into("lumi1.…", code); tap("Застосувати код")
wait(lambda: sees("віддалено"), "код доступу працює, стрічка онлайн", 25); shot("11_remote")
n0 = len(http("/_test/log")["log"])
tap_xy(*PW); wait(lambda: http("/_test/log")["state"]["on"] is True, "віддалене ввімкнення дійшло", 12)
check(any(e["src"] == "mqtt" for e in http("/_test/log")["log"][n0:]), "команда йшла через брокера")
wait(lambda: sees("Увімкнено"), "екран показує підтверджений стан", 8)
http("/_test/off"); wait(lambda: sees("Стрічка офлайн"), "видно, що стрічка офлайн", 25); shot("12_offline")
check(not sees("Увімкнено") and not sees("віддалено"), "немає хибного «увімкнено/віддалено»")
tap_xy(px, py + 60) if False else None
http("/_test/on"); wait(lambda: sees("віддалено") and sees("Вимкнено"), "повернулась і не світиться", 40); shot("13_back")

# 7. Брокер зник
subprocess.run("sudo pkill mosquitto", shell=True)
wait(lambda: sees("немає зв'язку з брокером"), "зник брокер: зрозуміле пояснення", 60); shot("14_no_broker")

crash = adb("logcat", "-d", "-b", "crash").decode("utf8", "ignore")
anr = [l for l in adb("logcat", "-d").decode("utf8", "ignore").splitlines() if "ANR in" in l]
check(not any("lumi" in l for l in anr), "без зависань"); print(anr[:5])
check("com.lumi.strip" not in crash, "без падінь")
if "com.lumi.strip" in crash: print(crash[-3000:])
print("ПІДСУМОК:", "усе гаразд" if not fails else fails)
sys.exit(bool(fails))
