#!/usr/bin/env python3
"""TV LG webOS SIMULADA (solo desarrollo): servidor WebSocket SSAP mínimo en el puerto 3000.
Sirve para revisar la interfaz sin hardware. NO es una prueba en TV real."""
import asyncio, base64, hashlib, json, struct

GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
APPS = ["Netflix", "YouTube", "Disney+", "Prime Video", "Spotify", "Navegador web"]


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
            elif m.get("type") == "request":
                u, i, p = m["uri"], m["id"], {"returnValue": True}
                print("req", u, m.get("payload"))
                if u.endswith("getVolume"): p["volumeStatus"] = vol
                elif u.endswith("setMute"): vol["muteStatus"] = m["payload"]["mute"]
                elif u.endswith("volumeUp"): vol["volume"] += 1
                elif u.endswith("volumeDown"): vol["volume"] -= 1
                elif u.endswith("listLaunchPoints"): p["launchPoints"] = [{"id": a.lower(), "title": a} for a in APPS]
                elif u.endswith("getExternalInputList"): p["devices"] = [{"id": "HDMI_1", "label": "HDMI 1", "connected": True}, {"id": "HDMI_2", "label": "Consola", "connected": False}]
                elif u.endswith("getPointerInputSocket"): p["socketPath"] = "ws://10.0.2.2:3000/pointer"
                elif u.endswith("getCurrentSWInformation"): p.update({"model_name": "OLED55C1PSA (SIMULADA)", "product_name": "webOS TV", "major_ver": "5", "minor_ver": "4.1"})
                w.write(frame(json.dumps({"type": "response", "id": i, "payload": p})))
            await w.drain()
    except Exception:
        pass
    w.close()


async def main():
    s = await asyncio.start_server(handle, "0.0.0.0", 3000)
    print("TV LG simulada en :3000")
    async with s: await s.serve_forever()

asyncio.run(main())
