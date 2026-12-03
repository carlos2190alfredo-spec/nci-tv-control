#!/usr/bin/env python3
"""TV LG webOS SIMULADA (solo desarrollo): servidor WebSocket SSAP mínimo en el puerto 3000.
Sirve para revisar la interfaz sin hardware. NO es una prueba en TV real."""
import asyncio, base64, hashlib, json, struct, zlib

GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
APPS = [("netflix", "Netflix", (229, 9, 20)), ("youtube", "YouTube", (255, 0, 0)), ("disney", "Disney+", (17, 60, 207)),
        ("prime", "Prime Video", (0, 168, 225)), ("spotify", "Spotify", (30, 215, 96)), ("browser", "Navegador web", None),
        ("hidden", "App oculta", (1, 1, 1))]
FOREGROUND = {"id": "youtube"}
FIELD = {"text": "", "focus": False}
POWER = {"state": "Active"}
SUBS = []  # (writer, id, kind)


def push(kind, payload):
    for w, i, k in list(SUBS):
        if k == kind:
            try: w.write(frame(json.dumps({"type": "response", "id": i, "payload": dict(payload, returnValue=True)})))
            except Exception: pass


def set_focus(on):
    FIELD["focus"] = on
    if on: FIELD["text"] = ""
    push("ime", {"currentWidget": {"focus": on, "contentType": "text"}})


async def control(r, w):
    """Puerto de control de pruebas (3001): focus1 | focus0 | power <Active|Screen Off|Suspend> | field"""
    try:
        while True:
            line = (await r.readline()).decode().strip()
            if not line: break
            if line == "focus1": set_focus(True)
            elif line == "focus0": set_focus(False)
            elif line.startswith("power "):
                POWER["state"] = line[6:]; push("power", {"state": POWER["state"]})
            elif line.startswith("fg "): FOREGROUND["id"] = line[3:]
            w.write((json.dumps(FIELD) + "\n").encode()); await w.drain()
    except Exception: pass
    w.close()


def png(rgb, n=96):
    """PNG RGBA simple generado con stdlib: cuadrado redondeado de color con un círculo blanco (icono de PRUEBA, no es un logo real)."""
    rows = bytearray()
    for y in range(n):
        rows.append(0)
        for x in range(n):
            dx, dy = x - n / 2, y - n / 2
            inside = max(abs(dx), abs(dy)) < n * 0.46 and (abs(dx) < n * 0.34 or abs(dy) < n * 0.34 or (abs(dx) - n * 0.34) ** 2 + (abs(dy) - n * 0.34) ** 2 < (n * 0.12) ** 2)
            ring = dx * dx + dy * dy < (n * 0.22) ** 2
            rows += bytes((255, 255, 255, 255)) if inside and ring else bytes((*rgb, 255)) if inside else bytes((0, 0, 0, 0))
    def chunk(t, d): c = struct.pack(">I", len(d)) + t + d; return c + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", n, n, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(bytes(rows))) + chunk(b"IEND", b"")


async def read_frame(r):
    h = await r.readexactly(2)
    op, ln = h[0] & 0x0F, h[1] & 0x7F
    if ln == 126: ln = struct.unpack(">H", await r.readexactly(2))[0]
    elif ln == 127: ln = struct.unpack(">Q", await r.readexactly(8))[0]
    mask = await r.readexactly(4) if h[1] & 0x80 else b"\0\0\0\0"
    data = bytearray(await r.readexactly(ln))
    for i in range(ln): data[i] ^= mask[i % 4]
    return op, bytes(data)


def frame(text):
    b = text.encode(); n = len(b)
    head = bytes([0x81, n]) if n < 126 else bytes([0x81, 126]) + struct.pack(">H", n)
    return head + b


