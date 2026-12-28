"""Імітація стрічки WLED для перевірок: HTTP API, MQTT і поведінка після перезавантаження.
Запуск: python3 fake_strip.py <http-порт> <mqtt-порт> <топік>. Керування: GET /_test/off, /_test/on, /_test/log
"""
import json, re, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import paho.mqtt.client as mqtt

HTTP, MQTT, TOPIC = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
FX = ["Solid"] + [f"Effect {i}" for i in range(1, 190)]
state = {"on": True, "bri": 128, "nl": {"on": False, "dur": 60, "rem": -1},
         "seg": [{"col": [[255, 160, 0]], "fx": 0, "sx": 128, "ix": 128, "pal": 0}]}
cfg = {"id": {"name": "WLED"}, "def": {"on": True, "ps": 0, "bri": 128},
       "nw": {"ins": [{"ssid": "StarLink-TEST", "pskl": 8, "ip": [0, 0, 0, 0]}]},
       "if": {"mqtt": {"en": True, "broker": "x", "rtn": False}}}
log, power, scans = [], True, 0
BSSID = {"StarLink-TEST": "AA:00:00:00:00:01", "Home-24": "AA:00:00:00:00:02"}
cur = "StarLink-TEST"
cli = None


def merge(a, b):
    for k, v in b.items():
        if isinstance(v, dict) and isinstance(a.get(k), dict):
            merge(a[k], v)
        else:
            a[k] = v


def pub():
    if not cli:
        return
    s, r = state["seg"][0], cfg["if"]["mqtt"]["rtn"]
    cli.publish(f"{TOPIC}/g", str(state["bri"] if state["on"] else 0), retain=r)
    cli.publish(f"{TOPIC}/c", "#%06X" % (s["col"][0][0] << 16 | s["col"][0][1] << 8 | s["col"][0][2]), retain=r)
    cli.publish(f"{TOPIC}/status", "online", retain=True)
    cli.publish(f"{TOPIC}/v", f"<vs><nl>{int(state['nl']['on'])}</nl><nd>{state['nl']['dur']}</nd><fx>{s['fx']}</fx>"
                f"<sx>{s['sx']}</sx><ix>{s['ix']}</ix><fp>{s['pal']}</fp></vs>", retain=r)


def command(j, src):
    log.append({"src": src, "cmd": j})
    if j.get("rb"):
        threading.Thread(target=reboot).start()
        return
    before = json.dumps(state)
    j = {k: v for k, v in j.items() if k != "v"}
    seg = j.pop("seg", None)
    merge(state, j)
    if seg:
        state["seg"][0].update(seg[0])
    if json.dumps(state) != before:  # без змін WLED мовчить
        threading.Timer(0.3, pub).start()


def reboot():
    global cur
    off()
    time.sleep(3)
    home = next((n for n in cfg["nw"]["ins"] if n["ssid"] == "Home-24"), None)
    if home and home.get("psk") == "badpass99":
        return  # пароль не підійшов: у мережі стрічка не з'явиться
    if home:
        cur = "Home-24"
    on()


def off():
    global power, cli
    power = False
    if cli:
        c, cli = cli, None
        c.loop_stop()
        c._sock_close()  # без прощання: брокер сам оголосить offline


def on():
    global power, cli
    state["on"] = cfg["def"]["on"]
    c = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id="lumi-strip-" + TOPIC)
    c.will_set(f"{TOPIC}/status", "offline", retain=True)
    c.on_message = lambda *_a: command(json.loads(_a[2].payload), "mqtt")
    c.on_connect = lambda *_a: (c.subscribe(f"{TOPIC}/api"), pub())
    cli = c
    c.connect("127.0.0.1", MQTT)
    c.loop_start()
    power = True


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def out(self, o):
        b = json.dumps(o).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        global scans
        p = self.path
        if p == "/_test/off": off(); return self.out({})
        if p == "/_test/on": on(); return self.out({})
        if p == "/_test/log": return self.out({"log": log, "state": state, "cfg": cfg})
        if not power:
            return self.connection.close()
        if p == "/json/state": return self.out(state)
        if p == "/json/info": return self.out({"name": cfg["id"]["name"], "ver": "16.0.1", "leds": {"count": 300}, "mac": "aabbcc3726b0", "wifi": {"bssid": BSSID[cur]}})
        if p == "/json/eff": return self.out(FX)
        if p == "/json/pal": return self.out(["Default", "Rainbow"])
        if p == "/presets.json": return self.out({"0": {}})
        if p == "/json/cfg":
            c = json.loads(json.dumps(cfg))
            for n in c["nw"]["ins"]:
                n.pop("psk", None)
            return self.out(c)
        if p == "/json/net":
            scans += 1
            nets = [] if scans < 3 else [{"ssid": "Home-24", "rssi": -55, "enc": 3, "bssid": BSSID["Home-24"]}, {"ssid": "StarLink-TEST", "rssi": -70, "enc": 3, "bssid": BSSID["StarLink-TEST"]}]
            return self.out({"networks": nets})
        self.send_error(404)

    def do_POST(self):
        j = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if not power:
            return self.connection.close()
        if self.path == "/json/cfg":
            log.append({"src": "cfg", "cmd": j})
            new = j.get("nw", {}).pop("ins", None)
            merge(cfg, j)
            for i, n in enumerate(new or []):  # як у WLED: за номером, порожні назву й пароль ігнорує
                if i >= len(cfg["nw"]["ins"]):
                    cfg["nw"]["ins"].append({"ssid": ""})
                old = cfg["nw"]["ins"][i]
                old.update({k: v for k, v in n.items() if k not in ("ssid", "psk", "bssid", "pskl") or (v and k != "pskl")})
                old["pskl"] = len(old.get("psk", "x" * old.get("pskl", 0)))
            return self.out({"success": True})
        command(j, "http")
        self.out({"state": state, "info": {}} if j.get("v") else {"success": True})


on()
ThreadingHTTPServer(("0.0.0.0", HTTP), H).serve_forever()
