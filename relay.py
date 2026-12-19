"""PC 소리(WASAPI loopback)를 휴대폰으로 보내는 중계 서버.

- 8777: 브라우저판. 휴대폰 Chrome이 http://127.0.0.1:8777 을 열고 WebSocket으로 받는다.
- 8778: 앱판. 안드로이드 앱이 TCP로 받는다.
  처음에 "PCM1 <rate> <channels>\n" 한 줄을 보내고, 그 뒤로는 [4바이트 길이(big endian)][PCM s16le] 묶음을 보낸다.
  길이 0은 연결 확인용(1초마다)이다.

휴대폰은 adb reverse 로 127.0.0.1 에 접속한다. --lan 을 주면 같은 Wi-Fi에서도 받을 수 있다.
휴대폰이 블루투스 헤드셋에 연결돼 있으면 소리가 그대로 헤드셋으로 나간다.
"""
import argparse
import asyncio
import socket
import struct
import threading
from http import HTTPStatus
from pathlib import Path

import pyaudiowpatch as pa
from websockets.asyncio.server import serve
from websockets.datastructures import Headers
from websockets.http11 import Response

WEB_PORT = 8777
APP_PORT = 8778
FRAMES = 480  # 10 ms @ 48 kHz
MAX_PENDING = 64 * 1024  # 이만큼 못 보낸 게 쌓인 연결은 건너뛰어 지연이 늘지 않게 한다
PAGE = (Path(__file__).parent / "player.html").read_bytes()

ws_clients: set = set()
tcp_clients: set = set()
RATE: list = []


def find_loopback(p: pa.PyAudio) -> dict:
    wasapi = p.get_host_api_info_by_type(pa.paWASAPI)
    out = p.get_device_info_by_index(wasapi["defaultOutputDevice"])
    for lb in p.get_loopback_device_info_generator():
        if out["name"] in lb["name"]:
            return lb
    raise RuntimeError(f"loopback 장치를 못 찾음: {out['name']}")


def capture(loop: asyncio.AbstractEventLoop) -> None:
    p = pa.PyAudio()
    dev = find_loopback(p)
    rate = int(dev["defaultSampleRate"])
    ch = min(2, dev["maxInputChannels"])
    RATE.append((rate, ch))
    print(f"[capture] {dev['name']} {rate} Hz {ch} ch", flush=True)
    stream = p.open(format=pa.paInt16, channels=ch, rate=rate, input=True,
                    input_device_index=dev["index"], frames_per_buffer=FRAMES)
    while True:
        data = stream.read(FRAMES, exception_on_overflow=False)
        if ws_clients or tcp_clients:
            loop.call_soon_threadsafe(broadcast, data)


def broadcast(data: bytes) -> None:
    for ws in list(ws_clients):
        if ws.transport is not None and ws.transport.get_write_buffer_size() > MAX_PENDING:
            continue
        asyncio.ensure_future(_ws_send(ws, data))
    frame = struct.pack(">I", len(data)) + data
    for w in list(tcp_clients):
        _tcp_write(w, frame)


def _tcp_write(w: asyncio.StreamWriter, frame: bytes) -> None:
    if w.is_closing():
        tcp_clients.discard(w)
        return
    if w.transport.get_write_buffer_size() > MAX_PENDING:
        return
    w.write(frame)


async def _ws_send(ws, data: bytes) -> None:
    try:
        await ws.send(data)
    except Exception:
        ws_clients.discard(ws)


def process_request(connection, request):
    if request.path == "/ws":
        return None
    headers = Headers([("Content-Type", "text/html; charset=utf-8"),
                       ("Content-Length", str(len(PAGE))),
                       ("Cache-Control", "no-store")])
    return Response(HTTPStatus.OK, "OK", headers, PAGE)


async def ws_handler(ws):
    rate, ch = RATE[0]
    await ws.send(f"fmt {rate} {ch}")
    ws_clients.add(ws)
    print(f"[web] 연결 ({len(ws_clients)})", flush=True)
    try:
        async for _ in ws:
            pass
    finally:
        ws_clients.discard(ws)
        print(f"[web] 끊김 ({len(ws_clients)})", flush=True)


async def tcp_handler(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    sock = writer.get_extra_info("socket")
    if sock is not None:
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    rate, ch = RATE[0]
    writer.write(f"PCM1 {rate} {ch}\n".encode())
    tcp_clients.add(writer)
    print(f"[app] 연결 ({len(tcp_clients)})", flush=True)
    try:
        while await reader.read(1024):
            pass
    except (ConnectionError, OSError):
        pass
    finally:
        tcp_clients.discard(writer)
        writer.close()
        print(f"[app] 끊김 ({len(tcp_clients)})", flush=True)


async def heartbeat() -> None:
    beat = struct.pack(">I", 0)
    while True:
        await asyncio.sleep(1)
        for w in list(tcp_clients):
            _tcp_write(w, beat)


async def main(host: str) -> None:
    loop = asyncio.get_running_loop()
    threading.Thread(target=capture, args=(loop,), daemon=True).start()
    while not RATE:
        await asyncio.sleep(0.05)
    app_server = await asyncio.start_server(tcp_handler, host, APP_PORT)
    asyncio.ensure_future(heartbeat())
    async with serve(ws_handler, host, WEB_PORT, process_request=process_request,
                     compression=None, max_queue=4), app_server:
        print(f"[server] 브라우저 http://{host}:{WEB_PORT}  앱 tcp {host}:{APP_PORT}", flush=True)
        await asyncio.Future()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--lan", action="store_true", help="같은 Wi-Fi의 휴대폰도 받게 0.0.0.0 에 연다")
    args = ap.parse_args()
    asyncio.run(main("0.0.0.0" if args.lan else "127.0.0.1"))