async def handle(r, w):
    req = (await r.readuntil(b"\r\n\r\n")).decode()
    if "upgrade: websocket" not in req.lower():
        path = req.split(" ")[1] if " " in req else ""
        name = path.rsplit("/", 1)[-1].replace(".png", "")
        col = next((c for i, t, c in APPS if i == name and c), None)
        if col:
            body = png(col); w.write(b"HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + str(len(body)).encode() + b"\r\n\r\n" + body)
        else:
            w.write(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n")
        await w.drain(); w.close(); return
    key = [l.split(": ")[1] for l in req.split("\r\n") if l.lower().startswith("sec-websocket-key")][0]
    acc = base64.b64encode(hashlib.sha1((key + GUID).encode()).digest()).decode()
    w.write(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {acc}\r\n\r\n".encode())
    await w.drain()
    vol = {"volume": 17, "muteStatus": False}
    try:
        while True:
            op, data = await read_frame(r)
            if op == 8: break
            try: m = json.loads(data)
            except Exception: print("pointer:", data.decode().replace("\n", "|")); continue
            if m.get("type") == "register":
                w.write(frame(json.dumps({"type": "response", "id": m["id"], "payload": {"pairingType": "PROMPT", "returnValue": True}})))
                await w.drain(); await asyncio.sleep(2.5)
                w.write(frame(json.dumps({"type": "registered", "id": m["id"], "payload": {"client-key": "FAKE-KEY"}})))
            elif m.get("type") == "subscribe":
                u, i = m["uri"], m["id"]
                kind = "ime" if u.endswith("registerRemoteKeyboard") else "power" if u.endswith("getPowerState") else None
                print("sub", u)
                if kind:
                    SUBS.append((w, i, kind))
                    p = {"returnValue": True}
                    if kind == "ime": p["currentWidget"] = {"focus": FIELD["focus"]}
                    else: p["state"] = POWER["state"]
                    w.write(frame(json.dumps({"type": "response", "id": i, "payload": p})))
            elif m.get("type") == "request":
                u, i, p = m["uri"], m["id"], {"returnValue": True}
                print("req", u, m.get("payload"))
                if u.endswith("getVolume"): p["volumeStatus"] = vol
                elif u.endswith("setMute"): vol["muteStatus"] = m["payload"]["mute"]
                elif u.endswith("volumeUp"): vol["volume"] += 1
                elif u.endswith("volumeDown"): vol["volume"] -= 1
                elif u.endswith("listLaunchPoints"):
                    p["launchPoints"] = [dict({"id": i, "title": t}, **({"icon": f"http://10.0.2.2:3000/resources/{i}.png", "largeIcon": f"/resources/{i}.png"} if c else {}), **({"visible": False} if i == "hidden" else {})) for i, t, c in APPS]
                elif u.endswith("getForegroundAppInfo"): p["appId"] = FOREGROUND["id"]
                elif u.endswith("system.launcher/launch"): FOREGROUND["id"] = m["payload"]["id"]
                elif u.endswith("getExternalInputList"): p["devices"] = [{"id": "HDMI_1", "label": "HDMI 1", "connected": True}, {"id": "HDMI_2", "label": "Consola", "connected": False}]
                elif u.endswith("ime/insertText"): FIELD["text"] = m["payload"]["text"] if m["payload"].get("replace") else FIELD["text"] + m["payload"]["text"]; print("FIELD:", repr(FIELD["text"]))
                elif u.endswith("ime/deleteCharacters"): FIELD["text"] = FIELD["text"][:-m["payload"]["count"]]; print("FIELD:", repr(FIELD["text"]))
                elif u.endswith("ime/sendEnterKey"): print("ENTER with field", repr(FIELD["text"])); set_focus(False)
                elif u.endswith("getPointerInputSocket"): p["socketPath"] = "ws://10.0.2.2:3000/pointer"
                elif u.endswith("getCurrentSWInformation"): p.update({"model_name": "OLED55C1PSA (SIMULADA)", "product_name": "webOS TV", "major_ver": "5", "minor_ver": "4.1"})
                w.write(frame(json.dumps({"type": "response", "id": i, "payload": p})))
            await w.drain()
    except Exception:
        pass
    SUBS[:] = [x for x in SUBS if x[0] is not w]
    w.close()


async def main():
    await asyncio.start_server(control, "127.0.0.1", 3001)
    s = await asyncio.start_server(handle, "0.0.0.0", 3000)
    print("TV LG simulada en :3000")
    async with s: await s.serve_forever()

asyncio.run(main())
