"""PC 소리(WASAPI loopback)를 휴대폰 Chrome으로 보내는 중계 서버.

휴대폰은 adb reverse 로 http://127.0.0.1:8777 에 접속한다.
휴대폰이 블루투스 헤드셋에 연결돼 있으면 소리가 그대로 헤드셋으로 나간다.
"""
import asyncio
import threading
from http import HTTPStatus
from pathlib import Path

import pyaudiowpatch as pa
from websockets.asyncio.server import serve
from websockets.datastructures import Headers
from websockets.http11 import Response

PORT = 8777
FRAMES = 480  # 10 ms @ 48 kHz
PAGE = (Path(__file__).parent / "player.html").read_bytes()

clients: set = set()


def find_loopback(p: pa.PyAudio) -> dict:
    wasapi = p.get_host_api_info_by_type(pa.paWASAPI)
    out = p.get_device_info_by_index(wasapi["defaultOutputDevice"])
    for lb in p.get_loopback_device_info_generator():
        if out["name"] in lb["name"]:
            return lb
    raise RuntimeError(f"loopback 장치를 못 찾음: {out['name']}")


def capture(loop: asyncio.AbstractEventLoop, rate_box: list) -> None:
    p = pa.PyAudio()
    dev = find_loopback(p)
    rate = int(dev["defaultSampleRate"])
    ch = min(2, dev["maxInputChannels"])
    rate_box.append((rate, ch))
    print(f"[capture] {dev['name']} {rate} Hz {ch} ch", flush=True)
    stream = p.open(format=pa.paInt16, channels=ch, rate=rate, input=True,
                    input_device_index=dev["index"], frames_per_buffer=FRAMES)
    while True:
        data = stream.read(FRAMES, exception_on_overflow=False)
        if clients:
            loop.call_soon_threadsafe(broadcast, data)


def broadcast(data: bytes) -> None:
    for ws in list(clients):
        # 느린 연결은 버퍼가 쌓이면 건너뛰어 지연이 늘지 않게 한다
        if ws.transport is not None and ws.transport.get_write_buffer_size() > 64 * 1024:
            continue
        asyncio.ensure_future(_send(ws, data))


async def _send(ws, data: bytes) -> None:
    try:
        await ws.send(data)
    except Exception:
        clients.discard(ws)


def process_request(connection, request):
    if request.path == "/ws":
        return None
    headers = Headers([("Content-Type", "text/html; charset=utf-8"),
                       ("Content-Length", str(len(PAGE))),
                       ("Cache-Control", "no-store")])
    return Response(HTTPStatus.OK, "OK", headers, PAGE)


async def handler(ws):
    rate, ch = RATE[0]
    await ws.send(f"fmt {rate} {ch}")
    clients.add(ws)
    print(f"[client] 연결 ({len(clients)})", flush=True)
    try:
        async for _ in ws:
            pass
    finally:
        clients.discard(ws)
        print(f"[client] 끊김 ({len(clients)})", flush=True)


RATE: list = []


async def main() -> None:
    loop = asyncio.get_running_loop()
    threading.Thread(target=capture, args=(loop, RATE), daemon=True).start()
    while not RATE:
        await asyncio.sleep(0.05)
    async with serve(handler, "127.0.0.1", PORT, process_request=process_request,
                     compression=None, max_queue=4):
        print(f"[server] http://127.0.0.1:{PORT}", flush=True)
        await asyncio.Future()


if __name__ == "__main__":
    asyncio.run(main())
